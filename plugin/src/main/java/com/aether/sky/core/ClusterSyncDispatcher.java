package com.aether.sky.core;

import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.sync.ClusterPresenceService;
import com.aether.sky.core.sync.RedisClusterSyncBus;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import com.aether.sky.core.world.TeleportServiceImpl;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Manages {@link ClusterSyncBus} subscription lifecycle and Folia-safe dispatch of incoming
 * cluster synchronization messages extracted from {@link AetherSkyCore}.
 */
final class ClusterSyncDispatcher {

    private final Plugin plugin;
    private final AetherScheduler scheduler;
    private final ClusterSyncBus syncBus;
    private final Supplier<CoreConfig> configSupplier;
    private final IslandCoreState islandState;
    private final PermissionTemplateServiceImpl templateService;
    private final CooldownServiceImpl cooldownService;
    private final ClusterPresenceService clusterPresenceService;
    private final MessageBundle messageBundle;
    private final SpatialIslandIndex spatialIndex;
    private final TeleportServiceImpl teleportService;
    private final Function<UUID, @Nullable Player> playerLookup;

    private @Nullable AutoCloseable subscription;

    ClusterSyncDispatcher(
            Plugin plugin,
            AetherScheduler scheduler,
            ClusterSyncBus syncBus,
            Supplier<CoreConfig> configSupplier,
            IslandCoreState islandState,
            PermissionTemplateServiceImpl templateService,
            CooldownServiceImpl cooldownService,
            ClusterPresenceService clusterPresenceService,
            MessageBundle messageBundle,
            SpatialIslandIndex spatialIndex,
            TeleportServiceImpl teleportService
    ) {
        this(plugin, scheduler, syncBus, configSupplier, islandState, templateService,
                cooldownService, clusterPresenceService, messageBundle, spatialIndex, teleportService,
                Bukkit::getPlayer);
    }

    ClusterSyncDispatcher(
            Plugin plugin,
            AetherScheduler scheduler,
            ClusterSyncBus syncBus,
            Supplier<CoreConfig> configSupplier,
            IslandCoreState islandState,
            PermissionTemplateServiceImpl templateService,
            CooldownServiceImpl cooldownService,
            ClusterPresenceService clusterPresenceService,
            MessageBundle messageBundle,
            SpatialIslandIndex spatialIndex,
            TeleportServiceImpl teleportService,
            Function<UUID, @Nullable Player> playerLookup
    ) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.syncBus = syncBus;
        this.configSupplier = configSupplier;
        this.islandState = islandState;
        this.templateService = templateService;
        this.cooldownService = cooldownService;
        this.clusterPresenceService = clusterPresenceService;
        this.messageBundle = messageBundle;
        this.spatialIndex = spatialIndex;
        this.teleportService = teleportService;
        this.playerLookup = playerLookup;
    }

    void start() {
        if (syncBus instanceof RedisClusterSyncBus redisSync) {
            this.subscription = redisSync.subscribe(this::handleMessage);
            redisSync.startSubscriber();
            plugin.getComponentLogger().info("Enabled Redis ClusterSyncBus (node={}).", redisSync.nodeId());
        } else if (syncBus instanceof SqlClusterSyncBus sqlSync) {
            sqlSync.initializeCursorSync();
            this.subscription = sqlSync.subscribe(this::handleMessage);
            plugin.getComponentLogger().info("Enabled SQL ClusterSyncBus (node={}, pollMs={}).",
                    sqlSync.nodeId(), Math.max(500L, configSupplier.get().cluster().pollIntervalMs()));
        }
    }

    void stop() {
        if (syncBus instanceof RedisClusterSyncBus redisSync) {
            redisSync.close();
        }
        if (subscription != null) {
            try {
                subscription.close();
            } catch (Exception ignored) {
            }
            subscription = null;
        }
    }

    void handleMessage(ClusterSyncBus.SyncMessage msg) {
        switch (msg.action()) {
            case ISLAND_UPDATED, PERMISSION_CHANGED, ISLAND_DELETED -> {
                if (msg.islandId() != null) {
                    islandState.reloadIslandFromStorage(msg.islandId());
                }
            }
            case TEMPLATE_UPDATED -> templateService.reloadPresets();
            case COOLDOWN_UPDATED -> scheduler.runAsync(cooldownService::loadAllSync);
            case PLAYER_PRESENCE -> {
                if (msg.targetPlayerId() != null && msg.payload() != null) {
                    clusterPresenceService.handleRemotePresence(msg.targetPlayerId(), msg.sourceNode(), msg.payload());
                }
            }
            case INVITE_SENT -> {
                if (msg.targetPlayerId() != null && msg.payload() != null) {
                    Player target = playerLookup.apply(msg.targetPlayerId());
                    if (target != null && target.isOnline()) {
                        scheduler.runForEntity(target, () -> {
                            if (target.isOnline()) {
                                messageBundle.send(target, "cluster.invite-received",
                                        Placeholder.unparsed("player", msg.payload()));
                            }
                        }, null);
                    }
                }
            }
            case PLAYER_EVACUATED -> {
                if (msg.targetPlayerId() != null && msg.islandId() != null) {
                    Player online = playerLookup.apply(msg.targetPlayerId());
                    if (online != null && online.isOnline()) {
                        scheduler.runForEntity(online, () -> {
                            if (!online.isOnline()) return;
                            spatialIndex.getIslandAt(online.getLocation())
                                    .filter(here -> here.id().equals(msg.islandId()))
                                    .ifPresent(here -> teleportService.teleportToSpawn(online).thenAccept(ok -> {
                                        if (ok) {
                                            messageBundle.send(online, "island.evacuated");
                                        }
                                    }));
                        }, null);
                    }
                }
            }
        }
    }
}
