package com.aether.sky.core;

import com.aether.config.paper.MessageBundle;
import com.aether.kernel.ReloadCoordinator;
import com.aether.kernel.ReloadPrepared;
import com.aether.kernel.ReloadReport;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.sync.ClusterPresenceService;
import com.aether.sky.core.world.TeleportServiceImpl;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * P0-21 regression test: verifies Folia-safe dispatch of cluster sync events
 * ({@code PLAYER_EVACUATED} &amp; {@code INVITE_SENT} via {@code scheduler.runForEntity},
 * {@code COOLDOWN_UPDATED} via {@code scheduler.runAsync}) and atomic {@link ReloadCoordinator} behavior.
 */
class SkyClusterAsyncFoliaSafetyTest {

    @Test
    void playerEvacuatedDispatchesStrictlyThroughEntitySchedulerAndEvacuatesMatchingIsland() {
        Plugin plugin = mock(Plugin.class);
        AetherScheduler scheduler = mock(AetherScheduler.class);
        ClusterSyncBus syncBus = mock(ClusterSyncBus.class);
        IslandCoreState islandState = mock(IslandCoreState.class);
        PermissionTemplateServiceImpl templateService = mock(PermissionTemplateServiceImpl.class);
        CooldownServiceImpl cooldownService = mock(CooldownServiceImpl.class);
        ClusterPresenceService presenceService = mock(ClusterPresenceService.class);
        MessageBundle messages = mock(MessageBundle.class);
        SpatialIslandIndex spatialIndex = mock(SpatialIslandIndex.class);
        TeleportServiceImpl teleportService = mock(TeleportServiceImpl.class);

        UUID playerId = UUID.randomUUID();
        UUID islandId = UUID.randomUUID();
        Player online = mock(Player.class);
        Location loc = mock(Location.class);
        Island island = mock(Island.class);

        when(online.isOnline()).thenReturn(true);
        when(online.getLocation()).thenReturn(loc);
        when(island.id()).thenReturn(islandId);
        when(spatialIndex.getIslandAt(loc)).thenReturn(Optional.of(island));
        when(teleportService.teleportToSpawn(online)).thenReturn(CompletableFuture.completedFuture(true));

        ClusterSyncDispatcher dispatcher = new ClusterSyncDispatcher(
                plugin, scheduler, syncBus, () -> null, islandState, templateService,
                cooldownService, presenceService, messages, spatialIndex, teleportService,
                id -> playerId.equals(id) ? online : null
        );

        ClusterSyncBus.SyncMessage msg = new ClusterSyncBus.SyncMessage(
                ClusterSyncBus.SyncAction.PLAYER_EVACUATED, islandId, null, playerId, "node-b", null
        );
        dispatcher.handleMessage(msg);

        // Must NOT touch getLocation() or teleportToSpawn() synchronously on the Netty/cluster thread!
        verify(online, never()).getLocation();
        verify(teleportService, never()).teleportToSpawn(any());

        ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(1)).runForEntity(eq(online), taskCaptor.capture(), isNull());

