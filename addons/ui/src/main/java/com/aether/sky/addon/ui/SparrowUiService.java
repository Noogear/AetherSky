package com.aether.sky.addon.ui;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.gui.dialog.InteractionPromptService.TextPromptSpec;
import com.aether.gui.dialog.PromptThemeSpec;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.menu.MenuSpec;
import com.aether.hook.skin.SkinService;
import com.aether.item.GuiItems;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.text.DecimalFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Modular {@link UiService} implementation powered by {@link DeclarativeMenuHost} with
 * dynamic addon extension slots ({@code @ext:} / {@code source: extensions}) and conditions ({@code addon:} / {@code service:}).
 */
final class SparrowUiService implements UiService {

    private static final List<String> DEFAULT_MENU_RESOURCES = List.of(
            "menus/main.yml", "menus/create.yml", "menus/reset.yml", "menus/members.yml",
            "menus/settings.yml", "menus/permissions.yml", "menus/border.yml",
            "menus/size.yml", "menus/homes.yml",
            "menus/coops.yml", "menus/templates.yml", "menus/bans.yml", "menus/visitors.yml"
    );

    final Plugin plugin;
    final AetherSkyProvider provider;
    final MessageBundle messages;
    final DeclarativeMenuHost menuHost;
    private final com.aether.dialog.DeclarativeDialogHost confirmations;
    final UiMountServiceImpl mountBridge;
    final SkinService skinService;
    private final Supplier<UiConfig> uiConfig;
    private final SparrowSecondaryMenus secondaryMenus;

    SparrowUiService(
            Plugin plugin,
            AetherSkyProvider provider,
            MessageBundle messages,
            Path menusDir,
            ConfigManager configManager,
            ResourceProvider resources,
            Supplier<UiConfig> uiConfig
    ) {
        this.plugin = plugin;
        this.provider = provider;
        this.messages = messages;
        this.uiConfig = uiConfig != null ? uiConfig : () -> UiConfig.DEFAULTS;
        this.secondaryMenus = new SparrowSecondaryMenus(this);

        DeclarativeMenuHost.Builder hostBuilder = DeclarativeMenuHost.builder(plugin)
                .setupSparrowUi()
                .messages(messages, this::locale)
                .install(
                        new SkyMenuDataSources(this),
                        new SkyMenuActions(this)
                );
        hostBuilder.promptThemeOverride(base -> {
            UiConfig cfg = uiConfig();
            return base.withSlotStateTimeoutSeconds(cfg.ui().slotStateTimeoutSeconds());
        });
        if (configManager != null && menusDir != null) {
            hostBuilder.menusDirectory(menusDir, configManager, resources, DEFAULT_MENU_RESOURCES);
            Path addonRoot = menusDir.getParent() != null ? menusDir.getParent() : menusDir;
            Path optionalSettingsPrompts = AetherDataLayout.of(addonRoot).settingFile("prompts");
            hostBuilder.promptsFile(optionalSettingsPrompts, configManager, resources, null);
        }
        this.menuHost = hostBuilder.buildAndLoad();
        this.confirmations = plugin != null && menusDir != null && resources != null && org.bukkit.Bukkit.getServer() != null
                ? menuHost.mountConfirmDialog(menusDir.resolveSibling("dialogs"), resources, messages) : null;
        registerBuiltinConditions();
        this.skinService = SkinService.sharedOrLocal(plugin);
        this.mountBridge = new UiMountServiceImpl(this);
    }

    private void registerBuiltinConditions() {
        var reg = menuHost.registry();
        reg.actionRegistry().registerIdempotent(com.aether.action.ConditionType.of(
                com.aether.action.ActionKeys.of("aethersky", "addon"), "skyblock",
                (ctx, addonId) -> isAddonLoaded(addonId),
                com.aether.action.meta.ParamSpec.string("addon", true)));
        reg.actionRegistry().registerIdempotent(com.aether.action.ConditionType.of(
                com.aether.action.ActionKeys.of("aethersky", "requires"), "skyblock",
                (ctx, addonId) -> isAddonLoaded(addonId),
                com.aether.action.meta.ParamSpec.string("addon", true)));
        reg.actionRegistry().registerIdempotent(com.aether.action.ConditionType.of(
                com.aether.action.ActionKeys.of("aethersky", "service"), "skyblock",
                (ctx, serviceClassName) -> isServiceRegistered(serviceClassName),
                com.aether.action.meta.ParamSpec.string("service", true)));
        reg.invalidateConditionCache();
    }

