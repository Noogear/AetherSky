package com.aether.sky.core.listener;

import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Consumes deferred offline player lifecycle actions (evacuation and inventory/state clearing)
 * and handles join-to-island, first-login island creation, cross-server teleports, and island respawn routing.
 */
public final class PlayerLifecycleListener implements Listener {

    private final @Nullable AetherScheduler scheduler;
    private final HikariStorageEngine storage;
    private final MessageBundle messages;
    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final @Nullable TeleportService teleports;
    private final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    private final @Nullable Consumer<UUID> onPlayerQuit;
    private volatile @Nullable PlayerDataServiceImpl playerData;
    private volatile @Nullable IslandLifecycleService lifecycleService;
    private volatile @Nullable AddonManager addonManager;
    private volatile @Nullable IslandContextResolver contextResolver;

    public PlayerLifecycleListener(
            Plugin plugin,
            HikariStorageEngine storage,
            MessageBundle messages,
            SpatialIndex spatial,
            WorldManager worlds
    ) {
        this(plugin, storage, messages, spatial, worlds, null, PlayerLifecycleListener::defaultLifecycle, null);
    }

    public PlayerLifecycleListener(
            Plugin plugin,
            HikariStorageEngine storage,
            MessageBundle messages,
            SpatialIndex spatial,
            WorldManager worlds,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig
    ) {
        this(plugin, storage, messages, spatial, worlds, teleports, lifecycleConfig, null);
    }

    public PlayerLifecycleListener(
            Plugin plugin,
            HikariStorageEngine storage,
            MessageBundle messages,
            SpatialIndex spatial,
            WorldManager worlds,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig,
            @Nullable Consumer<UUID> onPlayerQuit
    ) {
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.storage = storage;
        this.messages = messages;
        this.spatial = spatial;
        this.worlds = worlds;
        this.teleports = teleports;
        this.lifecycleConfig = lifecycleConfig;
        this.onPlayerQuit = onPlayerQuit;
    }

    public void setExtendedDependencies(
            @Nullable PlayerDataServiceImpl playerData,
            @Nullable IslandLifecycleService lifecycleService,
            @Nullable AddonManager addonManager,
            @Nullable IslandContextResolver contextResolver
    ) {
        this.playerData = playerData;
        this.lifecycleService = lifecycleService;
        this.addonManager = addonManager;
        this.contextResolver = contextResolver;
    }

