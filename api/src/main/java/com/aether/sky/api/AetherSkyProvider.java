package com.aether.sky.api;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.OperationResult;
import com.aether.kernel.ComponentContainer;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandCoopService;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.IslandInviteService;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandMembershipService;
import com.aether.sky.api.island.IslandPermissionService;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.permission.PermissionTemplateService;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandModifierService;
import com.aether.sky.api.spi.IslandScannerService;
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

    IslandLifecycleService lifecycle();

    IslandMembershipService membership();

    IslandCoopService coops();

    IslandInviteService invites();

    IslandGeometryService geometry();

    IslandPermissionService islandPermissions();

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

    PlayerDataService players();

    ComponentContainer services();

    IslandContextResolver contextResolver();

    default ActionHintRegistry actionHints() {
        return ActionHintRegistry.NOOP;
    }

    default PlaceholderRegistry placeholders() {
        return PlaceholderRegistry.NOOP;
    }

    default IslandCommandRegistry commandRegistry() {
        return IslandCommandRegistry.NOOP;
    }

    default AuditLogService auditLog() {
        return AuditLogService.NOOP;
    }

    default CooldownService cooldowns() {
        return CooldownService.NOOP;
    }

    default QuotaResolver quotas() {
        return QuotaResolver.NOOP;
    }

    default IslandModifierService modifiers() {
        return IslandModifierService.NOOP;
    }

    default IslandSnapshotService snapshots() {
        return IslandSnapshotService.NOOP;
    }

    default UiService ui() {
        return services().find(UiService.class).orElse(UiService.NOOP);
    }

    default BlueprintService blueprints() {
        return services().find(BlueprintService.class).orElse(BlueprintService.NOOP);
    }

    default EconomyService economy() {
        return services().find(EconomyService.class).orElse(EconomyService.NOOP);
    }

    default IslandScannerService scanner() {
        return services().find(IslandScannerService.class).orElse(IslandScannerService.NOOP);
    }

    default IslandBankService bank() {
        return services().find(IslandBankService.class).orElse(IslandBankService.NOOP);
    }

    default boolean isBypassing(Player player) {
        return player.hasPermission(SkyPermissions.BYPASS_PROTECTION);
    }

    default boolean toggleBypass(Player player) {
        return isBypassing(player);
    }

    default boolean toggleDebug(Player player) {
        return false;
    }

    default boolean isDebugging(Player player) {
        return false;
    }

    default void traceOperationDenied(Player player, String operation, OperationResult<?> result) {
    }
}
