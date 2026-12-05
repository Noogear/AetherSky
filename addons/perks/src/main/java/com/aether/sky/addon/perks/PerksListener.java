package com.aether.sky.addon.perks;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandPermissionChangeEvent;
import com.aether.sky.api.event.IslandSettingChangeEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandSetting;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.WeatherType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Synchronizes island flight permission/toggle and client-side time/weather locks for {@code AS-Perks}.
 */
public final class PerksListener implements Listener {

    private final AetherSkyProvider api;
    private final MessageBundle messages;
    private final Supplier<PerksConfig> configSupplier;
    private final Set<UUID> managedFlyPlayers = ConcurrentHashMap.newKeySet();

    public PerksListener(
            AetherSkyProvider api,
            MessageBundle messages,
            Supplier<PerksConfig> configSupplier
    ) {
        this.api = api;
        this.messages = messages;
        this.configSupplier = configSupplier != null ? configSupplier : () -> PerksConfig.DEFAULTS;
    }

    public boolean canFlyOnIsland(Player player, @Nullable Island island) {
        if (island == null) {
            return false;
        }
        return player.hasPermission(configSupplier.get().effectiveFlyBypassPermission())
                || player.hasPermission(SkyPermissions.PERK_FLY)
                && island.permissions().hasPermission(player.getUniqueId(), PerksFlags.ISLAND_FLY);
    }

    public void onIslandTransition(Player player, @Nullable Island nextIsland) {
        syncPlayerFly(player, nextIsland);
        syncPlayerEnvironment(player, nextIsland);
    }

    public void syncPlayerFlyNow(Player player) {
        Island here = api.spatial().getIslandAt(player.getLocation()).orElse(null);
        syncPlayerFly(player, here);
    }

    public void refreshOnlinePlayersOnIsland(Island island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            api.spatial().getIslandAt(p.getLocation())
                    .filter(here -> here.id().equals(island.id()))
                    .ifPresent(here -> runForPlayer(p, () -> {
                        if (p.isOnline()) {
                            onIslandTransition(p, here);
                        }
                    }));
        }
    }

    public void refreshAllOnlinePlayers() {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            runForPlayer(p, () -> {
                if (p.isOnline()) {
                    onIslandTransition(p, api.spatial().getIslandAt(p.getLocation()).orElse(null));
                }
            });
        }
    }

    public void shutdown() {
        if (Bukkit.getServer() != null) {
            for (UUID pid : Set.copyOf(managedFlyPlayers)) {
                Player online = Bukkit.getPlayer(pid);
                if (online != null && online.isOnline()) {
                    runForPlayer(online, () -> {
                        if (online.getGameMode() != GameMode.CREATIVE && online.getGameMode() != GameMode.SPECTATOR) {
                            if (online.isFlying()) {
                                online.setFlying(false);
                            }
                            if (online.getAllowFlight()) {
                                online.setAllowFlight(false);
                            }
                        }
                        online.resetPlayerTime();
                        online.resetPlayerWeather();
                    });
                }
            }
        }
        managedFlyPlayers.clear();
    }

    void syncPlayerFly(Player player, @Nullable Island island) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        UUID pid = player.getUniqueId();
        boolean inIslandWorld = api.worlds().isIslandWorld(player.getWorld().getName());
        boolean wantFly = api.players().meta(pid).getOrDefault(PerksFlags.FLY_ENABLED, false);
        boolean allowed = inIslandWorld && island != null && wantFly && canFlyOnIsland(player, island);
        if (allowed) {
            managedFlyPlayers.add(pid);
            if (!player.getAllowFlight()) {
                player.setAllowFlight(true);
            }
            return;
        }
        if (managedFlyPlayers.remove(pid)) {
            if (player.isFlying()) {
                player.setFlying(false);
            }
            if (player.getAllowFlight()) {
                player.setAllowFlight(false);
            }
            player.setFallDistance(0f);
            if ((wantFly && !inIslandWorld) || (wantFly && island == null)) {
                if (messages != null) {
                    messages.send(player, "perks.fly-disabled-left");
                }
            }
        }
    }

    void syncPlayerEnvironment(Player player, @Nullable Island island) {
        if (island == null || !api.worlds().isIslandWorld(player.getWorld().getName())) {
            player.resetPlayerTime();
            player.resetPlayerWeather();
            return;
        }
        PerksConfig cfg = configSupplier.get();
        if (island.permissions().getSetting(PerksFlags.TIME_LOCK_DAY)) {
            player.setPlayerTime(cfg.timeLockDayTicks(), false);
        } else if (island.permissions().getSetting(PerksFlags.TIME_LOCK_NIGHT)) {
            player.setPlayerTime(cfg.timeLockNightTicks(), false);
        } else {
            player.resetPlayerTime();
        }

        if (island.permissions().getSetting(PerksFlags.WEATHER_LOCK_CLEAR)) {
            player.setPlayerWeather(WeatherType.CLEAR);
        } else if (island.permissions().getSetting(PerksFlags.WEATHER_LOCK_RAIN)) {
            player.setPlayerWeather(WeatherType.DOWNFALL);
        } else {
            player.resetPlayerWeather();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onIslandEnter(IslandEnterEvent event) {
        onIslandTransition(event.player(), event.island());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandLeave(IslandLeaveEvent event) {
        Player p = event.player();
        runForPlayer(p, () -> {
            if (p.isOnline()) {
                onIslandTransition(p, api.spatial().getIslandAt(p.getLocation()).orElse(null));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        runForPlayer(p, () -> {
            if (p.isOnline()) {
                onIslandTransition(p, api.spatial().getIslandAt(p.getLocation()).orElse(null));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        onIslandTransition(p, api.spatial().getIslandAt(p.getLocation()).orElse(null));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        if (event.getNewGameMode() == GameMode.SURVIVAL || event.getNewGameMode() == GameMode.ADVENTURE) {
            Player p = event.getPlayer();
            runForPlayer(p, () -> {
                if (p.isOnline()) {
                    syncPlayerFlyNow(p);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        managedFlyPlayers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSettingChange(IslandSettingChangeEvent event) {
        IslandSetting s = event.setting();
        if (PerksFlags.TIME_LOCK_DAY.equals(s)
                || PerksFlags.TIME_LOCK_NIGHT.equals(s)
                || PerksFlags.WEATHER_LOCK_CLEAR.equals(s)
                || PerksFlags.WEATHER_LOCK_RAIN.equals(s)) {
            refreshOnlinePlayersOnIsland(event.island());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPermissionChange(IslandPermissionChangeEvent event) {
        if (PerksFlags.ISLAND_FLY.equals(event.permission())) {
            refreshOnlinePlayersOnIsland(event.island());
        }
    }

    void runForPlayer(Player player, Runnable task) {
        if (api.plugin() != null && player.getScheduler() != null) {
            player.getScheduler().run(api.plugin(), t -> task.run(), null);
        } else {
            task.run();
        }
    }
}
