package com.aether.sky.addon.ui;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.gui.menu.ActionResult;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.visual.BorderColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Declarative {@link MenuModule} registering core UI {@code call:} actions without command dispatch.
 */
final class SkyMenuActions implements MenuModule {

    private final SparrowUiService ui;
    private final SparrowSecondaryMenus secondary;

    SkyMenuActions(SparrowUiService ui) {
        this.ui = ui;
        this.secondary = new SparrowSecondaryMenus(ui);
    }

    @Override
    public void register(MenuRegistry registry) {
        registerNavigationActions(registry);
        registerMemberAndPermissionActions(registry);
        registerLocationActions(registry);
        registerIslandSettingsAndSocialActions(registry);
    }

    private void registerNavigationActions(MenuRegistry registry) {
        registry.registerAction("teleport-home", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_HOME)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            p.closeInventory();
            ui.provider.teleports().teleportWithWarmup(p, () -> ui.provider.teleports().teleportToIsland(p, island, "default"));
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("open:main", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            ui.openMainPanel(ctx.player(), island, ui.resolveGameMode(island));
        }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:homes", ctx -> { ui.openHomesMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:members", ctx -> { ui.openMembersMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:permissions", ctx -> { ui.openPermissionsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND), null); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:settings", ctx -> { ui.openSettingsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:border", ctx -> { ui.openBorderMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:radius", ctx -> { ui.openRadiusMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:coops", ctx -> { ui.openCoopsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:visitors", ctx -> { ui.openVisitorsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:bans", ctx -> { ui.openBansMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:templates", ctx -> { ui.openTemplatesMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);

        registry.registerAction("open:reset", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_RESET)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            if (gameMode == null) {
                gameMode = ui.resolveGameMode(island);
            }
            Player p = ctx.player();
            if (!island.owner().equals(p.getUniqueId()) && !ui.provider.isBypassing(p)) {
                ui.messages.send(p, "addon.error-owner-only");
                return ActionResult.FAIL;
            }
            if (gameMode != null && gameMode.supportsBlueprints()
                    && gameMode.allowBlueprintChoiceOnReset()
                    && ui.provider.blueprints().listBundles(gameMode.gameModeId()).size() > 1) {
                ui.openResetMenu(p, island, gameMode);
                return ActionResult.OK;
            }
            final GameModeAddon gmFinal = gameMode;
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-title"), ui.msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                ui.performReset(p, island, gmFinal, null);
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("create-blueprint", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_CREATE)) return ActionResult.FAIL;
            String bundleId = ctx.get(SkyMenuKeys.BUNDLE_ID);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            if (gameMode == null) {
                gameMode = ui.resolveGameMode(ctx.get(SkyMenuKeys.ISLAND));
            }
            if (gameMode == null) {
                return ActionResult.FAIL;
            }
            Player p = ctx.player();
            p.closeInventory();
            String bp = (bundleId == null || bundleId.isBlank()) ? null : bundleId.trim();
            boolean teleportOnCreate = gameMode.teleportOnCreate();
            IslandCreateRequest req = IslandCreateRequest.of(p.getUniqueId(), gameMode, bp);
            ui.provider.lifecycle().createIsland(req).whenComplete((res, err) -> ui.runOnPlayer(p, () -> {
                if (err != null) {
                    ui.sendAsyncError(p, err);
                    return;
                }
                if (res == null || res.isFailure()) {
                    if (res != null) {
                        ui.sendOperationFailure(p, res);
                    }
                    return;
                }
                if (teleportOnCreate) {
                    ui.messages.send(p, "ui.island-created-success");
                    ui.provider.teleports().teleportToIsland(p, res.value(), "default");
                } else {
                    ui.messages.send(p, "player-cmd.created");
                }
            }));
            return ActionResult.OK;
        });

        registry.registerAction("reset-blueprint", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_RESET)) return ActionResult.FAIL;
            String bundleId = ctx.require(SkyMenuKeys.BUNDLE_ID);
            if (bundleId.isBlank()) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            Island island = ctx.get(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            if (island == null) {
                String gmId = gameMode != null ? gameMode.gameModeId() : null;
                island = ui.provider.contextResolver().resolveForPlayer(p, gmId).orElse(null);
            }
            if (island == null) {
                return ActionResult.FAIL;
            }
            if (gameMode == null) {
                gameMode = ui.resolveGameMode(island);
            }
            final Island targetIsland = island;
            final GameModeAddon resolvedGm = gameMode;
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-title"), ui.msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                ui.performReset(p, targetIsland, resolvedGm, bundleId);
            });
            return ActionResult.OK;
        }, SkyMenuKeys.BUNDLE_ID);

        registry.registerAction("preview-blueprint", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_PREVIEW)) return ActionResult.FAIL;
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            BlueprintBundle bundle = ctx.get(SkyMenuKeys.BUNDLE);
            if (gameMode == null || bundle == null) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            p.closeInventory();
            ui.provider.blueprints().startPreviewDetailed(p, gameMode, bundle)
                    .thenAccept(res -> ui.handlePreviewResult(p, bundle, gameMode, res));
            return ActionResult.OK;
        });

        registry.registerAction("confirm-yes", ctx -> {
            Runnable onConfirm = ctx.require(SkyMenuKeys.ON_CONFIRM);
            ctx.player().closeInventory();
            onConfirm.run();
        }, SkyMenuKeys.ON_CONFIRM);
    }

    @SuppressWarnings("unchecked")
    private void registerMemberAndPermissionActions(MenuRegistry registry) {
        registry.registerAction("promote-member", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_ROLE)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandMember member = ctx.require(SkyMenuKeys.MEMBER);
            List<IslandRole> roles = (List<IslandRole>) ctx.get(SkyMenuKeys.ROLES);
            if (roles == null || roles.isEmpty() || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_ROLES))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            UUID nextRole = cycleRole(roles, member.roleId());
            ui.provider.islandPermissions().assignRole(island, member.playerId(), nextRole)
                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openMembersMenu(actor, island)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.MEMBER);

        registry.registerAction("kick-member", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_TEAM_KICK)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandMember member = ctx.require(SkyMenuKeys.MEMBER);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_KICK))) {
                return ActionResult.SKIPPED;
            }
            String memberName = ctx.get(SkyMenuKeys.MEMBER_NAME);
            Player actor = ctx.player();
            ui.openConfirm(actor, ui.msg(actor, "ui.confirm-kick-title"),
                    ui.msg(actor, "ui.confirm-kick-body", Placeholder.unparsed("player", memberName != null ? memberName : "")), () ->
                            ui.provider.membership().removeMember(island, member.playerId(), true)
                                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openMembersMenu(actor, island))));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.MEMBER);

        registry.registerAction("invite-member", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_TEAM_INVITE)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            if (!ui.canManage(p, island, BuiltInPermissions.INVITE_MEMBER)) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.invite-title"), ui.msg(p, "ui.invite-prompt"), "", target -> {
                String clean = target != null ? target.trim() : "";
                if (clean.isEmpty()) {
                    return;
                }
                Optional<UUID> targetUuid = resolvePlayerUuid(clean);
                if (targetUuid.isEmpty()) {
                    ui.messages.send(p, "ui.player-not-found", Placeholder.unparsed("player", clean));
                    return;
                }
                GameModeAddon gm = ui.resolveGameMode(island);
                Duration inviteTtl = gm != null && gm.inviteExpireSeconds() > 0
                        ? Duration.ofSeconds(gm.inviteExpireSeconds())
                        : null;
                var res = ui.provider.invites().sendInvite(island, p.getUniqueId(), targetUuid.get(), inviteTtl);
                if (res.isFailure()) {
                    ui.sendOperationFailure(p, res);
                } else {
                    ui.messages.send(p, "ui.invite-sent-success", Placeholder.unparsed("player", clean));
                }
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("toggle-permission", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_ROLE)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandPermission perm = ctx.require(SkyMenuKeys.PERMISSION);
            TriState cur = ctx.require(SkyMenuKeys.PERM_STATE);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            IslandRole selectedRole = ctx.get(SkyMenuKeys.SELECTED_ROLE);
            Player p = ctx.player();
            TriState next = switch (cur) {
                case INHERIT -> TriState.ALLOW;
                case ALLOW -> TriState.DENY;
                case DENY -> TriState.INHERIT;
            };
            if (selectedRole == null) {
                ui.provider.islandPermissions().setGuestPermission(island, perm, next)
                        .thenRun(() -> ui.runOnPlayer(p, () -> ui.openPermissionsMenu(p, island, null)));
            } else {
                ui.provider.islandPermissions().setRolePermission(island, selectedRole.id(), perm, next)
                        .thenRun(() -> ui.runOnPlayer(p, () -> ui.openPermissionsMenu(p, island, selectedRole.id())));
            }
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.PERMISSION, SkyMenuKeys.PERM_STATE);

        registry.registerAction("switch-permission-role", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_ROLE)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            List<IslandRole> roles = (List<IslandRole>) ctx.get(SkyMenuKeys.ROLES);
            if (roles == null || roles.isEmpty()) {
                return ActionResult.SKIPPED;
            }
            IslandRole selectedRole = ctx.get(SkyMenuKeys.SELECTED_ROLE);
            Player p = ctx.player();
            if (selectedRole == null) {
                ui.openPermissionsMenu(p, island, roles.getFirst().id());
            } else {
                int idx = -1;
                for (int i = 0; i < roles.size(); i++) {
                    if (roles.get(i).id().equals(selectedRole.id())) {
                        idx = i;
                        break;
                    }
                }
                if (idx < 0 || idx + 1 >= roles.size()) {
                    ui.openPermissionsMenu(p, island, null);
                } else {
                    ui.openPermissionsMenu(p, island, roles.get(idx + 1).id());
                }
            }
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("inspect-template", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_TEMPLATE)) return ActionResult.FAIL;
            Island island = ctx.get(SkyMenuKeys.ISLAND);
            String key = ctx.require(SkyMenuKeys.TEMPLATE_KEY);
            Player p = ctx.player();
            p.closeInventory();
            Optional<PermissionTemplate> tplOpt = ui.provider.templates()
                    .findTemplate(key, island != null ? island.owner() : null);
            if (tplOpt.isEmpty()) {
                ui.messages.send(p, "ui.template-not-found", Placeholder.unparsed("key", key));
                return ActionResult.FAIL;
            }
            PermissionTemplate tpl = tplOpt.get();
            ui.messages.send(p, "ui.template-inspect-detail",
                    Placeholder.unparsed("name", tpl.displayName()),
                    Placeholder.unparsed("key", tpl.key()),
                    Placeholder.unparsed("scope", tpl.scope().name()),
                    Placeholder.unparsed("entries", String.valueOf(tpl.entries().size())));
            return ActionResult.OK;
        }, SkyMenuKeys.TEMPLATE_KEY);
    }

    private void registerLocationActions(MenuRegistry registry) {
        registry.registerAction("teleport-named-home", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_HOME)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            Player p = ctx.player();
            p.closeInventory();
            ui.provider.teleports().teleportWithWarmup(p,
                    () -> ui.provider.teleports().teleportToIsland(p, island, homeName));
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("rename-home", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_SETHOME)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            if (Boolean.TRUE.equals(ctx.get(SkyMenuKeys.HOME_IS_DEFAULT)) || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_HOMES))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.openTextInput(p, ui.msg(p, "ui.home-rename-title", Placeholder.unparsed("home", homeName)),
                    ui.msg(p, "ui.home-rename-prompt"), homeName, newName -> {
                        if (!newName.isBlank()) {
                            ui.provider.geometry().renameHome(island, homeName, newName.trim())
                                    .whenComplete((ok, err) -> ui.runOnPlayer(p, () -> ui.openHomesMenu(p, island)));
                        }
                    });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("delete-home", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_SETHOME)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            if (Boolean.TRUE.equals(ctx.get(SkyMenuKeys.HOME_IS_DEFAULT)) || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_HOMES))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-delete-home-title"),
                    ui.msg(p, "ui.confirm-delete-home-body", Placeholder.unparsed("home", homeName)),
                    () -> ui.provider.geometry().deleteHome(island, homeName)
                            .whenComplete((ok, err) -> ui.runOnPlayer(p, () -> ui.openHomesMenu(p, island))));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("add-home", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_SETHOME)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openTextInput(p, ui.msg(p, "ui.home-create-title"), ui.msg(p, "ui.home-create-prompt"), "", name -> {
                if (name.isBlank()) {
                    return;
                }
                if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                    ui.messages.send(p, "ui.must-stand-inside");
                    return;
                }
                ui.provider.geometry().setHome(island, name.trim(), IslandPoint.of(p.getLocation()), p.getUniqueId(), ui.provider.isBypassing(p))
                        .whenComplete((v, err) -> ui.runOnPlayer(p, () -> {
                            if (err != null) {
                                ui.sendAsyncError(p, err);
                            } else {
                                ui.openHomesMenu(p, island);
                            }
                        }));
            });
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("reset-homes", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_SETHOME)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-homes-title"), ui.msg(p, "ui.confirm-reset-homes-body"), () ->
                    ui.provider.geometry().resetHomesToDefault(island)
                            .whenComplete((v, err) -> ui.runOnPlayer(p, () -> ui.openHomesMenu(p, island))));
        }, SkyMenuKeys.ISLAND);
    }

    private void registerIslandSettingsAndSocialActions(MenuRegistry registry) {
        registry.registerAction("toggle-setting", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_SETTINGS)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandSetting setting = ctx.require(SkyMenuKeys.SETTING);
            Boolean cur = ctx.require(SkyMenuKeys.SETTING_VALUE);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.provider.islandPermissions().setSetting(island, setting, !cur)
                    .thenRun(() -> ui.runOnPlayer(p, () -> ui.openSettingsMenu(p, island)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.SETTING, SkyMenuKeys.SETTING_VALUE);

        registry.registerAction("rename-island", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_RENAME)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            String displayName = ctx.get(SkyMenuKeys.DISPLAY_NAME);
            Player p = ctx.player();
            if (!ui.canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.rename-title"), ui.msg(p, "ui.rename-prompt"), displayName != null ? displayName : "", text -> {
                if (!text.isBlank()) {
                    ui.provider.geometry().setName(island, text).whenComplete((v, err) -> ui.runOnPlayer(p, () -> {
                        if (err != null) {
                            ui.sendAsyncError(p, err);
                        } else {
                            ui.openMainPanel(p, island, gameMode != null ? gameMode : ui.resolveGameMode(island));
                        }
                    }));
                }
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("describe-island", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_RENAME)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            String description = ctx.get(SkyMenuKeys.DESCRIPTION);
            Player p = ctx.player();
            if (!ui.canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.desc-title"), ui.msg(p, "ui.desc-prompt"),
                    "-".equals(description) || description == null ? "" : description, text ->
                            ui.provider.geometry().setDescription(island, text).whenComplete((v, err) -> ui.runOnPlayer(p, () -> {
                                if (err != null) {
                                    ui.sendAsyncError(p, err);
                                } else {
                                    ui.openMainPanel(p, island, gameMode != null ? gameMode : ui.resolveGameMode(island));
                                }
                            })));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("set-border-color", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_BORDER)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String colorArg = ctx.arg(0, "").trim().toUpperCase(Locale.ROOT);
            if (colorArg.isEmpty()) {
                return ActionResult.SKIPPED;
            }
            BorderColor color;
            try {
                color = BorderColor.valueOf(colorArg);
            } catch (IllegalArgumentException ex) {
                return ActionResult.FAIL;
            }
            Player p = ctx.player();
            var meta = ui.provider.players().meta(p.getUniqueId());
            meta.set(PlayerMetaKeys.BORDER_COLOR, color == BorderColor.OFF ? BorderColor.BLUE : color);
            meta.set(PlayerMetaKeys.BORDER_ENABLED, color != BorderColor.OFF);
            ui.runOnPlayer(p, () -> {
                if (color == BorderColor.OFF) {
                    ui.provider.visuals().borders().clearBorder(p);
                } else {
                    ui.provider.visuals().borders().applyBorder(p, island, color);
                }
                ui.openBorderMenu(p, island);
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("apply-radius", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_RADIUS)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            RadiusBounds bounds = ctx.require(SkyMenuKeys.RADIUS_BOUNDS);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            String arg = ctx.arg(0, "").trim();
            if (arg.isEmpty()) {
                return ActionResult.SKIPPED;
            }
            int current = island.geometry().protectionRadius();
            int target;
            if ("max".equalsIgnoreCase(arg)) {
                target = bounds.max();
            } else {
                try {
                    if (arg.startsWith("+") || arg.startsWith("-")) {
                        target = bounds.clamp(current + Integer.parseInt(arg));
                    } else {
                        target = bounds.clamp(Integer.parseInt(arg));
                    }
                } catch (NumberFormatException ex) {
                    return ActionResult.FAIL;
                }
            }
            if (target == current) {
                return ActionResult.SKIPPED;
            }
            secondary.applyRadiusFromUi(p, island, bounds, target);
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.RADIUS_BOUNDS);

        registry.registerAction("custom-radius", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PERK_RADIUS)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            RadiusBounds bounds = ctx.require(SkyMenuKeys.RADIUS_BOUNDS);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            int current = island.geometry().protectionRadius();
            ui.openTextInput(p, ui.msg(p, "ui.radius-custom-title"),
                    ui.msg(p, "ui.radius-custom-prompt",
                            Placeholder.unparsed("min", String.valueOf(bounds.min())),
                            Placeholder.unparsed("max", String.valueOf(bounds.max()))),
                    String.valueOf(current), text -> {
                        int parsed;
                        try {
                            parsed = Integer.parseInt(text.trim());
                        } catch (NumberFormatException ex) {
                            ui.messages.send(p, "ui.radius-invalid-number");
                            return;
                        }
                        secondary.applyRadiusFromUi(p, island, bounds, parsed);
                    });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.RADIUS_BOUNDS);

        registry.registerAction("extend-coop", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_COOP)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandCoop coop = ctx.require(SkyMenuKeys.COOP);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            int quickStep = Math.max(1, ui.uiConfig().coopQuickExtendMinutes());
            Duration currentRemaining = coop.expiresAt() != null
                    ? Duration.between(Instant.now(), coop.expiresAt())
                    : Duration.ofMinutes(quickStep);
            Duration nextDuration = (currentRemaining.isNegative() ? Duration.ZERO : currentRemaining).plusMinutes(quickStep);
            CoopGrantOptions nextOpts = new CoopGrantOptions(
                    coop.templateId(),
                    nextDuration,
                    coop.revokeOnOwnerOffline(),
                    coop.revokeOnAllMembersOffline(),
                    coop.revokeOnCoopOffline()
            );
            ui.provider.coops().updateCoop(island, coop.playerId(), nextOpts)
                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openCoopsMenu(actor, island)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.COOP);

        registry.registerAction("revoke-coop", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_COOP)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandCoop coop = ctx.require(SkyMenuKeys.COOP);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            ui.provider.coops().removeCoop(island, coop.playerId())
                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openCoopsMenu(actor, island)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.COOP);

        registry.registerAction("add-coop", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_COOP)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.coop-add-title"), ui.msg(p, "ui.coop-add-prompt"), "", target -> {
                String clean = target != null ? target.trim() : "";
                if (clean.isEmpty()) {
                    return;
                }
                Optional<UUID> targetUuid = resolvePlayerUuid(clean);
                if (targetUuid.isEmpty()) {
                    ui.messages.send(p, "ui.player-not-found", Placeholder.unparsed("player", clean));
                    return;
                }
                ui.provider.coops().addCoop(island, targetUuid.get(), p.getUniqueId(), CoopGrantOptions.DEFAULTS)
                        .whenComplete((c, err) -> ui.runOnPlayer(p, () -> {
                            if (err != null) {
                                ui.sendAsyncError(p, err);
                            } else {
                                ui.openCoopsMenu(p, island);
                            }
                        }));
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("unban-player", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_BAN)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID bannedId = ctx.require(SkyMenuKeys.BANNED_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_BAN))) {
                return ActionResult.SKIPPED;
            }
            String name = ctx.get(SkyMenuKeys.BANNED_NAME);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-unban-title"),
                    ui.msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name != null ? name : "")), () ->
                            ui.provider.membership().unbanPlayer(island, bannedId)
                                    .thenRun(() -> ui.runOnPlayer(p, () -> ui.openBansMenu(p, island))));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.BANNED_ID);

        registry.registerAction("add-ban", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_BAN)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_BAN))) {
                ui.messages.send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.ban-add-title"), ui.msg(p, "ui.ban-add-prompt"), "", target -> {
                String clean = target != null ? target.trim() : "";
                if (clean.isEmpty()) {
                    return;
                }
                Optional<UUID> targetUuid = resolvePlayerUuid(clean);
                if (targetUuid.isEmpty()) {
                    ui.messages.send(p, "ui.player-not-found", Placeholder.unparsed("player", clean));
                    return;
                }
                ui.provider.membership().banPlayer(island, targetUuid.get())
                        .whenComplete((v, err) -> ui.runOnPlayer(p, () -> {
                            if (err != null) {
                                ui.sendAsyncError(p, err);
                            } else {
                                ui.openBansMenu(p, island);
                            }
                        }));
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("expel-visitor", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_BAN)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID visitorId = ctx.require(SkyMenuKeys.VISITOR_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_VISITORS))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            ui.provider.membership().expelPlayer(island, visitorId)
                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openVisitorsMenu(actor, island)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.VISITOR_ID);

        registry.registerAction("ban-visitor", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_BAN)) return ActionResult.FAIL;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID visitorId = ctx.require(SkyMenuKeys.VISITOR_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_VISITORS))) {
                return ActionResult.SKIPPED;
            }
            String visitorName = ctx.get(SkyMenuKeys.VISITOR_NAME);
            Player actor = ctx.player();
            ui.openConfirm(actor, ui.msg(actor, "ui.confirm-ban-title"),
                    ui.msg(actor, "ui.confirm-ban-body", Placeholder.unparsed("player", visitorName != null ? visitorName : "")), () ->
                            ui.provider.membership().banPlayer(island, visitorId)
                                    .thenRun(() -> ui.runOnPlayer(actor, () -> ui.openVisitorsMenu(actor, island))));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.VISITOR_ID);

        registry.registerAction("toggle-visitors-lock", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_VISITORS)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Boolean allowVisitors = ctx.require(SkyMenuKeys.ALLOW_VISITORS);
            Player p = ctx.player();
            ui.provider.islandPermissions().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors)
                    .thenRun(() -> ui.runOnPlayer(p, () -> ui.openVisitorsMenu(p, island)));
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.ALLOW_VISITORS);

        registry.registerAction("expel-all-visitors", ctx -> {
            if (!ui.requirePermission(ctx.player(), SkyPermissions.PLAYER_BAN)) return;
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-expel-all-title"), ui.msg(p, "ui.confirm-expel-all-body"), () ->
                    ui.provider.membership().evacuateVisitors(island)
                            .thenAccept(count -> ui.runOnPlayer(p, () -> {
                                ui.messages.send(p, "ui.visitors-expelled-all", Placeholder.unparsed("count", String.valueOf(count)));
                                ui.openVisitorsMenu(p, island);
                            })));
        }, SkyMenuKeys.ISLAND);
    }

    private Optional<UUID> resolvePlayerUuid(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return Optional.of(online.getUniqueId());
        }
        return ui.provider.players().resolveUuid(name);
    }

    private static @Nullable UUID cycleRole(List<IslandRole> roles, @Nullable UUID current) {
        if (roles.isEmpty()) {
            return null;
        }
        for (int i = 0; i < roles.size(); i++) {
            if (roles.get(i).id().equals(current)) {
                return roles.get((i + 1) % roles.size()).id();
            }
        }
        return roles.getFirst().id();
    }
}
