package com.aether.sky.addon.advancements;

import com.aether.sky.addon.biomes.BiomePostChangeEvent;
import com.aether.sky.api.addon.AddonContext;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Classload-isolated soft-dependency bridge for {@code AS-Biomes}, only loaded when the
 * {@code as_biomes} addon is present.
 */
final class BiomeSignalBridge implements Listener {

    private final IslandAdvancementBridge bridge;

    BiomeSignalBridge(IslandAdvancementBridge bridge) {
        this.bridge = Objects.requireNonNull(bridge, "bridge");
    }

    static void register(AddonContext ctx, Plugin hostPlugin, IslandAdvancementBridge bridge) {
        ctx.onCleanup(bridge.declareChannel(hostPlugin, IslandAdvancementBridge.BIOME_CHANGE));
        ctx.registerListener(new BiomeSignalBridge(bridge));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBiomeChange(BiomePostChangeEvent event) {
        if (!bridge.hasDemand(IslandAdvancementBridge.BIOME_CHANGE)) return;
        UUID actorId = event.actorId() != null ? event.actorId() : event.island().owner();
        Player actor = actorId == null ? null : bridge.findOnlinePlayer(actorId);
        if (actor == null) return;
        bridge.publish(IslandAdvancementBridge.BIOME_CHANGE, actor, event.island().id(), Map.of(
                "biome", event.biomeKey().toString().toLowerCase(Locale.ROOT),
                "scope", event.scope().name().toLowerCase(Locale.ROOT),
                "environment", event.environment().name().toLowerCase(Locale.ROOT),
                "cause", event.cause().name().toLowerCase(Locale.ROOT),
                "chunks", Integer.toString(event.chunksUpdated())
        ));
    }
}
