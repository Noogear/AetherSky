package com.aether.sky.addon.bank.proxy;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Sign;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public final class ShopLocationContextHook implements Listener, AutoCloseable {
    private static final String CHEST_SHOP_EVENTS = "com.Acrobot.ChestShop.Events.";
    private static final java.util.List<String> QUICK_SHOP_PACKAGES = java.util.List.of(
            "com.ghostchu.quickshop.api.event.economy.", "com.ghostchu.quickshop.api.event.",
            "org.maxgamer.quickshop.api.event.");
    private static final long QUICK_SHOP_TTL_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(2);

    private record TradeFrame(String className, String methodName) {
        boolean matches(StackWalker.StackFrame frame) {
            return className.equals(frame.getClassName()) && methodName.equals(frame.getMethodName());
        }
    }

    private record Anchor(String plugin, UUID island, java.lang.ref.WeakReference<Event> event,
                          TradeFrame tradeFrame, long deadline) {}
    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE_ANCHORS = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicLong QUICK_SHOP_UNTIL = new java.util.concurrent.atomic.AtomicLong();
    private static final ThreadLocal<ArrayDeque<Anchor>> CONTEXT = new ThreadLocal<>();
    private static final StackWalker STACK = StackWalker.getInstance();

    private final AetherSkyProvider api;
    private final BooleanSupplier enabled;
    private final java.util.Map<Plugin, Listener> installed = new java.util.HashMap<>();

    public ShopLocationContextHook(AetherSkyProvider api, BooleanSupplier enabled) {
        this.api = api;
        this.enabled = enabled;
    }

    public void attach() {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin.isEnabled()) attach(plugin);
        }
    }

    @EventHandler public void onEnable(PluginEnableEvent event) { attach(event.getPlugin()); }

    @EventHandler public void onDisable(org.bukkit.event.server.PluginDisableEvent event) {
        Listener listener = installed.remove(event.getPlugin());
        if (listener != null) HandlerList.unregisterAll(listener);
    }

    void attach(Plugin plugin) {
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        if (!Set.of("chestshop", "quickshop", "quickshop-hikari", "quickshop-reremake").contains(name)
                || installed.containsKey(plugin)) return;
        ClassLoader loader = plugin.getClass().getClassLoader();
        Listener hooks = new Listener() {};
        try {
            if (name.equals("chestshop")) {
                chestShop(hooks, name, loader, "PreTransactionEvent");
                chestShop(hooks, name, loader, "TransactionEvent");
            } else {
                quickShop(hooks, name, loader);
            }
            installed.put(plugin, hooks);
            api.plugin().getLogger().info("Attached shop location anchor hook for " + plugin.getName());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            HandlerList.unregisterAll(hooks);
            api.plugin().getLogger().warning("Shop location API unavailable for " + plugin.getName() + ": " + ex);
        }
    }

    private void chestShop(Listener hooks, String name, ClassLoader loader, String eventName) throws ReflectiveOperationException {
        var type = Class.forName(CHEST_SHOP_EVENTS + eventName, false, loader).asSubclass(Event.class);
        Method sign = type.getMethod("getSign");
        register(type, hooks, EventPriority.LOWEST, event -> {
            if (enabled.getAsBoolean()) {
                Object result = sign.invoke(event);
                push(name, result instanceof Sign block ? block.getLocation() : null, event, null);
            }
        });
        register(type, hooks, EventPriority.MONITOR, event -> pop(event, null));
    }

    private void quickShop(Listener hooks, String name, ClassLoader loader) throws ReflectiveOperationException {
        var start = quickShopEvent(loader, "ShopPurchaseEvent");
        var end = quickShopEvent(loader, "ShopSuccessPurchaseEvent");
        Method shop = start.getMethod("getShop");
        Method cancelled = start.getMethod("isCancelled");
        Method getLocation = shopLocation(shop.getReturnType());
        register(start, hooks, EventPriority.LOWEST, event -> {
            pop(null, name);
            if (!enabled.getAsBoolean()) return;
            TradeFrame frame = findTradeFrame();
            if (frame != null && getLocation.invoke(shop.invoke(event)) instanceof Location position) {
                push(name, position, event, frame);
            }
        });
        register(start, hooks, EventPriority.MONITOR, event -> {
            if (Boolean.TRUE.equals(cancelled.invoke(event))) pop(event, null);
        });
        register(end, hooks, EventPriority.MONITOR, event -> pop(null, name));
    }

    private static Class<? extends Event> quickShopEvent(ClassLoader loader, String name) throws ClassNotFoundException {
        for (String prefix : QUICK_SHOP_PACKAGES) {
            try {
                return Class.forName(prefix + name, false, loader).asSubclass(Event.class);
            } catch (ClassNotFoundException ignored) {
                // Probe the next published API package.
            }
        }
        throw new ClassNotFoundException(name);
    }

    private static Method shopLocation(Class<?> shopType) throws NoSuchMethodException {
        try {
            return shopType.getMethod("bukkitLocation");
        } catch (NoSuchMethodException ignored) {
            return shopType.getMethod("getLocation");
        }
    }

    @FunctionalInterface
    private interface Handler { void handle(Event event) throws ReflectiveOperationException; }

    private void register(Class<? extends Event> type, Listener hooks, EventPriority priority, Handler handler) {
        Bukkit.getPluginManager().registerEvent(type, hooks, priority, (listener, event) -> {
            if (!type.isInstance(event)) return;
            try {
                handler.handle(event);
            } catch (ReflectiveOperationException ex) {
                throw new org.bukkit.event.EventException(ex);
            }
        }, api.plugin(), false);
    }

    private void push(String name, Location position, Event event, TradeFrame tradeFrame) {
        UUID island = position == null ? null : api.spatial().getIslandAt(position).map(Island::id).orElse(null);
        var frames = CONTEXT.get();
        if (frames == null) {
            frames = new ArrayDeque<>();
            CONTEXT.set(frames);
        }
        long deadline = tradeFrame == null ? 0 : System.nanoTime() + QUICK_SHOP_TTL_NANOS;
        frames.push(new Anchor(name, island, new java.lang.ref.WeakReference<>(event), tradeFrame, deadline));
        if (tradeFrame == null) ACTIVE_ANCHORS.incrementAndGet();
        else QUICK_SHOP_UNTIL.accumulateAndGet(deadline, Math::max);
    }

    private static void pop(Event event, String plugin) {
        var frames = CONTEXT.get();
        if (frames == null) return;
        frames.removeIf(anchor -> {
            boolean remove = event != null && anchor.event().get() == event || plugin != null && anchor.plugin().equals(plugin);
            if (remove && anchor.tradeFrame() == null) ACTIVE_ANCHORS.decrementAndGet();
            return remove;
        });
        if (frames.isEmpty()) CONTEXT.remove();
    }

    static boolean hasActiveContext() {
        if (ACTIVE_ANCHORS.get() != 0) return true;
        long deadline = QUICK_SHOP_UNTIL.get();
        return deadline != 0 && System.nanoTime() - deadline < 0;
    }

    static UUID current(String caller) {
        if (!hasActiveContext()) return null;
        var frames = CONTEXT.get();
        if (frames == null) return null;
        while (!frames.isEmpty()) {
            var anchor = frames.peek();
            if (anchor.tradeFrame() != null && (System.nanoTime() - anchor.deadline() >= 0
                    || !STACK.walk(stack -> stack.anyMatch(anchor.tradeFrame()::matches)))) {
                frames.pop();
                continue;
            }
            return anchor.plugin().equalsIgnoreCase(caller) ? anchor.island() : null;
        }
        CONTEXT.remove();
        return null;
    }

    private static TradeFrame findTradeFrame() {
        return STACK.walk(frames -> frames.filter(frame -> {
            String name = frame.getClassName();
            return (name.startsWith("com.ghostchu.quickshop.") || name.startsWith("org.maxgamer.quickshop."))
                    && !name.contains(".api.event.");
        }).reduce((inner, outer) -> outer).map(frame -> new TradeFrame(frame.getClassName(), frame.getMethodName())).orElse(null));
    }

    @Override public void close() {
        installed.values().forEach(HandlerList::unregisterAll);
        installed.clear();
        var frames = CONTEXT.get();
        if (frames != null) {
            for (var anchor : frames) {
                if (anchor.tradeFrame() == null) ACTIVE_ANCHORS.decrementAndGet();
            }
        }
        CONTEXT.remove();
    }
}
