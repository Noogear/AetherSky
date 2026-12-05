package com.aether.sky.addon.bank.proxy;

import com.Acrobot.ChestShop.Events.PreTransactionEvent;
import com.Acrobot.ChestShop.Events.TransactionEvent;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SpatialIndex;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Sign;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopLocationContextHookTest {
    private record Key(Class<?> event, EventPriority priority) {}
    private record Hook(Listener listener, EventExecutor executor) {
        void fire(Event event) {
            assertDoesNotThrow(() -> executor.execute(listener, event));
        }
    }

    @Test void chestShopAnchorsIndependentPrecheckAndCommitEvents() {
        try (var fixture = new Fixture()) {
            fixture.hook.attach(fixture.shopPlugin("ChestShop", false));
            Sign sign = mock(Sign.class);
            when(sign.getLocation()).thenReturn(fixture.position);
            for (Event event : new Event[]{new PreTransactionEvent(sign), new TransactionEvent(sign)}) {
                fixture.fire(event, EventPriority.LOWEST);
                assertEquals(fixture.id, ShopLocationContextHook.current("chestshop"));
                fixture.fire(event, EventPriority.MONITOR);
                assertNull(ShopLocationContextHook.current("chestshop"));
            }
        }
    }

    @Test void quickShopFindsBothApisAndClearsCancelledOrAbandonedTrades() {
        try (var fixture = new Fixture()) {
            fixture.hook.attach(fixture.shopPlugin("QuickShop-Hikari", false));
            var cancelled = new com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent(fixture.position, true);
            com.ghostchu.quickshop.test.Trade.execute(() -> {
                fixture.fire(cancelled, EventPriority.LOWEST);
                assertEquals(fixture.id, ShopLocationContextHook.current("quickshop-hikari"));
                fixture.fire(cancelled, EventPriority.MONITOR);
            }, () -> assertNull(ShopLocationContextHook.current("quickshop-hikari")));
            var purchase = new com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent(fixture.position, false);
            com.ghostchu.quickshop.test.Trade.execute(() -> fixture.fire(purchase, EventPriority.LOWEST),
                    () -> assertEquals(fixture.id, ShopLocationContextHook.current("quickshop-hikari")));
            assertNull(ShopLocationContextHook.current("quickshop-hikari"));

            fixture.hook.attach(fixture.shopPlugin("QuickShop-Reremake", true));
            var reremake = new org.maxgamer.quickshop.api.event.ShopPurchaseEvent(fixture.position, false);
            org.maxgamer.quickshop.test.Trade.execute(() -> fixture.fire(reremake, EventPriority.LOWEST), () -> {
                assertEquals(fixture.id, ShopLocationContextHook.current("quickshop-reremake"));
                var success = new org.maxgamer.quickshop.api.event.ShopSuccessPurchaseEvent(fixture.position, false);
                fixture.fire(success, EventPriority.MONITOR);
                assertNull(ShopLocationContextHook.current("quickshop-reremake"));
            });
            assertTimeout(Duration.ofSeconds(4), () -> org.maxgamer.quickshop.test.Trade.execute(
                    () -> fixture.fire(reremake, EventPriority.LOWEST), () -> {
                        long end = System.nanoTime() + Duration.ofMillis(2_100).toNanos();
                        while (System.nanoTime() < end) java.util.concurrent.locks.LockSupport.parkNanos(end - System.nanoTime());
                        assertNull(ShopLocationContextHook.current("quickshop-reremake"));
                    }));
        }
    }

    private final class Fixture implements AutoCloseable {
        final Map<Key, Hook> registered = new HashMap<>();
        final UUID id = UUID.randomUUID();
        final Location position = new Location(null, 1, 2, 3);
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ShopLocationContextHook hook;

        Fixture() {
            var host = mock(Plugin.class);
            when(host.getLogger()).thenReturn(java.util.logging.Logger.getLogger("bank-test"));
            var api = mock(AetherSkyProvider.class);
            var spatial = mock(SpatialIndex.class);
            var island = mock(Island.class);
            when(api.plugin()).thenReturn(host);
            when(api.spatial()).thenReturn(spatial);
            when(island.id()).thenReturn(id);
            when(spatial.getIslandAt(position)).thenReturn(Optional.of(island));
            var manager = mock(PluginManager.class);
            bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
            doAnswer(call -> {
                registered.put(new Key(call.getArgument(0), call.getArgument(2)),
                        new Hook(call.getArgument(1), call.getArgument(3)));
                return null;
            }).when(manager).registerEvent(any(), any(), any(), any(), eq(host), eq(false));
            hook = new ShopLocationContextHook(api, () -> true);
        }

        Plugin shopPlugin(String name, boolean onlyReremake) {
            ClassLoader loader = new ClassLoader(getClass().getClassLoader()) {
                @Override protected Class<?> loadClass(String type, boolean resolve) throws ClassNotFoundException {
                    if (onlyReremake && type.startsWith("com.ghostchu.quickshop.api.event.")) throw new ClassNotFoundException(type);
                    return super.loadClass(type, resolve);
                }
            };
            return (Plugin) Proxy.newProxyInstance(loader, new Class<?>[]{Plugin.class}, (self, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == args[0];
                default -> null;
            });
        }

        void fire(Event event, EventPriority priority) {
            var listener = registered.get(new Key(event.getClass(), priority));
            assertNotNull(listener);
            listener.fire(event);
        }

        @Override public void close() {
            hook.close();
            bukkit.close();
        }
    }
}
