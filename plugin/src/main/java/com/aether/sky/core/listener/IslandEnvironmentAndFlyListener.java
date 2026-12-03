package com.aether.sky.core.listener;

import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.IslandLimitReachedEvent;
import com.aether.sky.api.event.IslandPermissionChangeEvent;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.core.diagnostics.CoreProfiler;
import org.bukkit.entity.EntityType;
import com.aether.sky.api.event.IslandSettingChangeEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Hopper;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Handles island flight, client time/weather locks, offline redstone/growth toggles,
 * visitor invincibility & keep-inventory, command restrictions, and island block/entity limits.
 */
public final class IslandEnvironmentAndFlyListener implements Listener {

    private final @Nullable AetherScheduler scheduler;
    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final PlayerDataService players;
    private final MessageBundle messages;
    private final ProtectionHelper helper;
    private final Supplier<CoreConfig.LimitsSection> limitsConfig;
    private final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    private volatile Supplier<CoreConfig.ProtectionSection> protectionConfig = () -> CoreConfig.ProtectionSection.DEFAULTS;
    private final Set<UUID> managedFlyPlayers = ConcurrentHashMap.newKeySet();
    private volatile Predicate<UUID> afkChecker = id -> false;
    private volatile QuotaResolver quotaResolver = QuotaResolver.NOOP;
    private volatile @Nullable CoreProfiler profiler;

    public IslandEnvironmentAndFlyListener(
            Plugin plugin,
            SpatialIndex spatial,
            WorldManager worlds,
            PlayerDataService players,
            MessageBundle messages,
            ProtectionHelper helper,
            Supplier<CoreConfig.LimitsSection> limitsConfig,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig
    ) {
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.spatial = spatial;
        this.worlds = worlds;
        this.players = players;
        this.messages = messages;
        this.helper = helper;
        this.limitsConfig = limitsConfig;
        this.lifecycleConfig = lifecycleConfig;
    }

    public void setQuotaResolver(@Nullable QuotaResolver quotaResolver) {
        this.quotaResolver = quotaResolver != null ? quotaResolver : QuotaResolver.NOOP;
    }

    public void setProtectionConfig(@Nullable Supplier<CoreConfig.ProtectionSection> protectionConfig) {
        this.protectionConfig = protectionConfig != null ? protectionConfig : () -> CoreConfig.ProtectionSection.DEFAULTS;
    }

    public void setProfiler(@Nullable CoreProfiler profiler) {
        this.profiler = profiler;
    }

    private boolean fireLimitReached(Island island, IslandLimitReachedEvent.LimitKind kind, String key, int cur, int limit, @Nullable Player actor) {
        try {
            if (Bukkit.getServer() != null) {
                IslandLimitReachedEvent ev = new IslandLimitReachedEvent(island, kind, key, cur, limit, actor, com.aether.runtime.PaperRuntime.isCurrentThreadAsync());
                Bukkit.getPluginManager().callEvent(ev);
                if (ev.isCancelled()) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        if (profiler != null) {
            profiler.recordLimitBlock();
        }
        return true;
    }

    private static IslandMetaKey<Integer> blockLimitMetaKey(Material type) {
        return IslandMetaKey.ofInt(new NamespacedKey("aethersky", "limit_block_" + type.name().toLowerCase(Locale.ROOT)));
    }

    public void setAfkChecker(@Nullable Predicate<UUID> afkChecker) {
        this.afkChecker = afkChecker != null ? afkChecker : id -> false;
    }

    public void onIslandTransition(Player player, @Nullable Island nextIsland) {
        syncPlayerFly(player, nextIsland);
        syncPlayerEnvironment(player, nextIsland);
    }

    public void refreshOnlinePlayersOnIsland(Island island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            spatial.getIslandAt(p.getLocation())
                    .filter(here -> here.id().equals(island.id()))
                    .ifPresent(here -> scheduler.runForEntity(p, () -> {
                        if (p.isOnline()) {
                            onIslandTransition(p, here);
                        }
                    }, null));
        }
    }

    public void syncPlayerFlyNow(Player player) {
        Island here = spatial.getIslandAt(player.getLocation()).orElse(null);
        syncPlayerFly(player, here);
    }

    private void syncPlayerFly(Player player, @Nullable Island island) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        UUID pid = player.getUniqueId();
        boolean inIslandWorld = worlds.isIslandWorld(player.getWorld().getName());
        boolean wantFly = players.getOrDefault(pid).flyEnabled();
        boolean allowed = inIslandWorld && island != null && wantFly
                && (helper.hasEffectiveBypass(player)
                || player.hasPermission("aethersky.fly.bypass")
                || island.permissions().hasPermission(pid, BuiltInPermissions.ISLAND_FLY));
        if (allowed) {
            managedFlyPlayers.add(pid);
            if (!player.getAllowFlight()) {
                player.setAllowFlight(true);
            }
            return;
        }
        if (managedFlyPlayers.remove(pid)) {
            if (player.isFlying()) {
                player.setFlying(false);
            }
            if (player.getAllowFlight()) {
                player.setAllowFlight(false);
            }
            player.setFallDistance(0f);
            if (wantFly && !inIslandWorld || (wantFly && island == null)) {
                messages.send(player, "island.fly-disabled-left");
            }
        }
    }