        // Executing the captured entity-region task performs evacuation and notifies the player
        taskCaptor.getValue().run();
        verify(teleportService, times(1)).teleportToSpawn(online);
        verify(messages, times(1)).send(online, "island.evacuated");
    }

    @Test
    void cooldownUpdatedDispatchesStrictlyThroughAsyncScheduler() {
        Plugin plugin = mock(Plugin.class);
        AetherScheduler scheduler = mock(AetherScheduler.class);
        ClusterSyncBus syncBus = mock(ClusterSyncBus.class);
        IslandCoreState islandState = mock(IslandCoreState.class);
        PermissionTemplateServiceImpl templateService = mock(PermissionTemplateServiceImpl.class);
        CooldownServiceImpl cooldownService = mock(CooldownServiceImpl.class);
        ClusterPresenceService presenceService = mock(ClusterPresenceService.class);
        MessageBundle messages = mock(MessageBundle.class);
        SpatialIslandIndex spatialIndex = mock(SpatialIslandIndex.class);
        TeleportServiceImpl teleportService = mock(TeleportServiceImpl.class);

        ClusterSyncDispatcher dispatcher = new ClusterSyncDispatcher(
                plugin, scheduler, syncBus, () -> null, islandState, templateService,
                cooldownService, presenceService, messages, spatialIndex, teleportService,
                _ -> null
        );

        ClusterSyncBus.SyncMessage msg = new ClusterSyncBus.SyncMessage(
                ClusterSyncBus.SyncAction.COOLDOWN_UPDATED, null, null, null, "node-b", null
        );
        dispatcher.handleMessage(msg);

        // Must NOT invoke loadAllSync() synchronously on caller thread
        verify(cooldownService, never()).loadAllSync();

        ArgumentCaptor<Runnable> asyncCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(1)).runAsync(asyncCaptor.capture());

        asyncCaptor.getValue().run();
        verify(cooldownService, times(1)).loadAllSync();
    }

    @Test
    void inviteSentDispatchesViaEntityScheduler() {
        Plugin plugin = mock(Plugin.class);
        AetherScheduler scheduler = mock(AetherScheduler.class);
        ClusterSyncBus syncBus = mock(ClusterSyncBus.class);
        IslandCoreState islandState = mock(IslandCoreState.class);
        PermissionTemplateServiceImpl templateService = mock(PermissionTemplateServiceImpl.class);
        CooldownServiceImpl cooldownService = mock(CooldownServiceImpl.class);
        ClusterPresenceService presenceService = mock(ClusterPresenceService.class);
        MessageBundle messages = mock(MessageBundle.class);
        SpatialIslandIndex spatialIndex = mock(SpatialIslandIndex.class);
        TeleportServiceImpl teleportService = mock(TeleportServiceImpl.class);

        UUID playerId = UUID.randomUUID();
        Player target = mock(Player.class);
        when(target.isOnline()).thenReturn(true);

        ClusterSyncDispatcher dispatcher = new ClusterSyncDispatcher(
                plugin, scheduler, syncBus, () -> null, islandState, templateService,
                cooldownService, presenceService, messages, spatialIndex, teleportService,
                id -> playerId.equals(id) ? target : null
        );

        ClusterSyncBus.SyncMessage msg = new ClusterSyncBus.SyncMessage(
                ClusterSyncBus.SyncAction.INVITE_SENT, null, null, playerId, "node-b", "Alice"
        );
        dispatcher.handleMessage(msg);

        verify(messages, never()).send(eq(target), eq("cluster.invite-received"), any());
        ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(1)).runForEntity(eq(target), taskCaptor.capture(), isNull());
        taskCaptor.getValue().run();
        verify(messages, times(1)).send(eq(target), eq("cluster.invite-received"), any());
    }

    @Test
    void reloadCoordinatorCommitsTwoPhaseAndRollsBackOnFailure() {
        ReloadCoordinator coordinator = new ReloadCoordinator();
        AtomicReference<String> state = new AtomicReference<>("v1");
        AtomicInteger afterCommitCount = new AtomicInteger();
        AtomicBoolean failNext = new AtomicBoolean(false);

        coordinator.register("sky-core", () -> {
            if (failNext.get()) {
                throw new IllegalStateException("broken config.yml");
            }
            return new ReloadPrepared() {
                @Override public void commit() { state.set("v2"); }
                @Override public void afterCommit() { afterCommitCount.incrementAndGet(); }
            };
        });

        ReloadReport ok = coordinator.reloadSync();
        assertTrue(ok.isSuccess());
        assertEquals("v2", state.get());
        assertEquals(1, afterCommitCount.get());

        failNext.set(true);
        ReloadReport failed = coordinator.reloadSync();
        assertInstanceOf(ReloadReport.Failure.class, failed);
        assertEquals("v2", state.get(), "Failed prepare stage must preserve previous committed state");
        assertEquals(1, afterCommitCount.get());
    }
}
