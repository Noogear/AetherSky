package com.aether.sky.ui;

import com.aether.common.format.NumberFormatUtil;
import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.menu.MenuSpec;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Declarative {@link UiService} facade powered by {@link DeclarativeMenuHost},
 * {@link SkyMenuDataSources}, and {@link SkyMenuActions}.
 */
public final class SparrowUiService implements UiService {

    private static final List<String> DEFAULT_MENU_RESOURCES = List.of(
            "menus/main.yml", "menus/create.yml", "menus/reset.yml", "menus/members.yml",
            "menus/settings.yml", "menus/permissions.yml", "menus/warps.yml", "menus/border.yml",
            "menus/radius.yml", "menus/homes.yml", "menus/biomes.yml",
            "menus/coops.yml", "menus/templates.yml", "menus/bans.yml", "menus/visitors.yml",
            "menus/confirm.yml"
    );

    final Plugin plugin;
    final AetherScheduler scheduler;
    final AetherSkyProvider provider;
    final DeclarativeMenuHost menuHost;
    private final Supplier<CoreConfig.BlueprintSection> blueprintConfig;
    private final DoubleSupplier biomeCostSupplier;
    private final Supplier<CoreConfig.UiSection> uiConfig;
    private final Supplier<CoreConfig.CoopSection> coopConfig;
    private final SparrowSecondaryMenus secondaryMenus;

    private SparrowUiService(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            Supplier<CoreConfig.BlueprintSection> blueprintConfig,
            DoubleSupplier biomeCostSupplier,
            Supplier<CoreConfig.UiSection> uiConfig,
            Supplier<CoreConfig.CoopSection> coopConfig
    ) {
        this.plugin = plugin;
        this.scheduler = new AetherScheduler(plugin);
        this.provider = provider;
        this.blueprintConfig = blueprintConfig != null ? blueprintConfig : () -> CoreConfig.BlueprintSection.DEFAULTS;
        this.biomeCostSupplier = biomeCostSupplier != null ? biomeCostSupplier : () -> 0.0;
        this.uiConfig = uiConfig != null ? uiConfig : () -> CoreConfig.UiSection.DEFAULTS;
        this.coopConfig = coopConfig != null ? coopConfig : () -> CoreConfig.CoopSection.DEFAULTS;
        this.secondaryMenus = new SparrowSecondaryMenus(this);

        DeclarativeMenuHost.Builder hostBuilder = DeclarativeMenuHost.builder(plugin)
                .setupSparrowUi()
                .enableDialogPrompts()
                .enableChatPrompts()
                .messages(provider.messages(), this::locale)
                .install(
                        new SkyMenuDataSources(this),
                        new SkyMenuActions(this, secondaryMenus)
                );
        if (configManager != null) {
            hostBuilder.menusDirectory(
                    AetherDataLayout.of(plugin.getDataPath()).menusDir(),
                    configManager,
                    DEFAULT_MENU_RESOURCES
            );
        }
        this.menuHost = hostBuilder.buildAndLoad();
    }

    public static SparrowUiService initialize(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            @Nullable Supplier<CoreConfig.BlueprintSection> blueprintConfig
    ) {
        return initialize(plugin, provider, configManager, blueprintConfig, () -> 0.0);
    }

    public static SparrowUiService initialize(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            @Nullable Supplier<CoreConfig.BlueprintSection> blueprintConfig,
            @Nullable DoubleSupplier biomeCostSupplier
    ) {
        return initialize(
                plugin,
                provider,
                configManager,
                blueprintConfig,
                biomeCostSupplier,
                () -> CoreConfig.UiSection.DEFAULTS,
                () -> CoreConfig.CoopSection.DEFAULTS
        );
    }

    public static SparrowUiService initialize(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            @Nullable Supplier<CoreConfig.BlueprintSection> blueprintConfig,
            @Nullable DoubleSupplier biomeCostSupplier,
            @Nullable Supplier<CoreConfig.UiSection> uiConfig,
            @Nullable Supplier<CoreConfig.CoopSection> coopConfig
    ) {
        return new SparrowUiService(
                plugin,
                provider,
                configManager,
                blueprintConfig != null ? blueprintConfig : () -> CoreConfig.BlueprintSection.DEFAULTS,
                biomeCostSupplier != null ? biomeCostSupplier : () -> 0.0,
                uiConfig != null ? uiConfig : () -> CoreConfig.UiSection.DEFAULTS,
                coopConfig != null ? coopConfig : () -> CoreConfig.CoopSection.DEFAULTS
        );
    }