    private static CoreConfig.PlayerLifecycleSection defaultLifecycle() {
        return CoreConfig.PlayerLifecycleSection.DEFAULTS;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID pid = player.getUniqueId();
        boolean hadProfileBefore = playerData != null && playerData.findById(pid).isPresent();
        if (playerData != null) {
            playerData.recordJoin(player);
        }

        storage.consumePendingPlayerClear(pid).thenAccept(pendingClear -> {
            if (pendingClear == null || !pendingClear.hasAnyClear() || Bukkit.getServer() == null) {
                return;
            }
            var policy = new CoreConfig.ClearPolicy(
                    pendingClear.clearInventory(),
                    pendingClear.clearEnderChest(),
                    pendingClear.clearExperience(),
                    pendingClear.clearEffects(),
                    pendingClear.resetHealth(),
                    pendingClear.resetHunger()
            );
            scheduler.runForEntity(player, () -> {
                if (!player.isOnline()) {
                    return;
                }
                IslandCoreState.applyClearToOnlinePlayer(player, policy);
                messages.send(player, "island.offline-cleared");
            }, null);
        });

        storage.consumePendingPlayerAction(pid).thenAccept(action -> {
            if (Bukkit.getServer() == null) {
                return;
            }
            if (action != null && "EVACUATE".equals(action.action())) {
                scheduler.runForEntity(player, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    Location loc = player.getLocation();
                    if (loc.getWorld() == null || !worlds.isIslandWorld(loc.getWorld().getName())) {
                        return;
                    }
                    Optional<Island> currentIsland = spatial.getIslandAt(loc);
                    boolean stillInsideEvictingIsland = action.islandId() != null
                            && currentIsland.map(i -> i.id().equals(action.islandId())).orElse(false);
                    boolean strandedOutsideIsland = currentIsland.isEmpty();
                    if (!stillInsideEvictingIsland && !strandedOutsideIsland) {
                        return;
                    }
                    player.setFallDistance(0f);
                    if (teleports != null) {
                        teleports.teleportToSpawn(player);
                    } else {
                        Location spawn = resolveFallbackSpawn();
                        if (spawn != null) {
                            player.teleportAsync(spawn);
                        }
                    }
                    messages.send(player, "island.evacuated");
                }, null);
                return;
            }

            storage.consumeCrossServerTeleport(pid).thenAccept(crossPoint -> {
                if (crossPoint != null && teleports != null && Bukkit.getServer() != null) {
                    teleports.teleportSafe(player, crossPoint);
                    return;
                }
                CoreConfig.PlayerLifecycleSection cfg = lifecycleConfig.get();
                if (!hadProfileBefore && cfg.createIslandOnFirstLogin()
                        && lifecycleService != null && addonManager != null
                        && !addonManager.gameModes().isEmpty()
                        && spatial.getIslandsByMember(pid).isEmpty()) {
                    String targetGm = cfg.firstLoginGameMode();
                    Optional<GameModeAddon> gmOpt = contextResolver != null
                            ? contextResolver.resolveGameMode(player, targetGm)
                            : (targetGm != null && !targetGm.isBlank()
                                    ? addonManager.getGameMode(targetGm.trim())
                                    : Optional.empty());
                    if (gmOpt.isPresent()) {
                        lifecycleService.createIsland(pid, gmOpt.get(), null, true).thenAccept(created -> {
                            if (teleports != null && player.isOnline()) {
                                teleports.teleportToIsland(player, created, "default");
                            }
                        });
                    }
                    return;
                }
                if (teleports != null && cfg.teleportOnJoinToOwnIsland()) {
                    scheduler.runForEntity(player, () -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        Optional<Island> targetOpt = contextResolver != null
                                ? contextResolver.resolveForPlayer(player)
                                : Optional.empty();
                        if (targetOpt.isEmpty()) {
                            return;
                        }
                        Island target = targetOpt.get();
                        Optional<Island> current = spatial.getIslandAt(player.getLocation());
                        if (current.map(i -> i.id().equals(target.id())).orElse(false)) {
                            return;
                        }
                        teleports.teleportToIsland(player, target, "default");
                    }, null);
                }
            });
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        if (playerData != null) {
            playerData.recordQuit(pid);
        }
        if (onPlayerQuit != null) {
            onPlayerQuit.accept(pid);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        CoreConfig.PlayerLifecycleSection cfg = lifecycleConfig.get();
        if (!cfg.teleportOnRespawnToIsland()) {
            return;
        }
        if (cfg.respectBedAndAnchorRespawn() && (event.isBedSpawn() || event.isAnchorSpawn())) {
            return;
        }
        Player player = event.getPlayer();
        Location deathLoc = player.getLocation();
        if (deathLoc.getWorld() == null || !worlds.isIslandWorld(deathLoc.getWorld().getName())) {
            return;
        }
        Optional<Island> islandOpt = contextResolver != null
                ? contextResolver.resolveForPlayer(player)
                : worlds.gameModeForWorld(deathLoc.getWorld().getName())
                        .flatMap(gm -> spatial.getIslandByMember(player.getUniqueId(), gm));
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        IslandPoint home = island.geometry().home("default")
                .orElseGet(() -> IslandPoint.of(
                        island.geometry().primaryWorld(),
                        island.geometry().centerX() + 0.5,
                        island.geometry().centerY() + 1.0,
                        island.geometry().centerZ() + 0.5
                ));
        Location loc = home.toLocation();
        if (loc != null && loc.getWorld() != null) {
            event.setRespawnLocation(loc);
        }
    }

    private static @Nullable Location resolveFallbackSpawn() {
        var loaded = Bukkit.getWorlds();
        return loaded.isEmpty() ? null : loaded.getFirst().getSpawnLocation();
    }
}
