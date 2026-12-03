package com.aether.sky.ui;

import com.aether.gui.menu.ActionResult;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.visual.BorderColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Declarative {@link MenuModule} registering all AetherSky typed {@code call:} actions.
 */
final class SkyMenuActions implements MenuModule {

    private final SparrowUiService ui;
    private final SparrowSecondaryMenus secondary;

    SkyMenuActions(SparrowUiService ui, SparrowSecondaryMenus secondary) {
        this.ui = ui;
        this.secondary = secondary;
    }

    @Override
    public void register(MenuRegistry registry) {
        registerNavigationActions(registry);
        registerMemberAndPermissionActions(registry);
        registerLocationAndBiomeActions(registry);
        registerIslandSettingsAndSocialActions(registry);
    }

    private void registerNavigationActions(MenuRegistry registry) {
        registry.registerAction("teleport-home", ctx -> {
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
        registry.registerAction("open:warps", ctx -> { ui.openWarpsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:public-warps", ctx -> { ui.openWarpsMenu(ctx.player(), null); });
        registry.registerAction("open:border", ctx -> { ui.openBorderMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:radius", ctx -> { ui.openRadiusMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:biomes", ctx -> { ui.openBiomeMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:coops", ctx -> { ui.openCoopsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:visitors", ctx -> { ui.openVisitorsMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:bans", ctx -> { ui.openBansMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);
        registry.registerAction("open:templates", ctx -> { ui.openTemplatesMenu(ctx.player(), ctx.require(SkyMenuKeys.ISLAND)); }, SkyMenuKeys.ISLAND);

        registry.registerAction("open:reset", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            if (gameMode == null) {
                gameMode = ui.resolveGameMode(island);
            }
            Player p = ctx.player();
            if (!island.owner().equals(p.getUniqueId()) && !ui.provider.isBypassing(p)) {
                ui.provider.messages().send(p, "addon.error-owner-only");
                return ActionResult.FAIL;
            }
            if (gameMode != null && gameMode.supportsBlueprints()
                    && ui.provider.blueprints().listBundles(gameMode.gameModeId()).size() > 1) {
                ui.openResetMenu(p, island, gameMode);
                return ActionResult.OK;
            }
            String cmd = ui.primaryCmd(gameMode, island);
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-title"), ui.msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                p.performCommand(cmd + " reset confirm");
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("create-blueprint", ctx -> {
            String bundleId = ctx.get(SkyMenuKeys.BUNDLE_ID);
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            Player p = ctx.player();
            p.closeInventory();
            p.performCommand(bundleId != null && !bundleId.isBlank() ? cmd + " create " + bundleId : cmd + " create");
        });

        registry.registerAction("reset-blueprint", ctx -> {
            String bundleId = ctx.require(SkyMenuKeys.BUNDLE_ID);
            if (bundleId.isBlank()) {
                return ActionResult.SKIPPED;
            }
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-title"), ui.msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                p.performCommand(cmd + " reset " + bundleId + " confirm");
            });
            return ActionResult.OK;
        }, SkyMenuKeys.BUNDLE_ID);

        registry.registerAction("preview-blueprint", ctx -> {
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
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandMember member = ctx.require(SkyMenuKeys.MEMBER);
            List<IslandRole> roles = (List<IslandRole>) ctx.get(SkyMenuKeys.ROLES);
            if (roles == null || roles.isEmpty() || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_ROLES))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            UUID nextRole = cycleRole(roles, member.roleId());
            ui.provider.islands().assignRole(island, member.playerId(), nextRole).thenRun(() ->
                    ui.scheduler.runForEntity(actor, () -> ui.openMembersMenu(actor, island), null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.MEMBER);

        registry.registerAction("kick-member", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandMember member = ctx.require(SkyMenuKeys.MEMBER);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_KICK))) {
                return ActionResult.SKIPPED;
            }
            String memberName = ctx.get(SkyMenuKeys.MEMBER_NAME);
            Player actor = ctx.player();
            ui.openConfirm(actor, ui.msg(actor, "ui.confirm-kick-title"),
                    ui.msg(actor, "ui.confirm-kick-body", Placeholder.unparsed("player", memberName != null ? memberName : "")), () ->
                            ui.provider.islands().removeMember(island, member.playerId(), true).thenRun(() ->
                                    ui.scheduler.runForEntity(actor, () -> ui.openMembersMenu(actor, island), null)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.MEMBER);

        registry.registerAction("invite-member", ctx -> {
            Player p = ctx.player();
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            ui.openTextInput(p, ui.msg(p, "ui.invite-title"), ui.msg(p, "ui.invite-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand(cmd + " invite " + target.trim());
            });
        });

        registry.registerActionAliases(List.of("toggle_permission", "toggle-permission"), ctx -> {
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
                ui.provider.islands().setGuestPermission(island, perm, next).thenRun(() ->
                        ui.scheduler.runForEntity(p, () -> ui.openPermissionsMenu(p, island, null), null));
            } else {
                ui.provider.islands().setRolePermission(island, selectedRole.id(), perm, next).thenRun(() ->
                        ui.scheduler.runForEntity(p, () -> ui.openPermissionsMenu(p, island, selectedRole.id()), null));
            }
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.PERMISSION, SkyMenuKeys.PERM_STATE);

        registry.registerAction("switch-permission-role", ctx -> {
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
            String key = ctx.require(SkyMenuKeys.TEMPLATE_KEY);
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            Player p = ctx.player();
            p.closeInventory();
            p.performCommand(cmd + " template info " + key);
        }, SkyMenuKeys.TEMPLATE_KEY);
    }

    private void registerLocationAndBiomeActions(MenuRegistry registry) {
        registry.registerActionAliases(List.of("select_biome", "select-biome"), ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Biome biome = ctx.require(SkyMenuKeys.BIOME);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.provider.messages().send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            p.closeInventory();
            String biomeKey = biome.getKey().getKey();
            ui.provider.islands().setBiome(island, biome, org.bukkit.World.Environment.NORMAL, p.getUniqueId()).whenComplete((v, err) ->
                    ui.scheduler.runForEntity(p, () -> {
                        if (err != null) {
                            ui.sendAsyncError(p, err);
                        } else {
                            ui.provider.messages().send(p, "ui.biome-applied", Placeholder.unparsed("biome", biomeKey));
                        }
                    }, null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.BIOME);

        registry.registerAction("teleport-named-home", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            Player p = ctx.player();
            p.closeInventory();
            ui.provider.teleports().teleportWithWarmup(p,
                    () -> ui.provider.teleports().teleportToIsland(p, island, homeName));
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("rename-home", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            if (Boolean.TRUE.equals(ctx.get(SkyMenuKeys.HOME_IS_DEFAULT)) || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_HOMES))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.openTextInput(p, ui.msg(p, "ui.home-rename-title", Placeholder.unparsed("home", homeName)),
                    ui.msg(p, "ui.home-rename-prompt"), homeName, newName -> {
                        if (!newName.isBlank()) {
                            ui.provider.islands().renameHome(island, homeName, newName.trim())
                                    .whenComplete((ok, err) ->
                                            ui.scheduler.runForEntity(p, () -> ui.openHomesMenu(p, island), null));
                        }
                    });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("delete-home", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            String homeName = ctx.require(SkyMenuKeys.HOME_NAME);
            if (Boolean.TRUE.equals(ctx.get(SkyMenuKeys.HOME_IS_DEFAULT)) || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_HOMES))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-delete-home-title"),
                    ui.msg(p, "ui.confirm-delete-home-body", Placeholder.unparsed("home", homeName)),
                    () -> ui.provider.islands().deleteHome(island, homeName).whenComplete((ok, err) ->
                            ui.scheduler.runForEntity(p, () -> ui.openHomesMenu(p, island), null)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.HOME_NAME);

        registry.registerAction("add-home", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openTextInput(p, ui.msg(p, "ui.home-create-title"), ui.msg(p, "ui.home-create-prompt"), "", name -> {
                if (name.isBlank()) return;
                if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                    ui.provider.messages().send(p, "ui.must-stand-inside");
                    return;
                }
                ui.provider.islands().setHome(island, name.trim(), IslandPoint.of(p.getLocation()), p.getUniqueId())
                        .whenComplete((v, err) -> {
                            if (err != null) {
                                ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                            } else {
                                ui.scheduler.runForEntity(p, () -> ui.openHomesMenu(p, island), null);
                            }
                        });
            });
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("reset-homes", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-reset-homes-title"), ui.msg(p, "ui.confirm-reset-homes-body"), () ->
                    ui.provider.islands().resetHomesToDefault(island).whenComplete((v, err) ->
                            ui.scheduler.runForEntity(p, () -> ui.openHomesMenu(p, island), null)));
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("teleport-warp", ctx -> {
            IslandWarp warp = ctx.require(SkyMenuKeys.WARP);
            Player p = ctx.player();
            p.closeInventory();
            ui.provider.teleports().teleportWithWarmup(p, () -> ui.provider.teleports().teleportSafe(p, warp.location()));
        }, SkyMenuKeys.WARP);

        registry.registerAction("toggle-warp-public", ctx -> {
            Island island = ctx.get(SkyMenuKeys.ISLAND);
            IslandWarp warp = ctx.require(SkyMenuKeys.WARP);
            if (island == null || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_WARPS))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.provider.islands().setWarp(island, warp.name(), warp.location(), !warp.isPublic(), p.getUniqueId())
                    .whenComplete((w, err) -> {
                        if (err != null) {
                            ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                        } else {
                            ui.scheduler.runForEntity(p, () -> ui.openWarpsMenu(p, island), null);
                        }
                    });
            return ActionResult.OK;
        }, SkyMenuKeys.WARP);

        registry.registerAction("delete-warp", ctx -> {
            Island island = ctx.get(SkyMenuKeys.ISLAND);
            IslandWarp warp = ctx.require(SkyMenuKeys.WARP);
            if (island == null || !Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_WARPS))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-delete-warp-title"),
                    ui.msg(p, "ui.confirm-delete-warp-body", Placeholder.unparsed("warp", warp.name())),
                    () -> ui.provider.islands().deleteWarp(island, warp.name()).whenComplete((ok, err) -> {
                        if (err != null) {
                            ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                        } else {
                            ui.scheduler.runForEntity(p, () -> ui.openWarpsMenu(p, island), null);
                        }
                    }));
            return ActionResult.OK;
        }, SkyMenuKeys.WARP);

        registry.registerAction("add-warp", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openTextInput(p, ui.msg(p, "ui.warp-create-title"), ui.msg(p, "ui.warp-create-prompt"), "", name -> {
                if (name.isBlank()) return;
                if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                    ui.provider.messages().send(p, "ui.must-stand-inside");
                    return;
                }
                ui.provider.islands().setWarp(island, name.trim(), IslandPoint.of(p.getLocation()), true, p.getUniqueId())
                        .whenComplete((w, err) -> {
                            if (err != null) {
                                ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                            } else {
                                ui.scheduler.runForEntity(p, () -> ui.openWarpsMenu(p, island), null);
                            }
                        });
            });
        }, SkyMenuKeys.ISLAND);
    }

    private void registerIslandSettingsAndSocialActions(MenuRegistry registry) {
        registry.registerActionAliases(List.of("toggle_setting", "toggle-setting"), ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandSetting setting = ctx.require(SkyMenuKeys.SETTING);
            Boolean cur = ctx.require(SkyMenuKeys.SETTING_VALUE);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player p = ctx.player();
            ui.provider.islands().setSetting(island, setting, !cur).thenRun(() ->
                    ui.scheduler.runForEntity(p, () -> ui.openSettingsMenu(p, island), null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.SETTING, SkyMenuKeys.SETTING_VALUE);

        registry.registerAction("toggle-fly", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            Player p = ctx.player();
            boolean canFly = island.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.ISLAND_FLY)
                    || ui.provider.isBypassing(p)
                    || p.hasPermission("aethersky.fly.bypass");
            if (!canFly) {
                ui.provider.messages().send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            boolean next = !ui.provider.players().getOrDefault(p.getUniqueId()).flyEnabled();
            p.performCommand(ui.primaryCmd(gameMode, island) + " fly " + (next ? "on" : "off"));
            ui.scheduler.runForEntityLater(p, () -> {
                if (p.isOnline()) ui.openMainPanel(p, island, gameMode != null ? gameMode : ui.resolveGameMode(island));
            }, null, 2L);
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("rename-island", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            String displayName = ctx.get(SkyMenuKeys.DISPLAY_NAME);
            Player p = ctx.player();
            if (!ui.canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                ui.provider.messages().send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.rename-title"), ui.msg(p, "ui.rename-prompt"), displayName != null ? displayName : "", text -> {
                if (!text.isBlank()) {
                    ui.provider.islands().setName(island, text).whenComplete((v, err) -> {
                        if (err != null) {
                            ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                        } else {
                            ui.scheduler.runForEntity(p, () -> ui.openMainPanel(p, island, gameMode != null ? gameMode : ui.resolveGameMode(island)), null);
                        }
                    });
                }
            });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("describe-island", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            GameModeAddon gameMode = ctx.get(SkyMenuKeys.GAME_MODE);
            String description = ctx.get(SkyMenuKeys.DESCRIPTION);
            Player p = ctx.player();
            if (!ui.canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                ui.provider.messages().send(p, "addon.error-no-perm");
                return ActionResult.FAIL;
            }
            ui.openTextInput(p, ui.msg(p, "ui.desc-title"), ui.msg(p, "ui.desc-prompt"),
                    "-".equals(description) || description == null ? "" : description, text ->
                            ui.provider.islands().setDescription(island, text).whenComplete((v, err) -> {
                                if (err != null) {
                                    ui.scheduler.runForEntity(p, () -> ui.sendAsyncError(p, err), null);
                                } else {
                                    ui.scheduler.runForEntity(p, () -> ui.openMainPanel(p, island, gameMode != null ? gameMode : ui.resolveGameMode(island)), null);
                                }
                            }));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("set-border-color", ctx -> {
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
            ui.provider.players().updateBorder(p.getUniqueId(), color, color != BorderColor.OFF).thenRun(() ->
                    ui.scheduler.runForEntity(p, () -> {
                        if (color == BorderColor.OFF) {
                            ui.provider.visuals().borders().clearBorder(p);
                        } else {
                            ui.provider.visuals().borders().applyBorder(p, island, color);
                        }
                        ui.openBorderMenu(p, island);
                    }, null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND);

        registry.registerAction("apply-radius", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            RadiusBounds bounds = ctx.require(SkyMenuKeys.RADIUS_BOUNDS);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.provider.messages().send(p, "addon.error-no-perm");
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
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            RadiusBounds bounds = ctx.require(SkyMenuKeys.RADIUS_BOUNDS);
            Player p = ctx.player();
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                ui.provider.messages().send(p, "addon.error-no-perm");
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
                            ui.provider.messages().send(p, "ui.radius-invalid-number");
                            return;
                        }
                        secondary.applyRadiusFromUi(p, island, bounds, parsed);
                    });
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.RADIUS_BOUNDS);

        registry.registerAction("extend-coop", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandCoop coop = ctx.require(SkyMenuKeys.COOP);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            int quickStep = Math.max(1, ui.coopConfig().quickExtendMinutes());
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
            ui.provider.islands().updateCoop(island, coop.playerId(), nextOpts).thenRun(() ->
                    ui.scheduler.runForEntity(actor, () -> ui.openCoopsMenu(actor, island), null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.COOP);

        registry.registerAction("revoke-coop", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            IslandCoop coop = ctx.require(SkyMenuKeys.COOP);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_EDIT))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            ui.provider.islands().removeCoop(island, coop.playerId()).thenRun(() ->
                    ui.scheduler.runForEntity(actor, () -> ui.openCoopsMenu(actor, island), null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.COOP);

        registry.registerAction("add-coop", ctx -> {
            Player p = ctx.player();
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            ui.openTextInput(p, ui.msg(p, "ui.coop-add-title"), ui.msg(p, "ui.coop-add-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand(cmd + " coop add " + target.trim());
            });
        });

        registry.registerAction("unban-player", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID bannedId = ctx.require(SkyMenuKeys.BANNED_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_BAN))) {
                return ActionResult.SKIPPED;
            }
            String name = ctx.get(SkyMenuKeys.BANNED_NAME);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-unban-title"),
                    ui.msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name != null ? name : "")), () ->
                            ui.provider.islands().unbanPlayer(island, bannedId).thenRun(() ->
                                    ui.scheduler.runForEntity(p, () -> ui.openBansMenu(p, island), null)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.BANNED_ID);

        registry.registerAction("add-ban", ctx -> {
            Player p = ctx.player();
            String cmd = ui.primaryCmd(ctx.get(SkyMenuKeys.GAME_MODE), ctx.get(SkyMenuKeys.ISLAND));
            ui.openTextInput(p, ui.msg(p, "ui.ban-add-title"), ui.msg(p, "ui.ban-add-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand(cmd + " ban " + target.trim());
            });
        });

        registry.registerAction("expel-visitor", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID visitorId = ctx.require(SkyMenuKeys.VISITOR_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_VISITORS))) {
                return ActionResult.SKIPPED;
            }
            Player actor = ctx.player();
            ui.provider.islands().expelPlayer(island, visitorId).thenRun(() ->
                    ui.scheduler.runForEntity(actor, () -> ui.openVisitorsMenu(actor, island), null));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.VISITOR_ID);

        registry.registerAction("ban-visitor", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            UUID visitorId = ctx.require(SkyMenuKeys.VISITOR_ID);
            if (!Boolean.TRUE.equals(ctx.get(SkyMenuKeys.CAN_MANAGE_VISITORS))) {
                return ActionResult.SKIPPED;
            }
            String visitorName = ctx.get(SkyMenuKeys.VISITOR_NAME);
            Player actor = ctx.player();
            ui.openConfirm(actor, ui.msg(actor, "ui.confirm-ban-title"),
                    ui.msg(actor, "ui.confirm-ban-body", Placeholder.unparsed("player", visitorName != null ? visitorName : "")), () ->
                            ui.provider.islands().banPlayer(island, visitorId).thenRun(() ->
                                    ui.scheduler.runForEntity(actor, () -> ui.openVisitorsMenu(actor, island), null)));
            return ActionResult.OK;
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.VISITOR_ID);

        registry.registerAction("toggle-visitors-lock", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Boolean allowVisitors = ctx.require(SkyMenuKeys.ALLOW_VISITORS);
            Player p = ctx.player();
            ui.provider.islands().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors).thenRun(() ->
                    ui.scheduler.runForEntity(p, () -> ui.openVisitorsMenu(p, island), null));
        }, SkyMenuKeys.ISLAND, SkyMenuKeys.ALLOW_VISITORS);

        registry.registerAction("expel-all-visitors", ctx -> {
            Island island = ctx.require(SkyMenuKeys.ISLAND);
            Player p = ctx.player();
            ui.openConfirm(p, ui.msg(p, "ui.confirm-expel-all-title"), ui.msg(p, "ui.confirm-expel-all-body"), () ->
                    ui.provider.islands().evacuateVisitors(island).thenAccept(count ->
                            ui.scheduler.runForEntity(p, () -> {
                                ui.provider.messages().send(p, "ui.visitors-expelled-all", Placeholder.unparsed("count", String.valueOf(count)));
                                ui.openVisitorsMenu(p, island);
                            }, null)));
        }, SkyMenuKeys.ISLAND);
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
