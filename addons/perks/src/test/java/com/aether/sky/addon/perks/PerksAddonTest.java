package com.aether.sky.addon.perks;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.world.WorldManager;
import org.bukkit.GameMode;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PerksAddonTest {

    @Test
    void perksAppliesAndRevokesFlyAndTimeWeatherLocks(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configFile = tempDir.resolve("config.yml");
        PerksConfig cfg = manager.load(PerksConfig.class, configFile).get();
        assertTrue(Files.exists(configFile));
        assertEquals(6000L, cfg.timeLockDayTicks());
        assertEquals(18000L, cfg.timeLockNightTicks());

        UUID pid = UUID.randomUUID();
        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(pid);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getWorld()).thenReturn(world);
        when(player.getAllowFlight()).thenReturn(false);
        when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PERK_FLY)).thenReturn(true);

        PlayerMetaContainer meta = mock(PlayerMetaContainer.class);
        when(meta.getOrDefault(PerksFlags.FLY_ENABLED, false)).thenReturn(true);

        IslandPermissionView permView = mock(IslandPermissionView.class);
        when(permView.hasPermission(pid, PerksFlags.ISLAND_FLY)).thenReturn(true);
        when(permView.getSetting(PerksFlags.TIME_LOCK_DAY)).thenReturn(true);
        when(permView.getSetting(PerksFlags.WEATHER_LOCK_CLEAR)).thenReturn(true);

        Island island = mock(Island.class);
        when(island.permissions()).thenReturn(permView);

        AetherSkyProvider api = mock(AetherSkyProvider.class);
        WorldManager wm = mock(WorldManager.class);
        when(wm.isIslandWorld("skyblock_world")).thenReturn(true);
        PlayerDataService pds = mock(PlayerDataService.class);
        when(pds.meta(pid)).thenReturn(meta);
        when(api.worlds()).thenReturn(wm);
        when(api.players()).thenReturn(pds);
        when(api.isBypassing(player)).thenReturn(false);

        PerksListener listener = new PerksListener(api, null, () -> cfg);
        listener.onIslandTransition(player, island);

        verify(player).setAllowFlight(true);
        verify(player).setPlayerTime(6000L, false);
        verify(player).setPlayerWeather(WeatherType.CLEAR);

        // Leaving island resets flight and time/weather
        when(player.getAllowFlight()).thenReturn(true);
        when(player.isFlying()).thenReturn(true);
        listener.onIslandTransition(player, null);

        verify(player).setFlying(false);
        verify(player).setAllowFlight(false);
        verify(player).resetPlayerTime();
        verify(player).resetPlayerWeather();
    }
}
