package com.aether.sky.core.listener;

import com.aether.common.cooldown.CooldownManager;
import com.aether.config.paper.MessageBundle;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.event.IslandProtectionDenyEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.core.config.CoreConfig;
import java.util.function.Supplier;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.protection.ProtectionRuleRegistryImpl;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Cancellable;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Shared O(1) spatial protection evaluation, toggleable admin bypass, live {@code why} diagnostics,
 * and rate-limited MiniMessage feedback.
 */
public final class ProtectionHelper {

    public static final String BYPASS_PERMISSION = "aethersky.admin.bypass";

    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final MessageBundle messages;
    private final LongSupplier denyCooldownMsSupplier;
    private final ProtectionRuleRegistry protectionRules;
    private final BooleanSupplier allowOffIslandInteract;
    private final BooleanSupplier requireBypassToggle;
    private final CooldownManager feedbackCooldowns = new CooldownManager();
    private final Set<UUID> bypassToggledOff = ConcurrentHashMap.newKeySet();
    private final Set<UUID> bypassToggledOn = ConcurrentHashMap.newKeySet();
    private final Set<UUID> diagnosticPlayers = ConcurrentHashMap.newKeySet();
    private volatile @Nullable CoreProfiler profiler;
    private volatile Supplier<CoreConfig.ProtectionSection> protectionConfig = () -> CoreConfig.ProtectionSection.DEFAULTS;
    private volatile Supplier<CoreConfig.FeedbackSection> feedbackConfig = () -> CoreConfig.FeedbackSection.DEFAULTS;

    public ProtectionHelper(
            SpatialIndex spatial,
            WorldManager worlds,
            MessageBundle messages,
            long denyCooldownMs
    ) {
        this(spatial, worlds, messages, denyCooldownMs, new ProtectionRuleRegistryImpl(), () -> false, () -> false);
    }

    public ProtectionHelper(
            SpatialIndex spatial,
            WorldManager worlds,
            MessageBundle messages,
            long denyCooldownMs,
            ProtectionRuleRegistry protectionRules,
            BooleanSupplier allowOffIslandInteract
    ) {
        this(spatial, worlds, messages, denyCooldownMs, protectionRules, allowOffIslandInteract, () -> false);
    }

    public ProtectionHelper(
            SpatialIndex spatial,
            WorldManager worlds,
            MessageBundle messages,
            long denyCooldownMs,
            ProtectionRuleRegistry protectionRules,
            BooleanSupplier allowOffIslandInteract,
            BooleanSupplier requireBypassToggle
    ) {
        this(spatial, worlds, messages, () -> denyCooldownMs, protectionRules, allowOffIslandInteract, requireBypassToggle);
    }

    public ProtectionHelper(
            SpatialIndex spatial,
            WorldManager worlds,
            MessageBundle messages,
            LongSupplier denyCooldownMsSupplier,
            ProtectionRuleRegistry protectionRules,
            BooleanSupplier allowOffIslandInteract,
            BooleanSupplier requireBypassToggle
    ) {
        this.spatial = spatial;
        this.worlds = worlds;
        this.messages = messages;
        this.denyCooldownMsSupplier = denyCooldownMsSupplier;
        this.protectionRules = protectionRules;
        this.allowOffIslandInteract = allowOffIslandInteract;
        this.requireBypassToggle = requireBypassToggle;
    }

    public SpatialIndex spatial() {
        return spatial;
    }

    public WorldManager worlds() {
        return worlds;
    }

    public ProtectionRuleRegistry protectionRules() {
        return protectionRules;
    }

    public boolean hasEffectiveBypass(Player player) {
        if (!player.hasPermission(BYPASS_PERMISSION)) {
            return false;
        }
        UUID pid = player.getUniqueId();
        if (requireBypassToggle.getAsBoolean()) {
            return bypassToggledOn.contains(pid);
        }
        return !bypassToggledOff.contains(pid);
    }

    public boolean toggleBypass(Player player) {
        UUID pid = player.getUniqueId();
        boolean currentlyActive = hasEffectiveBypass(player);
        if (currentlyActive) {
            bypassToggledOn.remove(pid);
            bypassToggledOff.add(pid);
            return false;
        }
        bypassToggledOff.remove(pid);
        bypassToggledOn.add(pid);
        return true;
    }

    public boolean toggleDiagnostic(Player player) {
        UUID pid = player.getUniqueId();
        if (diagnosticPlayers.remove(pid)) {
            return false;
        }
        diagnosticPlayers.add(pid);
        return true;
    }

    public void clearPlayerSession(UUID playerId) {
        feedbackCooldowns.clearSubject(playerId);
        bypassToggledOff.remove(playerId);
        bypassToggledOn.remove(playerId);
        diagnosticPlayers.remove(playerId);
    }

    public void setProtectionConfig(Supplier<CoreConfig.ProtectionSection> protectionConfig) {
        this.protectionConfig = protectionConfig;
    }

    public void setFeedbackConfig(Supplier<CoreConfig.FeedbackSection> feedbackConfig) {
        this.feedbackConfig = feedbackConfig != null
                ? feedbackConfig
                : () -> CoreConfig.FeedbackSection.DEFAULTS;
    }

