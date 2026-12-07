package com.aether.sky.core.listener;

import com.aether.runtime.hub.AetherServiceHub;
import com.aether.runtime.spatial.AsyncSpatialEngine;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AsyncSpatialEngineTest {
    @Test
    void switchesPumpsAndDeliversFallbackOnThePlayerShard() throws InterruptedException {
        Plugin host = mock(Plugin.class);
        Plugin subscriber = mock(Plugin.class);
        Server server = mock(Server.class);
        World world = mock(World.class);
        Player player = mock(Player.class);
        var scheduler = mock(EntityScheduler.class);
        var task = mock(ScheduledTask.class);
        var sample = new AtomicReference<Consumer<ScheduledTask>>();
        var x = new AtomicInteger();
        var id = UUID.randomUUID();
        when(host.getServer()).thenReturn(server);
        when(host.isEnabled()).thenReturn(true);
        when(subscriber.isEnabled()).thenReturn(true);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        doReturn(List.of(player)).when(server).getOnlinePlayers();
        when(player.getUniqueId()).thenReturn(id);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getName()).thenReturn("World");
        when(player.getScheduler()).thenReturn(scheduler);
        when(player.getLocation(any(Location.class))).thenAnswer(call -> {
            Location scratch = call.getArgument(0);
            scratch.setWorld(world);
            scratch.setX(x.get());
            return scratch;
        });
        when(scheduler.runAtFixedRate(eq(host), any(), any(), eq(1L + Math.floorMod(id.hashCode(), 4L)), eq(4L))).thenAnswer(call -> {
            sample.set(call.getArgument(1));
            return task;
        });

        var engine = AsyncSpatialEngine.sharedOrLocal(host);
        var positions = new LinkedBlockingQueue<com.aether.runtime.spatial.PlayerPose>();
        var thread = new AtomicReference<Thread>();
        try (var first = engine.subscribeAsync(host, 1, 0, null, pose -> {
                 thread.set(Thread.currentThread());
                 positions.add(pose);
             });
             var second = engine.subscribeAsync(subscriber, 1, 0, null, pose -> {})) {
            assertEquals(1, engine.playerTaskCount());
            sample.get().accept(task);
            var anchor = positions.poll(5, TimeUnit.SECONDS);
            assertNotNull(anchor);
            assertTrue(anchor.authoritative());
            assertNotSame(Thread.currentThread(), thread.get());
            sample.get().accept(task);
            assertTrue(engine.setNettyAvailable(true));
            verify(task).cancel();
            assertEquals(0, engine.playerTaskCount());
            var slot = engine.ingressSlot(id);
            long interval = engine.ingressInterval();
            long version = slot.anchor().seq();
            assertTrue(slot.spatialDue(interval, interval, version));
            assertFalse(slot.spatialDue(interval + 1, interval, version));
            assertTrue(slot.spatialDue(interval * 2, interval, version));
            assertTrue(slot.spatialDue(interval * 2 + 1, interval, version + 1));
            engine.ingestNettyPose(slot, slot.anchor(), 4, 64, 0, 0, 0, true, false, 0, true);
            var move = positions.poll(5, TimeUnit.SECONDS);
            assertNotNull(move);
            assertEquals(4.0, move.x());
            assertFalse(move.authoritative());
            assertFalse(engine.setNettyAvailable(false));
            assertEquals(1, engine.playerTaskCount());
            x.set(8);
            sample.get().accept(task);
            assertEquals(8.0, positions.poll(5, TimeUnit.SECONDS).x());
        } finally {
            AetherServiceHub.closePluginScope(host);
        }
        assertEquals(0, engine.playerTaskCount());
    }
}
