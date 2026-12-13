package com.aether.sky.core;

import com.aether.config.paper.MessageBundle;
import com.aether.packet.AetherNettyIngress;
import com.aether.runtime.spatial.AsyncSpatialEngine;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.core.addon.AddonManagerImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.economy.CoreEconomyChargeListener;
import com.aether.sky.core.island.IslandCoopServiceImpl;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandGeometryServiceImpl;
import com.aether.sky.core.island.IslandLifecycleServiceImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.limit.QuotaResolverImpl;
import com.aether.sky.core.listener.BlockProtectionListener;
import com.aether.sky.core.listener.DirtyChunkListener;
import com.aether.sky.core.listener.EntityProtectionListener;
import com.aether.sky.core.listener.EnvironmentProtectionListener;
import com.aether.sky.core.listener.InteractionProtectionListener;
import com.aether.sky.core.listener.MovementAndBorderListener;
import com.aether.sky.core.listener.PlayerActionProtectionListener;
import com.aether.sky.core.listener.PlayerLifecycleListener;
import com.aether.sky.core.listener.ProtectionHelper;
import com.aether.sky.core.listener.VisitorProtectionListener;
import com.aether.sky.core.listener.WorldBoundaryListener;
import com.aether.sky.core.listener.WorldSafeguardListener;
import com.aether.sky.core.platform.ActionHintRegistryImpl;
import com.aether.sky.core.platform.IslandContextResolverImpl;
import com.aether.sky.core.platform.PlaceholderRegistryImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.visual.DefaultVisualService;
import com.aether.sky.core.world.TeleportServiceImpl;
import com.aether.sky.core.world.WorldManagerImpl;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;

/**
 * Wires all core Bukkit/Paper/Folia event listeners, async spatial border tracking,
 * and action hints for {@link AetherSkyCore}.
 */
final class CoreListenerRegistrar {

    private CoreListenerRegistrar() {}

    static void registerAll(
            AetherSkyCore core,
            Plugin plugin,
            Supplier<CoreConfig> configSupplier,
            MessageBundle messageBundle,
            ActionHintRegistryImpl actionHintRegistry,
            AddonManagerImpl addonManager,
            PlayerDataServiceImpl playerDataService,
            WorldManagerImpl worldManager,
            TeleportServiceImpl teleportService,
            VisitorProtectionListener visitorProtectionListener,
            ProtectionHelper protectionHelper,
            IslandGeometryServiceImpl geometryService,
            SpatialIslandIndex spatialIndex,
            DefaultVisualService visualService,
            IslandContextResolverImpl contextResolver,
            IslandCoreState islandState,
            HikariStorageEngine storage,
            IslandCoopServiceImpl coopService,
            QuotaResolverImpl quotaResolver,
            IslandLifecycleServiceImpl lifecycleService,
            PlaceholderRegistryImpl placeholderRegistry
    ) {
        var pm = Bukkit.getPluginManager();
        var coreCharges = new CoreEconomyChargeListener(
                () -> configSupplier.get().effectiveEconomy(), core::economy, messageBundle);
        coreCharges.registerHints(actionHintRegistry);
        registerResetLimitHint(core, actionHintRegistry, addonManager, playerDataService, messageBundle);

        pm.registerEvents(coreCharges, plugin);
        pm.registerEvents(worldManager, plugin);
        pm.registerEvents(teleportService, plugin);
        pm.registerEvents(visitorProtectionListener, plugin);
        pm.registerEvents(new BlockProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new InteractionProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new EntityProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new EnvironmentProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new PlayerActionProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new WorldBoundaryListener(protectionHelper, teleportService, geometryService,
                () -> configSupplier.get().protection()), plugin);
        pm.registerEvents(new WorldSafeguardListener(worldManager, () -> configSupplier.get().protection()), plugin);

        var movementListener = new MovementAndBorderListener(
                spatialIndex, worldManager, visualService, messageBundle,
                teleportService, () -> configSupplier.get().protection(), protectionHelper);
        movementListener.setExtendedDependencies(
                playerDataService, geometryService, contextResolver,
                () -> configSupplier.get().playerLifecycle(),
                () -> configSupplier.get().effectiveFeedback());
        movementListener.setPlugin(plugin);
        islandState.setSizeChangedHook(movementListener::refreshBordersForIsland);
        pm.registerEvents(movementListener, plugin);

        AetherNettyIngress.installBootstrap(plugin);
        var spatialEngine = AsyncSpatialEngine.sharedOrLocal(plugin);
        spatialEngine.subscribeAsync(plugin, 0.0, 0L, null, pose -> movementListener.onAsyncPose(spatialEngine, pose));

        var lifecycleListener = new PlayerLifecycleListener(
                plugin, storage, messageBundle, spatialIndex, worldManager,
                teleportService, () -> configSupplier.get().playerLifecycle(),
                pid -> {
                    coopService.handlePlayerQuitForCoops(pid);
                    protectionHelper.clearPlayerSession(pid);
                    quotaResolver.invalidatePlayer(pid);
                });
        lifecycleListener.setExtendedDependencies(playerDataService, lifecycleService, addonManager, contextResolver);
        pm.registerEvents(lifecycleListener, plugin);
        pm.registerEvents(new DirtyChunkListener(spatialIndex), plugin);
        pm.registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onLocaleChange(PlayerLocaleChangeEvent event) {
                placeholderRegistry.invalidatePlayer(event.getPlayer().getUniqueId(), "core");
            }
        }, plugin);
    }

    private static void registerResetLimitHint(
            AetherSkyCore core,
            ActionHintRegistryImpl actionHintRegistry,
            AddonManagerImpl addonManager,
            PlayerDataServiceImpl playerDataService,
            MessageBundle messageBundle
    ) {
        actionHintRegistry.register(ActionHintRegistry.RESET_ISLAND, "core", ac -> {
            Player p = ac.player();
            if (p == null || p.hasPermission(SkyPermissions.BYPASS_LIMITS)) {
                return null;
            }
            GameModeAddon gm = ac.gameMode();
            if (gm == null) {
                gm = addonManager.activeGameMode().orElse(null);
            }
            if (gm == null || gm.maxResets() <= 0) {
                return null;
            }
            int maxResets = core.quotas().resolveQuota(p, ac.island(), gm.gameModeId(), "resets", gm.maxResets());
            if (maxResets <= 0) {
                return null;
            }
            int used = playerDataService.meta(p.getUniqueId())
                    .getOrDefault(PlayerMetaKeys.resetCount(gm.gameModeId()), 0);
            boolean exhausted = used >= maxResets;
            var line = messageBundle.render(messageBundle.resolveLocale(p),
                    exhausted ? "player-cmd.reset-hint-exhausted" : "player-cmd.reset-hint-remaining",
                    Placeholder.unparsed("used", String.valueOf(used)),
                    Placeholder.unparsed("max", String.valueOf(maxResets)));
            return new ActionHintRegistry.ActionHint("core", null, null, null, line, exhausted);
        });
    }
}
