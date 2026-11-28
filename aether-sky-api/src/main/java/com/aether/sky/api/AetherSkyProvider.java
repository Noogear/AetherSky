package com.aether.sky.api;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.island.IslandManager;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.permission.PermissionTemplateService;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Service provider interface exposed via Bukkit {@link org.bukkit.plugin.ServicesManager} and {@link AetherSkyAPI}.
 */
public interface AetherSkyProvider {

    Plugin plugin();

    boolean isFolia();

    AetherExecutors executors();

    SpatialIndex spatial();

    IslandManager islands();

    TeleportService teleports();

    PermissionRegistry permissions();

    PermissionTemplateService templates();

    ProtectionRuleRegistry protectionRules();

    ClusterSyncBus syncBus();

    WorldManager worlds();

    WorldEditEngine worldEdit();

    AddonManager addons();

    VisualService visuals();

    DatabaseService database();

    MessageBundle messages();

    default PlayerDataService players() {
        throw new UnsupportedOperationException("PlayerDataService not implemented.");
    }

    default UiService ui() {
        return UiService.NOOP;
    }

    default BlueprintService blueprints() {
        return BlueprintService.NOOP;
    }

    default EconomyService economy() {
        return EconomyService.NOOP;
    }

    default boolean isBypassing(Player player) {
        return player.hasPermission("aethersky.admin.bypass");
    }

    default boolean toggleBypass(Player player) {
        return isBypassing(player);
    }

    default boolean toggleDebug(Player player) {
        return false;
    }

    default void syncPlayerFly(Player player) {
    }

    default boolean toggleTeamChat(Player player) {
        return false;
    }

    default boolean sendTeamChat(Player player, com.aether.sky.api.island.Island island, String message) {
        return false;
    }
}
