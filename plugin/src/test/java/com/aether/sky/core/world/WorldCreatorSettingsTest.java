package com.aether.sky.core.world;

import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorldCreatorSettingsTest {
    @Test
    @SuppressWarnings("deprecation") // Bukkit WorldCreator(String) queries Bukkit.getUnsafe() in headless tests
    void voidWorldDisablesStructuresAndRetainsNormalWorldType() {
        var manager = new WorldManagerImpl(mock(Plugin.class));
        var unsafe = mock(UnsafeValues.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
            var creator = manager.buildWorldCreator(WorldSpec.voidWorld("sky", World.Environment.NORMAL));
            assertFalse(creator.generateStructures());
            assertEquals(WorldType.NORMAL, creator.type());
            assertNotNull(creator.generator());
            assertTrue(manager.buildWorldCreator(
                    new WorldSpec("another", World.Environment.NORMAL, false, 123, null, true)).generateStructures());
        }
    }

    @Test
    void applyWorldDefaultsLogsWarningsForUnknownRuleAndInvalidInteger() {
        var plugin = mock(Plugin.class);
        var logger = mock(ComponentLogger.class);
        when(plugin.getComponentLogger()).thenReturn(logger);
        var manager = new WorldManagerImpl(plugin);
        var defaults = new CoreConfig.IslandDefaultsSection(
                100, 0, false,
                "member", "roles/member",
                "co-owner", "roles/co-owner",
                "roles/guest", "settings/default", Map.of(),
                false, true, "NOT_A_DIFFICULTY",
                Map.of("doFireTick", "false")
        );
        manager.setIslandDefaults(() -> defaults);

        var world = mock(World.class);
        manager.applyWorldDefaults(world, _ -> null);

        verify(logger).warn(contains("Unknown world difficulty"), eq("NOT_A_DIFFICULTY"));
        verify(logger).warn(contains("Unknown game rule"), eq("doFireTick"));
        assertEquals(0, WorldManagerImpl.parseIntegerGameRuleValue("0", "fire_spread_radius_around_player", logger));
        assertNull(WorldManagerImpl.parseIntegerGameRuleValue("not_a_number", "fire_spread_radius_around_player", logger));
        verify(logger).warn(contains("Invalid integer value"), eq("not_a_number"), eq("fire_spread_radius_around_player"));
    }
}
