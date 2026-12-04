package com.aether.sky.api;

import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServiceRegistry;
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
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Static entry facade for addons and third-party plugins integrating with AetherSky.
 */
public final class AetherSkyAPI {

    private static volatile @Nullable AetherSkyProvider provider;

    private AetherSkyAPI() {
    }

    public static void setProvider(@Nullable AetherSkyProvider newProvider) {
        provider = newProvider;
    }

    public static boolean isAvailable() {
        return provider != null;
    }

    public static AetherSkyProvider get() {
        AetherSkyProvider current = provider;
        if (current == null) {
            throw new IllegalStateException("AetherSky is not initialized yet.");
        }
        return current;
    }

    public static Plugin plugin() { return get().plugin(); }
    public static boolean isFolia() { return get().isFolia(); }
    public static AetherExecutors executors() { return get().executors(); }
    public static SpatialIndex spatial() { return get().spatial(); }
    public static IslandLifecycleService lifecycle() { return get().lifecycle(); }
    public static IslandMembershipService membership() { return get().membership(); }
    public static IslandCoopService coops() { return get().coops(); }
    public static IslandInviteService invites() { return get().invites(); }
    public static IslandGeometryService geometry() { return get().geometry(); }
    public static IslandPermissionService islandPermissions() { return get().islandPermissions(); }
    public static TeleportService teleports() { return get().teleports(); }
    public static PermissionRegistry permissions() { return get().permissions(); }
    public static PermissionTemplateService templates() { return get().templates(); }
    public static ProtectionRuleRegistry protectionRules() { return get().protectionRules(); }
    public static ClusterSyncBus syncBus() { return get().syncBus(); }
    public static WorldManager worlds() { return get().worlds(); }
    public static WorldEditEngine worldEdit() { return get().worldEdit(); }
    public static AddonManager addons() { return get().addons(); }
    public static VisualService visuals() { return get().visuals(); }
    public static DatabaseService database() { return get().database(); }
    public static MessageBundle messages() { return get().messages(); }
    public static PlayerDataService players() { return get().players(); }
    public static UiService ui() { return get().ui(); }
    public static BlueprintService blueprints() { return get().blueprints(); }
    public static EconomyService economy() { return get().economy(); }
    public static boolean isBypassing(Player player) { return get().isBypassing(player); }

    public static void requireInitialized() {
        Objects.requireNonNull(provider, "AetherSky provider not initialized");
    }

    public static AuditLogService auditLog() { return get().auditLog(); }
    public static CooldownService cooldowns() { return get().cooldowns(); }
    public static QuotaResolver quotas() { return get().quotas(); }
    public static IslandScannerService scanner() { return get().scanner(); }
    public static IslandBankService bank() { return get().bank(); }
    public static IslandModifierService modifiers() { return get().modifiers(); }
    public static IslandSnapshotService snapshots() { return get().snapshots(); }
    public static ServiceRegistry services() { return get().services(); }
    public static ActionHintRegistry actionHints() { return get().actionHints(); }
    public static PlaceholderRegistry placeholders() { return get().placeholders(); }
    public static IslandCommandRegistry commandRegistry() { return get().commandRegistry(); }
    public static IslandContextResolver contextResolver() { return get().contextResolver(); }
}
