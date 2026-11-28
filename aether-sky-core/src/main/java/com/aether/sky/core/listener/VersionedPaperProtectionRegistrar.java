package com.aether.sky.core.listener;

import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Declarative registry for runtime-detected Paper protection events introduced after 1.21.4
 * (e.g. 26.3's {@code EntityBreakByEntityEvent} for Cushions) while remaining 100% compatible with 1.21.4+.
 */
public final class VersionedPaperProtectionRegistrar {

    private record ConditionalEventSpec(
            String eventClassName,
            String entityGetter,
            String actorGetter,
            IslandPermission permission
    ) {
    }

    private static final List<ConditionalEventSpec> SPECS = List.of(
            new ConditionalEventSpec(
                    "io.papermc.paper.event.entity.EntityBreakByEntityEvent",
                    "getEntity",
                    "getRemover",
                    BuiltInPermissions.BLOCK_BREAK
            )
    );

    private VersionedPaperProtectionRegistrar() {
    }

    public static void register(Plugin plugin, ProtectionHelper helper) {
        Listener marker = new Listener() {};
        for (ConditionalEventSpec spec : SPECS) {
            registerSpec(plugin, helper, marker, spec);
        }
    }

    @SuppressWarnings("unchecked")
    private static void registerSpec(
            Plugin plugin,
            ProtectionHelper helper,
            Listener marker,
            ConditionalEventSpec spec
    ) {
        try {
            Class<?> cls = Class.forName(spec.eventClassName());
            if (!Event.class.isAssignableFrom(cls)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) cls;
            Method getEntity = cls.getMethod(spec.entityGetter());
            Method getActor = cls.getMethod(spec.actorGetter());

            Bukkit.getPluginManager().registerEvent(
                    eventClass,
                    marker,
                    EventPriority.HIGH,
                    (listener, event) -> {
                        if (!eventClass.isInstance(event) || !(event instanceof Cancellable cancellable) || cancellable.isCancelled()) {
                            return;
                        }
                        try {
                            Entity target = (Entity) getEntity.invoke(event);
                            Entity remover = (Entity) getActor.invoke(event);
                            Player actor = ProtectionHelper.resolvePlayerAttacker(remover);
                            if (actor != null && target != null) {
                                helper.checkPlayerAction(cancellable, actor, target.getLocation(), spec.permission());
                            }
                        } catch (Throwable ignored) {
                        }
                    },
                    plugin,
                    true
            );
        } catch (ClassNotFoundException ignored) {
            // Event absent on this Paper build (e.g. pre-26.3).
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to hook {}: {}", spec.eventClassName(), ex.getMessage());
        }
    }
}