    private boolean isAddonLoaded(@Nullable String addonId) {
        if (addonId == null || addonId.isBlank()) {
            return false;
        }
        String norm = addonId.trim();
        if (provider.addons().getAddon(norm).isPresent()) {
            return true;
        }
        return provider.addons().activeGameMode()
                .filter(gm -> gm.gameModeId().equalsIgnoreCase(norm))
                .isPresent();
    }

    private boolean isServiceRegistered(@Nullable String className) {
        if (className == null || className.isBlank()) {
            return false;
        }
        try {
            Class<?> cls = Class.forName(className.trim(), false, getClass().getClassLoader());
            return provider.services().find(cls).isPresent();
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    void runOnPlayer(Player player, Runnable task) {
        if (player == null || task == null) {
            return;
        }
        if (plugin != null && plugin.isEnabled() && player.getScheduler() != null) {
            player.getScheduler().run(plugin, scheduled -> {
                if (player.isOnline()) {
                    task.run();
                }
            }, null);
        } else {
            task.run();
        }
    }

    void shutdown() {
        try {
            menuHost.registry().clearMenus();
            if (confirmations != null) confirmations.close();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void reload() {
        try {
            if (confirmations != null) {
                var result = confirmations.reload();
                if (result.hasErrors()) plugin.getLogger().warning(result.formatAll());
            }
            menuHost.reload();
        } catch (Throwable ex) {
            if (plugin != null) {
                plugin.getComponentLogger().warn("Failed to reload AS-UI menus/*.yml", ex);
            }
        }
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    UiConfig uiConfig() {
        UiConfig cfg = uiConfig.get();
        return cfg != null ? cfg : UiConfig.DEFAULTS;
    }

    Locale locale(Player player) {
        Locale preferred = provider.players().getOrDefault(player.getUniqueId()).parsedPreferredLocale();
        return preferred != null ? preferred : player.locale();
    }

    Component msg(Player player, String key, TagResolver... placeholders) {
        return messages.render(locale(player), key, placeholders);
    }

    boolean canManage(Player player, Island island, IslandPermission perm) {
        return island.owner().equals(player.getUniqueId())
                || provider.isBypassing(player)
                || island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.ADMIN_OVERRIDE)
                || island.permissions().hasPermission(player.getUniqueId(), perm);
    }

    @Nullable GameModeAddon resolveGameMode(@Nullable Island island) {
        return provider.addons().activeGameMode().orElse(null);
    }

    BorderColor effectiveBorderColor(Player player) {
        var meta = provider.players().meta(player.getUniqueId());
        boolean enabled = meta.getOrDefault(PlayerMetaKeys.BORDER_ENABLED, true);
        if (!enabled) {
            return BorderColor.OFF;
        }
        return meta.getOrDefault(PlayerMetaKeys.BORDER_COLOR, BorderColor.BLUE);
    }

    String formatMoney(double amount) {
        if (provider.economy().isAvailable()) {
            return provider.economy().formatScaled(com.aether.sky.api.economy.MoneyMath.toScaled(amount));
        }
        return new DecimalFormat(uiConfig().effectiveNumberFormat()).format(amount);
    }

    @Nullable MenuSpec menuSpec(String menuId) {
        return menuHost.menuSpec(menuId);
    }

    void sendOperationFailure(Player player, com.aether.extension.OperationResult<?> res) {
        if (res.customReason() != null) {
            player.sendMessage(res.customReason());
            return;
        }
        if (SkyErrorCodes.INSUFFICIENT_FUNDS.equals(res.errorCode())) {
            String cost = res.paramString("cost");
            if (cost == null) {
                cost = res.paramString("detail");
            }
            messages.send(player, "ui.insufficient-funds", Placeholder.unparsed("cost", cost != null ? cost : ""));
            return;
        }
        if (SkyErrorCodes.SIZE_OUT_OF_RANGE.equals(res.errorCode())) {
            String min = res.paramString("min");
            String max = res.paramString("max");
            messages.send(player, "ui.size-out-of-range",
                    Placeholder.unparsed("min", min != null ? min : "1"),
                    Placeholder.unparsed("max", max != null ? max : "?"));
            return;
        }
        String errKey = res.errorMessageKey();
        if (errKey != null && messages.hasKey(locale(player), errKey)) {
            TagResolver.Builder tb = TagResolver.builder();
            res.params().forEach((k, v) -> tb.resolver(Placeholder.unparsed(k, String.valueOf(v))));
            messages.send(player, errKey, tb.build());
            return;
        }
        String msg = res.errorCode() != null ? res.errorCode().asString() : "unknown";
        String detail = res.paramString("detail");
        if (detail != null && !detail.isBlank()) {
            msg = msg + ": " + detail;
        }
        messages.send(player, "ui.action-failed", Placeholder.unparsed("error", msg));
    }

    void sendAsyncError(Player player, Throwable err) {
        Throwable root = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
        if (root instanceof IslandOperationException opEx) {
            sendOperationFailure(player, opEx.result());
            return;
        }
        String text = root.getMessage();
        if (text != null && text.contains("INSUFFICIENT_FUNDS:")) {
            messages.send(player, "ui.insufficient-funds",
                    Placeholder.unparsed("cost", text.substring(text.indexOf("INSUFFICIENT_FUNDS:") + "INSUFFICIENT_FUNDS:".length())));
        } else if (text != null && text.contains("SIZE_OUT_OF_RANGE:")) {
            String[] parts = text.substring(text.indexOf("SIZE_OUT_OF_RANGE:") + "SIZE_OUT_OF_RANGE:".length()).split(":");
            messages.send(player, "ui.size-out-of-range",
                    Placeholder.unparsed("min", parts.length > 0 ? parts[0] : "1"),
                    Placeholder.unparsed("max", parts.length > 1 ? parts[1] : "?"));
        } else {
            messages.send(player, "ui.action-failed",
                    Placeholder.unparsed("error", String.valueOf(text)));
        }
    }

    void handlePreviewResult(Player p, BlueprintBundle bundle, GameModeAddon gameMode, PreviewResult res) {
        if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
            return;
        }
        runOnPlayer(p, () -> {
            switch (res) {
                case NO_PERMISSION -> messages.send(p, "ui.preview-no-permission",
                        Placeholder.unparsed("permission", bundle.effectivePermission(gameMode.gameModeId())));
                case SCHEMATIC_MISSING -> messages.send(p, "ui.preview-missing-schematic");
                case EMPTY_SCHEMATIC -> messages.send(p, "ui.preview-empty");
                case ERROR -> messages.send(p, "ui.preview-error");
                case DISABLED -> messages.send(p, "ui.preview-unavailable");
                default -> {
                }
            }
        });
    }

    boolean requirePermission(Player player, String permission) {
        if (player.hasPermission(permission)) return true;
        messages.sendArgs(player, "error.server-no-permission", "permission", permission);
        return false;
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        if (!requirePermission(player, SkyPermissions.PLAYER_PANEL)) return;
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());
        String description = island.identity().description() != null && !island.identity().description().isBlank()
                ? island.identity().description()
                : "-";
        long activeCoops = island.membership().coops().stream()
                .filter(c -> !c.isExpired(Instant.now())).count();
        int curSize = island.geometry().sizeChunks();
        int maxSizeChunks = island.geometry().maxSizeChunks();

        MenuSession.Builder sb = MenuSession.builder()
                .contextTag("island")
                .attr(SkyMenuKeys.VIEWER, player)
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.DISPLAY_NAME, displayName)
                .attr(SkyMenuKeys.DESCRIPTION, description)
                .var("island", displayName)
                .var("display_name", displayName)
                .var("description", description)
                .var("members_count", island.membership().members().size() + 1)
                .var("border_color", effectiveBorderColor(player).name())
                .var("coops_count", activeCoops)
                .var("bans_count", island.membership().banned().size())
                .var("size", curSize)
                .var("max_size_chunks", maxSizeChunks)
                .var("diameter", (curSize << 4));
        if (gameMode != null) {
            sb.attr(SkyMenuKeys.GAME_MODE, gameMode);
        }
        menuHost.open("main", player, sb.build());
    }

    @Override
    public void openCreateMenu(Player player, GameModeAddon gameMode) {
        if (!requirePermission(player, SkyPermissions.PLAYER_CREATE)) return;
        if (plugin != null && gameMode != null) {
            var choices = provider.blueprints().listBundles().stream()
                    .filter(bundle -> !bundle.requirePermission()
                            || provider.blueprints().canBypassBundlePermission(player)
                            || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId())))
                    .map(bundle -> new com.aether.dialog.DialogRegistry.Option(bundle.id(),
                            messages.deserialize(bundle.displayName()), false)).toList();
            Component title = msg(player, "ui.create-title");
            if (choices.isEmpty()) {
                MenuSession session = MenuSession.builder().attr(SkyMenuKeys.GAME_MODE, gameMode).build();
                menuHost.prompts().openConfirm(null, player, session, "create-blueprint",
                        title, msg(player, "ui.create-dialog-body"), false);
            } else {
                menuHost.prompts().openChoice(player, title, msg(player, "ui.create-dialog-body"), choices,
                        selected -> performCreate(player, gameMode, selected));
            }
            return;
        }
        MenuSession session = MenuSession.builder()
                .contextTag("create")
                .attr(SkyMenuKeys.GAME_MODE, gameMode)
                .build();
        menuHost.open("create", player, session);
    }

    void performCreate(Player p, GameModeAddon gameMode, @Nullable String bundleId) {
        if (!requirePermission(p, SkyPermissions.PLAYER_CREATE)) return;
        p.closeInventory();
        String bp = (bundleId == null || bundleId.isBlank()) ? null : bundleId.trim();
        boolean teleportOnCreate = gameMode.teleportOnCreate();
        var req = com.aether.sky.api.island.IslandCreateRequest.of(p.getUniqueId(), gameMode, bp);
        provider.lifecycle().createIsland(req).whenComplete((res, err) -> runOnPlayer(p, () -> {
            if (err != null) {
                sendAsyncError(p, err);
                return;
            }
            if (res == null || res.isFailure()) {
                if (res != null) {
                    sendOperationFailure(p, res);
                }
                return;
            }
            if (teleportOnCreate) {
                messages.send(p, "ui.island-created-success");
                provider.teleports().teleportToIsland(p, res.value(), "default");
            } else {
                messages.send(p, "player-cmd.created");
            }
        }));
    }

    @Override
    public void openResetMenu(Player player, Island island, GameModeAddon gameMode) {
        if (!requirePermission(player, SkyPermissions.PLAYER_RESET)) return;
        GameModeAddon gm = gameMode != null ? gameMode : resolveGameMode(island);
        boolean allowChoice = gm == null || gm.allowBlueprintChoiceOnReset();
        Collection<BlueprintBundle> rawBundles = (gm != null && gm.supportsBlueprints() && allowChoice)
                ? provider.blueprints().listBundles()
                : List.of();
        if (rawBundles.size() <= 1) {
            String blueprintId = (!allowChoice || rawBundles.isEmpty()) ? null : rawBundles.iterator().next().id();
            MenuSession session = MenuSession.builder()
                    .contextTag("reset")
                    .attr(SkyMenuKeys.ISLAND, island)
                    .attr(SkyMenuKeys.GAME_MODE, gm)
                    .attr(SkyMenuKeys.BUNDLE_ID, blueprintId)
                    .build();
            menuHost.prompts().openConfirm(null, player, session, "reset-island",
                    msg(player, "ui.confirm-reset-title"), msg(player, "ui.confirm-reset-body"), true);
            return;
        }
        MenuSession session = MenuSession.builder()
                .contextTag("reset")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.GAME_MODE, gm)
                .build();
        menuHost.open("reset", player, session);
    }

    void performReset(Player player, Island island, @Nullable GameModeAddon gameMode, @Nullable String blueprintId) {
        if (!requirePermission(player, SkyPermissions.PLAYER_RESET)) return;
        var req = com.aether.sky.api.island.IslandResetRequest.of(island, player, blueprintId);
        provider.lifecycle().resetIsland(req).whenComplete((res, err) -> runOnPlayer(player, () -> {
            if (err != null) {
                sendAsyncError(player, err);
                return;
            }
            if (res == null || res.isFailure()) {
                if (res != null) {
                    sendOperationFailure(player, res);
                }
                return;
            }
            if (gameMode == null || gameMode.teleportOnReset()) {
                messages.send(player, "ui.island-reset-success");
                provider.teleports().teleportToIsland(player, island, "default");
            } else {
                messages.send(player, "player-cmd.reset-done");
            }
        }));
    }

    @Override
    public void openMembersMenu(Player player, Island island) {
        if (!requirePermission(player, SkyPermissions.PLAYER_TEAM_VIEW)) return;
        boolean canInvite = player.hasPermission(SkyPermissions.PLAYER_TEAM_INVITE)
                && canManage(player, island, BuiltInPermissions.INVITE_MEMBER);
        boolean canKick = player.hasPermission(SkyPermissions.PLAYER_TEAM_KICK)
                && canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        boolean canRoles = player.hasPermission(SkyPermissions.PLAYER_ROLE)
                && canManage(player, island, BuiltInPermissions.MANAGE_ROLES);
        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

        MenuSession session = MenuSession.builder()
                .contextTag("members")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.ROLES, roles)
                .attr(SkyMenuKeys.CAN_ROLES, canRoles)
                .attr(SkyMenuKeys.CAN_KICK, canKick)
                .var("can_invite", canInvite)
                .var("can_kick", canKick)
                .build();
        menuHost.open("members", player, session);
    }

    @Override
    public void openPermissionsMenu(Player player, Island island, @Nullable UUID roleId) {
        if (!requirePermission(player, SkyPermissions.PLAYER_ROLE)) return;
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);
        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());
        IslandRole selectedRole = roleId != null ? island.membership().role(roleId).orElse(null) : null;
        String roleLabel = selectedRole == null
                ? messages.raw(locale(player), "ui.role-guest")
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

    @Override
    public void openSettingsMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PLAYER_SETTINGS)) secondaryMenus.openSettingsMenu(player, island);
    }
    @Override
    public void openBorderMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PERK_BORDER)) secondaryMenus.openBorderMenu(player, island);
    }
    @Override
    public void openSizeMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PERK_SIZE_CHUNKS)) secondaryMenus.openSizeMenu(player, island);
    }
    @Override
    public void openHomesMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PLAYER_HOME)) secondaryMenus.openHomesMenu(player, island);
    }
    @Override
    public void openCoopsMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PLAYER_COOP)) secondaryMenus.openCoopsMenu(player, island);
    }
    @Override
    public void openTemplatesMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PERK_TEMPLATE)) secondaryMenus.openTemplatesMenu(player, island);
    }
    @Override
    public void openBansMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PLAYER_BAN)) secondaryMenus.openBansMenu(player, island);
    }
    @Override
    public void openVisitorsMenu(Player player, Island island) {
        if (requirePermission(player, SkyPermissions.PLAYER_VISITORS)) secondaryMenus.openVisitorsMenu(player, island);
    }


    @Override
    public void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit) {
        menuHost.prompts().openText(null, player, new TextPromptSpec(
                title, prompt, initial != null ? initial : "", msg(player, "ui.input-submit"),
                msg(player, "ui.confirm-no"), text -> {
                    onSubmit.accept(text);
                    return true;
                }, null));
    }
}
