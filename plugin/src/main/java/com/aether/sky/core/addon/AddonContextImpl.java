package com.aether.sky.core.addon;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.extension.ResourceScope;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.event.Listener;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Resource-tracked per-addon context backed by {@link ResourceScope} from {@code aether-extension},
 * enabling full rollback/cleanup of listeners, tasks, services, action hints, placeholders,
 * commands, cluster sync subscriptions, and custom hooks on unload or failure.
 */
public final class AddonContextImpl implements AddonContext {

    private final Plugin hostPlugin;
    private final AddonDescription description;
    private final Path dataFolder;
    private final ConfigManager configManager;
    private final ResourceProvider resources;
    private final AetherSkyProvider api;
    private final ComponentLogger logger;
    private final BooleanSupplier logConfigDiagnostics;
    private final ResourceScope scope;

    public AddonContextImpl(
            Plugin hostPlugin,
            AddonDescription description,
            Path dataFolder,
            ConfigManager configManager,
            ResourceProvider resources,
            AetherSkyProvider api,
            ComponentLogger logger
    ) {
        this(hostPlugin, description, dataFolder, configManager, resources, api, logger, () -> true);
    }

    public AddonContextImpl(
            Plugin hostPlugin,
            AddonDescription description,
            Path dataFolder,
            ConfigManager configManager,
            ResourceProvider resources,
            AetherSkyProvider api,
            ComponentLogger logger,
            BooleanSupplier logConfigDiagnostics
    ) {
        this.hostPlugin = hostPlugin;
        this.description = description;
        this.dataFolder = dataFolder;
        this.configManager = configManager;
        this.resources = resources;
        this.api = api;
        this.logger = logger;
        this.logConfigDiagnostics = logConfigDiagnostics;
        this.scope = new ResourceScope(err -> logger.warn("Cleanup error for addon '{}': {}", description.id(), err.getMessage()));
    }

    @Override
    public AddonDescription description() {
        return description;
    }

    @Override
    public Path dataFolder() {
        return dataFolder;
    }

    @Override
    public ConfigManager configManager() {
        return configManager;
    }

    @Override
    public ResourceProvider resources() {
        return resources;
    }

    @Override
    public AetherSkyProvider api() {
        return api;
    }

    @Override
    public ComponentLogger logger() {
        return logger;
    }

    @Override
    public ResourceScope scope() {
        return scope;
    }

    @Override
    public void registerListener(Listener listener) {
        scope.registerListener(hostPlugin, listener);
    }

    @Override
    public void registerFlagGroup(FlagGroup group) {
        api.permissions().registerGroup(group);
    }

    @Override
    public int registerPermission(IslandPermission permission) {
        int id = api.permissions().registerPermission(permission);
        scope.track(() -> api.permissions().unregisterPermission(permission.key()));
        return id;
    }

    @Override
    public void registerBukkitPermission(
            String node,
            PermissionDefault def,
            String description,
            Map<String, Boolean> children,
            Collection<String> bundles
    ) {
        if (hostPlugin == null || hostPlugin.getServer() == null) {
            return;
        }
        var manager = hostPlugin.getServer().getPluginManager();
        if (manager == null) {
            return;
        }
        scope.track(com.aether.command.AetherCommands.registerPermissionHandle(
                manager, node, def, description, children, bundles));
    }

    @Override
    public int registerSetting(IslandSetting setting) {
        int id = api.permissions().registerSetting(setting);
        scope.track(() -> api.permissions().unregisterSetting(setting.key()));
        return id;
    }

    @Override
    public ScheduledTask trackTask(ScheduledTask task) {
        return scope.trackTask(task);
    }

    @Override
    public void reportConfigDiagnostics(ConfigDiagnostics diagnostics) {
        if (diagnostics != null && !diagnostics.isEmpty() && logConfigDiagnostics.getAsBoolean()) {
            logger.warn("Addon '{}' config diagnostics:\n{}", description.id(), diagnostics.formatAll());
        }
    }

    public void cleanup() {
        scope.close();
        String id = description.id();
        try {
            api.services().unregisterAll(id);
        } catch (Throwable ignored) {
        }
        try {
            api.actionHints().unregisterAll(id);
        } catch (Throwable ignored) {
        }
        try {
            api.placeholders().unregisterAll(id);
        } catch (Throwable ignored) {
        }
        try {
            api.commandRegistry().unregisterOwner(id);
        } catch (Throwable ignored) {
        }
    }
}
