package com.aether.sky.api.addon;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.extension.ResourceScope;
import com.aether.extension.ServicePriority;
import com.aether.extension.ServiceRegistry;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.sync.ClusterSyncBus;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.NamespacedKey;
import org.bukkit.event.Listener;

import org.bukkit.permissions.PermissionDefault;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Isolated per-addon context managing resources, listeners, permissions, commands, and Paper {@link ScheduledTask}s
 * so unloading or rollback leaves zero dangling references.
 */
public interface AddonContext {

    AddonDescription description();

    Path dataFolder();

    ConfigManager configManager();

    ResourceProvider resources();

    AetherSkyProvider api();

    ComponentLogger logger();

    void registerListener(Listener listener);

    void registerFlagGroup(FlagGroup group);

    int registerPermission(IslandPermission permission);

    default void registerBukkitPermission(String node, PermissionDefault def, String description, String... bundles) {
        registerBukkitPermission(node, def, description, Map.of(), List.of(bundles));
    }

    default void registerBukkitPermission(
            String node,
            PermissionDefault def,
            String description,
            Map<String, Boolean> children,
            Collection<String> bundles
    ) {
        if (api() == null || api().plugin() == null || api().plugin().getServer() == null) {
            return;
        }
        var manager = api().plugin().getServer().getPluginManager();
        if (manager == null) {
            return;
        }
        com.aether.command.AetherCommands.registerPermissionHandle(manager, node, def, description, children, bundles);
    }

    int registerSetting(IslandSetting setting);

    ScheduledTask trackTask(ScheduledTask task);

    default IslandCommandRegistry commandRegistry() {
        return api().commandRegistry();
    }

    default ResourceScope scope() {
        throw new UnsupportedOperationException("ResourceScope not available on this AddonContext.");
    }

    default <T> ServiceRegistry.Registration<T> registerService(Class<T> serviceType, T implementation) {
        return registerService(serviceType, implementation, ServicePriority.NORMAL);
    }

    default <T> ServiceRegistry.Registration<T> registerService(
            Class<T> serviceType,
            T implementation,
            ServicePriority priority
    ) {
        ServiceRegistry.Registration<T> reg = api().services().register(serviceType, implementation, description().id(), priority);
        onCleanup(() -> api().services().unregister(reg));
        return reg;
    }

    default AutoCloseable registerActionHint(NamespacedKey actionKey, ActionHintRegistry.HintProvider provider) {
        AutoCloseable handle = api().actionHints().register(actionKey, description().id(), provider);
        return onCleanup(handle);
    }

    default AutoCloseable registerPlaceholder(String namespace, PlaceholderRegistry.PlaceholderResolver resolver) {
        AutoCloseable handle = api().placeholders().register(namespace, description().id(), resolver);
        return onCleanup(handle);
    }

    default AutoCloseable subscribeSync(NamespacedKey channel, Consumer<ClusterSyncBus.CustomSyncMessage> handler) {
        AutoCloseable handle = api().syncBus().subscribeCustom(channel, handler);
        return onCleanup(handle);
    }

    default AutoCloseable onCleanup(AutoCloseable cleanup) {
        return scope().track(cleanup);
    }

    default void reportConfigDiagnostics(ConfigDiagnostics diagnostics) {
        if (diagnostics != null && !diagnostics.isEmpty()) {
            logger().warn("Addon '{}' config diagnostics:\n{}", description().id(), diagnostics.formatAll());
        }
    }
}