    @Override
    public void reload() {
        try {
            menuHost.reload();
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to reload menus/*.yml", ex);
        }
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isDialogSupported() {
        return menuHost.isDialogSupported();
    }

    CoreConfig.BlueprintSection blueprintConfig() {
        CoreConfig.BlueprintSection bp = blueprintConfig.get();
        return bp != null ? bp : CoreConfig.BlueprintSection.DEFAULTS;
    }

    CoreConfig.UiSection uiConfig() {
        CoreConfig.UiSection ui = uiConfig.get();
        return ui != null ? ui : CoreConfig.UiSection.DEFAULTS;
    }

    CoreConfig.CoopSection coopConfig() {
        CoreConfig.CoopSection coop = coopConfig.get();
        return coop != null ? coop : CoreConfig.CoopSection.DEFAULTS;
    }

    boolean preferDialogFor(UiPreference pref) {
        if (pref == UiPreference.CHEST) {
            return false;
        }
        if (pref == UiPreference.DIALOG) {
            return true;
        }
        return uiConfig().preferDialog();
    }

    Locale locale(Player player) {
        String custom = provider.players().getOrDefault(player.getUniqueId()).preferredLocale();
        if (custom != null && !custom.isBlank()) {
            Locale parsed = Locale.forLanguageTag(custom.replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return player.locale();
    }

    Component msg(Player player, String key, TagResolver... placeholders) {
        return provider.messages().render(locale(player), key, placeholders);
    }

    boolean canManage(Player player, Island island, IslandPermission perm) {
        return island.owner().equals(player.getUniqueId())
                || provider.isBypassing(player)
                || island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.ADMIN_OVERRIDE)
                || island.permissions().hasPermission(player.getUniqueId(), perm);
    }

    GameModeAddon resolveGameMode(Island island) {
        return provider.addons().getGameMode(island.gameModeId())
                .orElseGet(() -> provider.addons().gameModes().iterator().next());
    }

    double changeBiomeCost() {
        return Math.max(0.0, biomeCostSupplier.getAsDouble());
    }

    String formatMoney(double amount) {
        return provider.economy().isAvailable()
                ? provider.economy().format(amount)
                : NumberFormatUtil.formatCurrency(amount, uiConfig().effectiveNumberFormat());
    }

    @Nullable MenuSpec menuSpec(String menuId) {
        return menuHost.menuSpec(menuId);
    }

    void sendAsyncError(Player player, Throwable err) {
        Throwable root = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
        String text = root.getMessage();
        if (text != null && text.startsWith("INSUFFICIENT_FUNDS:")) {
            provider.messages().send(player, "ui.insufficient-funds",
                    Placeholder.unparsed("cost", text.substring("INSUFFICIENT_FUNDS:".length())));
        } else if (text != null && text.startsWith("RADIUS_OUT_OF_RANGE:")) {
            String[] parts = text.substring("RADIUS_OUT_OF_RANGE:".length()).split(":");
            provider.messages().send(player, "ui.radius-out-of-range",
                    Placeholder.unparsed("min", parts.length > 0 ? parts[0] : "1"),
                    Placeholder.unparsed("max", parts.length > 1 ? parts[1] : "?"));
        } else if (text != null && text.startsWith("MAX_WARPS_REACHED:")) {
            provider.messages().send(player, "ui.max-warps",
                    Placeholder.unparsed("max", text.substring("MAX_WARPS_REACHED:".length())));
        } else {
            provider.messages().send(player, "ui.action-failed",
                    Placeholder.unparsed("error", String.valueOf(text)));
        }
    }

    void handlePreviewResult(Player p, BlueprintBundle bundle, GameModeAddon gameMode, PreviewResult res) {
        if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
            return;
        }
        scheduler.runForEntity(p, () -> {
            if (!p.isOnline()) {
                return;
            }
            switch (res) {
                case NO_PERMISSION -> provider.messages().send(p, "blueprint.preview-no-permission",
                        Placeholder.unparsed("permission", bundle.effectivePermission(gameMode.gameModeId())));
                case SCHEMATIC_MISSING -> provider.messages().send(p, "blueprint.preview-missing-schematic");
                case EMPTY_SCHEMATIC -> provider.messages().send(p, "blueprint.preview-empty");
                case ERROR -> provider.messages().send(p, "blueprint.preview-error");
                case DISABLED -> provider.messages().send(p, "blueprint.preview-unavailable");
                default -> {
                }
            }
        }, null);
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        PlayerProfile profile = provider.players().getOrDefault(player.getUniqueId());
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());
        String description = island.identity().description() != null && !island.identity().description().isBlank()
                ? island.identity().description()
                : "-";
        long activeCoops = island.membership().coops().stream()
                .filter(c -> !c.isExpired(Instant.now())).count();
        int curRadius = island.geometry().protectionRadius();
        int maxRadius = island.geometry().maxRadius();

        MenuSession.Builder sb = MenuSession.builder()
                .contextTag("island")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.DISPLAY_NAME, displayName)
                .attr(SkyMenuKeys.DESCRIPTION, description)
                .var("island", displayName)
                .var("display_name", displayName)
                .var("description", description)
                .var("members_count", island.membership().members().size() + 1)
                .var("warps_count", provider.islands().getWarps(island).size())
                .var("border_color", profile.effectiveBorderColor().name())
                .var("coops_count", activeCoops)
                .var("bans_count", island.membership().banned().size())
                .var("fly.enabled", profile.flyEnabled())
                .var("radius", curRadius)
                .var("max_radius", maxRadius)
                .var("diameter", curRadius * 2 + 1);
        if (gameMode != null) {
            sb.attr(SkyMenuKeys.GAME_MODE, gameMode);
        }
        menuHost.open("main", player, sb.build());
    }

    @Override
    public void openCreateMenu(Player player, GameModeAddon gameMode) {
        MenuSession session = MenuSession.builder()
                .contextTag("create")
                .attr(SkyMenuKeys.GAME_MODE, gameMode)
                .build();
        menuHost.open("create", player, session);
    }

    String primaryCmd(@Nullable GameModeAddon gm, @Nullable Island island) {
        GameModeAddon resolved = gm != null ? gm : (island != null ? resolveGameMode(island) : null);
        if (resolved == null) {
            var all = provider.addons().gameModes();
            if (!all.isEmpty()) {
                resolved = all.iterator().next();
            }
        }
        return resolved != null ? resolved.primaryCommand() : "is";
    }

    @Override
    public void openResetMenu(Player player, Island island, GameModeAddon gameMode) {
        Collection<BlueprintBundle> rawBundles = gameMode.supportsBlueprints()
                ? provider.blueprints().listBundles(gameMode.gameModeId())
                : List.of();
        if (rawBundles.size() <= 1) {
            String cmd = primaryCmd(gameMode, island);
            openConfirm(player, msg(player, "ui.confirm-reset-title"), msg(player, "ui.confirm-reset-body"), () -> {
                player.closeInventory();
                player.performCommand(cmd + " reset confirm");
            });
            return;
        }
        MenuSession session = MenuSession.builder()
                .contextTag("reset")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.GAME_MODE, gameMode)
                .build();
        menuHost.open("reset", player, session);
    }

    @Override
    public void openMembersMenu(Player player, Island island) {
        boolean canInvite = canManage(player, island, BuiltInPermissions.INVITE_MEMBER);
        boolean canKick = canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        boolean canRoles = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);
        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

        MenuSession session = MenuSession.builder()
                .contextTag("members")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.ROLES, roles)
                .attr(SkyMenuKeys.CAN_ROLES, canRoles)
                .attr(SkyMenuKeys.CAN_KICK, canKick)
                .var("can_invite", canInvite)
                .build();
        menuHost.open("members", player, session);
    }

    @Override
    public void openPermissionsMenu(Player player, Island island, @Nullable UUID roleId) {
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);
        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());
        IslandRole selectedRole = roleId != null ? island.membership().role(roleId).orElse(null) : null;
        String roleLabel = selectedRole == null
                ? provider.messages().raw(locale(player), "ui.role-guest")
                : selectedRole.name();

        MenuSession.Builder sb = MenuSession.builder()
                .contextTag("permissions")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.ROLES, roles)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .var("role", roleLabel);
        if (selectedRole != null) {
            sb.attr(SkyMenuKeys.SELECTED_ROLE, selectedRole);
        }
        menuHost.open("permissions", player, sb.build());
    }

    @Override public void openSettingsMenu(Player player, Island island) { secondaryMenus.openSettingsMenu(player, island); }
    @Override public void openWarpsMenu(Player player, @Nullable Island island) { secondaryMenus.openWarpsMenu(player, island); }
    @Override public void openBorderMenu(Player player, Island island) { secondaryMenus.openBorderMenu(player, island); }
    @Override public void openRadiusMenu(Player player, Island island) { secondaryMenus.openRadiusMenu(player, island); }
    @Override public void openHomesMenu(Player player, Island island) { secondaryMenus.openHomesMenu(player, island); }
    @Override public void openBiomeMenu(Player player, Island island) { secondaryMenus.openBiomeMenu(player, island); }
    @Override public void openCoopsMenu(Player player, Island island) { secondaryMenus.openCoopsMenu(player, island); }
    @Override public void openTemplatesMenu(Player player, Island island) { secondaryMenus.openTemplatesMenu(player, island); }
    @Override public void openBansMenu(Player player, Island island) { secondaryMenus.openBansMenu(player, island); }
    @Override public void openVisitorsMenu(Player player, Island island) { secondaryMenus.openVisitorsMenu(player, island); }
    @Override public void openConfirm(Player player, Component title, Component body, Runnable onConfirm) { secondaryMenus.openConfirm(player, title, body, onConfirm); }

    @Override
    public void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit) {
        UiPreference pref = provider.players().getOrDefault(player.getUniqueId()).uiPreference();
        menuHost.openTextInput(
                player,
                preferDialogFor(pref),
                title,
                prompt,
                initial,
                msg(player, "ui.input-submit"),
                msg(player, "ui.confirm-no"),
                msg(player, "ui.chat-input-prompt", Placeholder.component("prompt", prompt)),
                msg(player, "ui.chat-input-cancelled"),
                onSubmit
        );
    }
}
