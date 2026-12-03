package com.aether.sky.api.addon;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.command.CommandRegistrar;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.event.Listener;

import java.nio.file.Path;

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

    CommandRegistrar commands();

    ComponentLogger logger();

    void registerListener(Listener listener);

    void registerFlagGroup(FlagGroup group);

    int registerPermission(IslandPermission permission);

    int registerSetting(IslandSetting setting);

    ScheduledTask trackTask(ScheduledTask task);

    default void reportConfigDiagnostics(ConfigDiagnostics diagnostics) {
        if (diagnostics != null && !diagnostics.isEmpty()) {
            logger().warn("Addon '{}' config diagnostics:\n{}", description().id(), diagnostics.formatAll());
        }
    }
}