    public boolean isInSpawnRegion(Location loc) {
        if (loc.getWorld() == null) {
            return false;
        }
        return protectionConfig.get().effectiveSpawnRegion()
                .contains(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockZ());
    }

    public boolean getWorldDefaultSetting(IslandSetting setting) {
        Map<String, Boolean> map = protectionConfig.get().effectiveWorldDefaultSettings();
        Boolean override = map.get(setting.key().getKey());
        return override != null ? override : setting.defaultValue();
    }

    /**
     * Evaluates an {@link IslandSetting} at any location: inside an island uses that island's setting;
     * outside any island within an island world applies explicit overrides from {@code protection.world-default-settings}.
     */
    public boolean isSettingAllowedAt(Location loc, IslandSetting setting) {
        if (loc == null || loc.getWorld() == null) {
            return true;
        }
        Optional<Island> isl = spatial.getIslandAt(loc);
        if (isl.isPresent()) {
            return isl.get().permissions().getSetting(setting);
        }
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return true;
        }
        Boolean override = protectionConfig.get().effectiveWorldDefaultSettings().get(setting.key().getKey());
        return override != null ? override : true;
    }

    private boolean isAllowedInSpawnRegion(Player player, IslandPermission permission) {
        if (hasEffectiveBypass(player)) {
            return true;
        }
        String key = permission.key().getKey();
        String fullKey = permission.key().asString();
        for (String allowed : protectionConfig.get().effectiveSpawnRegion().effectiveAllowedPermissions()) {
            if (allowed == null || allowed.isBlank()) {
                continue;
            }
            String norm = allowed.trim();
            if (norm.equalsIgnoreCase(key) || norm.equalsIgnoreCase(fullKey)
                    || norm.replace('-', '_').equalsIgnoreCase(key.replace('-', '_'))) {
                return true;
            }
        }
        return false;
    }

    public void setProfiler(@Nullable CoreProfiler profiler) {
        this.profiler = profiler;
    }

    private boolean fireDenyEvent(@Nullable Island island, Player player, Location loc, IslandPermission permission) {
        try {
            if (Bukkit.getServer() != null) {
                IslandProtectionDenyEvent denyEvent = new IslandProtectionDenyEvent(island, player, loc, permission, PaperRuntime.isCurrentThreadAsync());
                Bukkit.getPluginManager().callEvent(denyEvent);
                return !denyEvent.isCancelled();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    public boolean isAllowed(Player player, Location loc, IslandPermission permission) {
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return true;
        }
        if (isInSpawnRegion(loc)) {
            boolean allowed = isAllowedInSpawnRegion(player, permission);
            emitDiagnosticIfActive(player, Optional.empty(), permission, allowed,
                    hasEffectiveBypass(player) ? "BYPASS" : "SPAWN_REGION");
            return allowed;
        }
        Optional<Island> islOpt = spatial.getIslandAt(loc);
        if (islOpt.isEmpty()) {
            boolean allowed = isOffIslandAllowed(player, permission);
            emitDiagnosticIfActive(player, Optional.empty(), permission, allowed,
                    hasEffectiveBypass(player) ? "BYPASS" : "OFF_ISLAND");
            return allowed;
        }
        Island island = islOpt.get();
        boolean bypass = hasEffectiveBypass(player);
        boolean permAllowed = island.permissions().hasPermission(player.getUniqueId(), permission);
        boolean allowed = permAllowed || bypass;
        emitDiagnosticIfActive(player, islOpt, permission, allowed,
                bypass && !permAllowed ? "BYPASS" : relationOf(island, player.getUniqueId()));
        return allowed;
    }

    public void checkPlayerAction(Cancellable event, Player player, Location loc, IslandPermission permission) {
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        long startNs = profiler != null ? System.nanoTime() : 0L;
        if (isInSpawnRegion(loc)) {
            boolean allowed = isAllowedInSpawnRegion(player, permission);
            emitDiagnosticIfActive(player, Optional.empty(), permission, allowed,
                    hasEffectiveBypass(player) ? "BYPASS" : "SPAWN_REGION");
            boolean denied = false;
            if (!allowed && fireDenyEvent(null, player, loc, permission)) {
                event.setCancelled(true);
                notifyDenied(player, permission);
                denied = true;
            }
            if (profiler != null) {
                profiler.recordProtectionCheck(denied, System.nanoTime() - startNs);
            }
            return;
        }
        Optional<Island> islOpt = spatial.getIslandAt(loc);
        if (islOpt.isEmpty()) {
            boolean allowed = isOffIslandAllowed(player, permission);
            emitDiagnosticIfActive(player, Optional.empty(), permission, allowed,
                    hasEffectiveBypass(player) ? "BYPASS" : "OFF_ISLAND");
            boolean denied = false;
            if (!allowed && fireDenyEvent(null, player, loc, permission)) {
                event.setCancelled(true);
                notifyDenied(player, permission);
                denied = true;
            }
            if (profiler != null) {
                profiler.recordProtectionCheck(denied, System.nanoTime() - startNs);
            }
            return;
        }
        checkOnIsland(event, player, islOpt.get(), permission, loc, startNs);
    }

    private boolean isOffIslandAllowed(Player player, IslandPermission permission) {
        if (allowOffIslandInteract.getAsBoolean() && isInteractionPermission(permission)) {
            return true;
        }
        return hasEffectiveBypass(player);
    }

    private static boolean isInteractionPermission(IslandPermission permission) {
        if (BuiltInPermissions.HANGING_MODIFY.equals(permission) || BuiltInPermissions.SPAWN_EGG.equals(permission)) {
            return false;
        }
        FlagGroup group = permission.group();
        return BuiltInFlagGroups.CONTAINERS.equals(group)
                || BuiltInFlagGroups.INTERACTION.equals(group)
                || BuiltInFlagGroups.REDSTONE.equals(group)
                || BuiltInFlagGroups.ENTITIES.equals(group);
    }

    public void checkOnIsland(Cancellable event, Player player, Island island, IslandPermission permission) {
        checkOnIsland(event, player, island, permission, player.getLocation(), profiler != null ? System.nanoTime() : 0L);
    }

    private void checkOnIsland(Cancellable event, Player player, Island island, IslandPermission permission, Location loc, long startNs) {
        boolean permAllowed = island.permissions().hasPermission(player.getUniqueId(), permission);
        boolean bypass = hasEffectiveBypass(player);
        boolean allowed = permAllowed || bypass;
        emitDiagnosticIfActive(player, Optional.of(island), permission, allowed,
                bypass && !permAllowed ? "BYPASS" : relationOf(island, player.getUniqueId()));
        if (allowed) {
            if (profiler != null) {
                profiler.recordProtectionCheck(false, System.nanoTime() - startNs);
            }
            return;
        }
        boolean denied = false;
        if (fireDenyEvent(island, player, loc, permission)) {
            event.setCancelled(true);
            notifyDenied(player, permission);
            denied = true;
        }
        if (profiler != null) {
            profiler.recordProtectionCheck(denied, System.nanoTime() - startNs);
        }
    }

    private void emitDiagnosticIfActive(
            Player player,
            Optional<Island> islandOpt,
            IslandPermission permission,
            boolean allowed,
            String relation
    ) {
        if (!diagnosticPlayers.contains(player.getUniqueId())) {
            return;
        }
        if (!feedbackCooldowns.tryAcquire(player.getUniqueId(), "diag", 400L)) {
            return;
        }
        Locale locale = player.locale();
        String voidLabel = localizedLabel(locale, "admin.why-void", "VOID");
        String islandLabel = islandOpt.map(i -> {
            String ownerName = Bukkit.getServer() != null ? Bukkit.getOfflinePlayer(i.owner()).getName() : null;
            return ownerName != null ? ownerName : i.id().toString().substring(0, 8);
        }).orElse(voidLabel);
        String relKey = "admin.why-relation." + relation.toLowerCase(Locale.ROOT).replace('_', '-');
        String relationLabel = localizedLabel(locale, relKey, relation);
        String resultLabel = localizedLabel(locale,
                allowed ? "admin.why-result-allow" : "admin.why-result-deny",
                allowed ? "ALLOW" : "DENY");
        messages.send(player, "admin.why-result",
                Placeholder.unparsed("island", islandLabel),
                Placeholder.unparsed("relation", relationLabel),
                Placeholder.unparsed("flag", permission.key().getKey()),
                Placeholder.unparsed("result", resultLabel));
    }

    private String localizedLabel(Locale locale, String key, String fallback) {
        if (messages.hasKey(locale, key)) {
            String raw = messages.raw(locale, key);
            if (raw != null && !raw.isBlank()) {
                return raw;
            }
        }
        return fallback;
    }

    private static String relationOf(Island island, UUID pid) {
        if (island.owner().equals(pid)) {
            return "OWNER";
        }
        if (island.membership().member(pid).isPresent()) {
            return "MEMBER";
        }
        if (island.membership().isActiveCoop(pid)) {
            return "COOP";
        }
        if (island.membership().isBanned(pid)) {
            return "BANNED";
        }
        return "GUEST";
    }

    public void notifyDenied(Player player, IslandPermission permission) {
        if (!feedbackCooldowns.tryAcquire(player.getUniqueId(), "notice", Math.max(0L, denyCooldownMsSupplier.getAsLong()))) {
            return;
        }
        Locale locale = player.locale();
        String permKey = "permissions." + permission.key().getKey();
        TagResolver flagTag = messages.hasKey(locale, permKey)
                ? Placeholder.component("flag", messages.render(locale, permKey))
                : Placeholder.unparsed("flag", permission.key().asString());
        messages.send(player, "protection.denied", flagTag);
        CoreConfig.FeedbackSection fb = feedbackConfig != null ? feedbackConfig.get() : null;
        if (fb != null) {
            fb.permissionDenySound().play(player);
        }
    }

    public static @Nullable Player resolvePlayerAttacker(@Nullable Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) {
            return p;
        }
        return null;
    }

    public static boolean isSameIsland(@Nullable Island a, @Nullable Island b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.id().equals(b.id());
    }
}
