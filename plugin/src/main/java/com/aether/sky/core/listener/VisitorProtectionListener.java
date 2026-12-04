package com.aether.sky.core.listener;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Handles core visitor safety (invincibility, keep-inventory) and falling/visitor command restrictions.
 */
public final class VisitorProtectionListener implements Listener {

    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final MessageBundle messages;
    private final ProtectionHelper helper;
    private final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;

    public VisitorProtectionListener(
            SpatialIndex spatial,
            WorldManager worlds,
            MessageBundle messages,
            ProtectionHelper helper,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig
    ) {
        this.spatial = spatial;
        this.worlds = worlds;
        this.messages = messages;
        this.helper = helper;
        this.lifecycleConfig = lifecycleConfig;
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