    private void syncPlayerEnvironment(Player player, @Nullable Island island) {
        if (island == null || !worlds.isIslandWorld(player.getWorld().getName())) {
            player.resetPlayerTime();
            player.resetPlayerWeather();
            return;
        }
        if (island.permissions().getSetting(BuiltInSettings.TIME_LOCK_DAY)) {
            player.setPlayerTime(protectionConfig.get().timeLockDayTicks(), false);
        } else if (island.permissions().getSetting(BuiltInSettings.TIME_LOCK_NIGHT)) {
            player.setPlayerTime(protectionConfig.get().timeLockNightTicks(), false);
        } else {
            player.resetPlayerTime();
        }

        if (island.permissions().getSetting(BuiltInSettings.WEATHER_LOCK_CLEAR)) {
            player.setPlayerWeather(WeatherType.CLEAR);
        } else if (island.permissions().getSetting(BuiltInSettings.WEATHER_LOCK_RAIN)) {
            player.setPlayerWeather(WeatherType.DOWNFALL);
        } else {
            player.resetPlayerWeather();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        scheduler.runForEntity(p, () -> {
            if (p.isOnline()) {
                onIslandTransition(p, spatial.getIslandAt(p.getLocation()).orElse(null));
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        onIslandTransition(p, spatial.getIslandAt(p.getLocation()).orElse(null));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        if (event.getNewGameMode() == GameMode.SURVIVAL || event.getNewGameMode() == GameMode.ADVENTURE) {
            Player p = event.getPlayer();
            scheduler.runForEntity(p, () -> {
                if (p.isOnline()) {
                    syncPlayerFlyNow(p);
                }
            }, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        managedFlyPlayers.remove(pid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSettingChange(IslandSettingChangeEvent event) {
        IslandSetting s = event.setting();
        if (BuiltInSettings.TIME_LOCK_DAY.equals(s)
                || BuiltInSettings.TIME_LOCK_NIGHT.equals(s)
                || BuiltInSettings.WEATHER_LOCK_CLEAR.equals(s)
                || BuiltInSettings.WEATHER_LOCK_RAIN.equals(s)) {
            refreshOnlinePlayersOnIsland(event.island());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPermissionChange(IslandPermissionChangeEvent event) {
        if (BuiltInPermissions.ISLAND_FLY.equals(event.permission())) {
            refreshOnlinePlayersOnIsland(event.island());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRedstone(BlockRedstoneEvent event) {
        if (event.getNewCurrent() <= 0 || event.getOldCurrent() > 0) {
            return;
        }
        Location loc = event.getBlock().getLocation();
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().permissions().getSetting(BuiltInSettings.OFFLINE_REDSTONE)
                && !isTeamActiveOnline(island.get())) {
            event.setNewCurrent(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockGrow(BlockGrowEvent event) {
        Location loc = event.getBlock().getLocation();
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().permissions().getSetting(BuiltInSettings.OFFLINE_GROWTH)
                && !isTeamActiveOnline(island.get())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        Location loc = event.getLocation();
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().permissions().getSetting(BuiltInSettings.OFFLINE_GROWTH)
                && !isTeamActiveOnline(island.get())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVisitorDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().membership().isTrusted(player.getUniqueId())
                && island.get().permissions().getSetting(BuiltInSettings.VISITOR_INVINCIBLE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onVisitorDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        Location loc = player.getLocation();
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().membership().isTrusted(player.getUniqueId())
                && island.get().permissions().getSetting(BuiltInSettings.VISITOR_KEEP_INVENTORY)) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (helper.hasEffectiveBypass(player)) {
            return;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        String cmd = extractRootCommand(event.getMessage());
        if (cmd.isEmpty()) {
            return;
        }
        CoreConfig.PlayerLifecycleSection lifecycle = lifecycleConfig.get();
        if (player.getFallDistance() > lifecycle.fallingThreshold() && !player.isFlying() && !player.isGliding()
                && matchesCommand(cmd, lifecycle.fallingBlockedCommands())) {
            event.setCancelled(true);
            messages.send(player, "protection.command-blocked-falling");
            return;
        }
        Optional<Island> island = spatial.getIslandAt(loc);
        if (island.isPresent()
                && !island.get().membership().isTrusted(player.getUniqueId())
                && matchesCommand(cmd, lifecycle.visitorBlockedCommands())) {
            event.setCancelled(true);
            messages.send(player, "protection.command-blocked-visitor");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        Location loc = event.getLocation();
        if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        int maxTotal = limitsConfig.get().maxEntitiesPerIsland();
        boolean hasTypedLimits = !limitsConfig.get().effectiveEntityLimits().isEmpty();
        if (maxTotal <= 0 && !hasTypedLimits) {
            return;
        }
        Optional<Island> islandOpt = spatial.getIslandAt(loc);
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        if (maxTotal > 0) {
            int current = countLoadedEntities(loc.getWorld(), island, null);
            if (current >= maxTotal && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.ENTITY, "ALL", current, maxTotal, null)) {
                event.setCancelled(true);
                return;
            }
        }
        if (hasTypedLimits) {
            EntityType entityType = event.getEntityType();
            int typeLimit = quotaResolver.resolveEntityLimit(island, null, entityType);
            if (typeLimit > 0) {
                int typeCount = countLoadedEntities(loc.getWorld(), island, entityType);
                if (typeCount >= typeLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.ENTITY, entityType.name(), typeCount, typeLimit, null)) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockLimitPlace(BlockPlaceEvent event) {
        Location loc = event.getBlockPlaced().getLocation();
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> islandOpt = spatial.getIslandAt(loc);
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        Material type = event.getBlockPlaced().getType();
        Player actor = event.getPlayer();
        int effectiveLimit = quotaResolver.resolveBlockLimit(island, actor, type);
        if (effectiveLimit <= 0) {
            return;
        }
        if (type == Material.HOPPER) {
            int count = countTileEntities(loc.getWorld(), island, Hopper.class);
            if (count >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), count, effectiveLimit, actor)) {
                event.setCancelled(true);
                messages.send(actor, "protection.limit-reached");
            }
            return;
        }
        if (type == Material.SPAWNER) {
            int count = countTileEntities(loc.getWorld(), island, CreatureSpawner.class);
            if (count >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), count, effectiveLimit, actor)) {
                event.setCancelled(true);
                messages.send(actor, "protection.limit-reached");
            }
            return;
        }
        IslandMetaKey<Integer> key = blockLimitMetaKey(type);
        int cur = island.meta().get(key).orElse(0);
        if (cur >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), cur, effectiveLimit, actor)) {
            event.setCancelled(true);
            messages.send(actor, "protection.limit-reached");
            return;
        }
        island.meta().set(key, cur + 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonBreak(BlockBreakEvent event) {
        Material type = event.getBlock().getType();
        if (type == Material.HOPPER || type == Material.SPAWNER) {
            return;
        }
        Location loc = event.getBlock().getLocation();
        if (!worlds.isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        spatial.getIslandAt(loc).ifPresent(isl -> {
            IslandMetaKey<Integer> key = blockLimitMetaKey(type);
            int cur = isl.meta().get(key).orElse(0);
            if (cur > 0) {
                isl.meta().set(key, cur - 1);
            }
        });
    }

    private boolean isTeamActiveOnline(Island island) {
        if (isOnlineNonAfk(island.owner())) {
            return true;
        }
        for (IslandMember member : island.membership().members()) {
            if (isOnlineNonAfk(member.playerId())) {
                return true;
            }
        }
        return false;
    }

    private boolean isOnlineNonAfk(UUID playerId) {
        Player online = Bukkit.getPlayer(playerId);
        return online != null && online.isOnline() && !afkChecker.test(playerId);
    }

    private static int countLoadedEntities(World world, Island island, @Nullable EntityType filterType) {
        int minCx = island.geometry().minBlockX() >> 4;
        int maxCx = island.geometry().maxBlockX() >> 4;
        int minCz = island.geometry().minBlockZ() >> 4;
        int maxCz = island.geometry().maxBlockZ() >> 4;
        int count = 0;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!world.isChunkLoaded(cx, cz) || !Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(cx, cz);
                for (var entity : chunk.getEntities()) {
                    if (entity instanceof Player) {
                        continue;
                    }
                    if (filterType == null || entity.getType() == filterType) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static int countTileEntities(World world, Island island, Class<? extends BlockState> type) {
        int minCx = island.geometry().minBlockX() >> 4;
        int maxCx = island.geometry().maxBlockX() >> 4;
        int minCz = island.geometry().minBlockZ() >> 4;
        int maxCz = island.geometry().maxBlockZ() >> 4;
        int count = 0;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!world.isChunkLoaded(cx, cz) || !Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(cx, cz);
                for (BlockState state : chunk.getTileEntities(false)) {
                    if (type.isInstance(state) && island.geometry().contains(state.getX(), state.getZ())) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static String extractRootCommand(String rawMessage) {
        if (rawMessage == null || !rawMessage.startsWith("/")) {
            return "";
        }
        String trimmed = rawMessage.substring(1).trim();
        int space = trimmed.indexOf(' ');
        String head = space >= 0 ? trimmed.substring(0, space) : trimmed;
        int colon = head.indexOf(':');
        if (colon >= 0 && colon + 1 < head.length()) {
            head = head.substring(colon + 1);
        }
        return head.toLowerCase(Locale.ROOT);
    }

    private static boolean matchesCommand(String cmd, @Nullable List<String> blocked) {
        if (blocked == null || blocked.isEmpty()) {
            return false;
        }
        for (String entry : blocked) {
            if (entry != null && entry.trim().toLowerCase(Locale.ROOT).equals(cmd)) {
                return true;
            }
        }
        return false;
    }
}
