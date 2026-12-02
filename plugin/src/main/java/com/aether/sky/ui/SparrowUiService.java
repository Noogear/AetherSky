package com.aether.sky.ui;

import com.aether.gui.menu.PaginatedMenuBuilder;
import com.aether.gui.menu.MenuDirectoryLoader;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.CompiledMenu;
import com.aether.gui.menu.MenuAction;
import com.aether.gui.menu.MenuSession;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.AetherDataLayout;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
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
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.gui.dialog.DialogAdapter;
import com.aether.gui.dialog.ChatPromptManager;
import com.aether.gui.dialog.GuiPrompts;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.momirealms.sparrow.ui.SparrowUI;
import com.aether.gui.menu.GuiSharedCache;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Unified {@link UiService} built on {@link SparrowUI} chest GUIs and optional Paper 1.21.8+ native Dialogs.
 */
public final class SparrowUiService implements UiService {


    static final List<Biome> CURATED_BIOMES = List.of(
            Biome.PLAINS, Biome.FOREST, Biome.TAIGA, Biome.JUNGLE,
            Biome.SAVANNA, Biome.DESERT, Biome.SNOWY_PLAINS, Biome.SWAMP,
            Biome.MUSHROOM_FIELDS, Biome.CHERRY_GROVE, Biome.MEADOW, Biome.BEACH,
            Biome.RIVER, Biome.DEEP_OCEAN, Biome.NETHER_WASTES, Biome.THE_END
    );

    static final long CLICK_THROTTLE_MS = 100L;
    private static final String[] DEFAULT_MENU_RESOURCES = {
            "menus/main.yml", "menus/create.yml", "menus/reset.yml", "menus/members.yml",
            "menus/settings.yml", "menus/permissions.yml", "menus/warps.yml", "menus/border.yml",
            "menus/radius.yml", "menus/homes.yml", "menus/biomes.yml",
            "menus/coops.yml", "menus/templates.yml", "menus/bans.yml", "menus/visitors.yml",
            "menus/confirm.yml"
    };
    final GuiSharedCache sharedCache = new GuiSharedCache();
    final MenuRegistry menuRegistry = new MenuRegistry();
    private @Nullable MenuDirectoryLoader menusLoader;
    final Plugin plugin;
    final AetherSkyProvider provider;
    static final Material DEFAULT_FILLER = Material.GRAY_STAINED_GLASS_PANE;
    static final Material DEFAULT_SECONDARY_FILLER = Material.BLACK_STAINED_GLASS_PANE;
    static final List<String> DEFAULT_MAIN_LAYOUT = List.of(
            "#########",
            "#H.M.P.S#",
            "#W.B.G.O#",
            "#V.X.F.N#",
            "#.T.D.R.#",
            "####C####"
    );

    final @Nullable DialogAdapter dialogAdapter;
    private final Supplier<CoreConfig.BlueprintSection> blueprintConfig;
    private final ChatPromptManager chatPrompts;
    private final SparrowSecondaryMenus secondaryMenus = new SparrowSecondaryMenus(this);

    private SparrowUiService(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable DialogAdapter dialogAdapter,
            Supplier<CoreConfig.BlueprintSection> blueprintConfig
    ) {
        this.plugin = plugin;
        this.provider = provider;
        this.dialogAdapter = dialogAdapter;
        this.blueprintConfig = blueprintConfig != null ? blueprintConfig : () -> CoreConfig.BlueprintSection.DEFAULTS;
        this.chatPrompts = new ChatPromptManager(plugin);
    }

    public static SparrowUiService initialize(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            @Nullable Supplier<CoreConfig.BlueprintSection> blueprintConfig
    ) {
        SparrowUI.getInstance().setUp(plugin);
        DialogAdapter adapter = GuiPrompts.loadPaperDialogAdapter();
        SparrowUiService service = new SparrowUiService(
                plugin,
                provider,
                adapter,
                blueprintConfig != null ? blueprintConfig : () -> CoreConfig.BlueprintSection.DEFAULTS
        );
        if (configManager != null) {
            Path menusDir = AetherDataLayout.of(plugin.getDataPath()).menusDir();
            service.menusLoader = new MenuDirectoryLoader(
                    menusDir,
                    configManager,
                    service.menuRegistry,
                    PaperDiagnostics.resourceProvider(plugin),
                    List.of(DEFAULT_MENU_RESOURCES)
            );
            service.registerMenuHandlers();
            service.menusLoader.loadAll();
        }
        Bukkit.getPluginManager().registerEvents(service.chatPrompts, plugin);
        return service;
    }

    @Override
    public void reload() {
        if (menusLoader != null) {
            try {
                menuRegistry.clearMenus();
                menusLoader.loadAll();
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("Failed to reload menus/*.yml", ex);
            }
        }

    }

    private void registerMenuHandlers() {
        menuRegistry.registerAction("teleport-home", (click, session) -> {
            Island island = session.attribute("island");
            if (island == null) return;
            Player p = click.player();
            p.closeInventory();
            provider.teleports().teleportWithWarmup(p, () -> provider.teleports().teleportToIsland(p, island, "default"));
        });
        menuRegistry.registerAction("open:homes", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openHomesMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:members", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openMembersMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:permissions", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openPermissionsMenu(click.player(), island, null);
        });
        menuRegistry.registerAction("open:settings", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openSettingsMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:warps", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openWarpsMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:border", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openBorderMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:radius", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openRadiusMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:biomes", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openBiomeMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:coops", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openCoopsMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:visitors", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openVisitorsMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:bans", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openBansMenu(click.player(), island);
        });
        menuRegistry.registerAction("open:templates", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openTemplatesMenu(click.player(), island);
        });
        menuRegistry.registerAction("promote-member", (click, session) -> {
            Island island = session.attribute("island");
            IslandMember member = session.attribute("member");
            List<IslandRole> roles = session.attribute("roles");
            Boolean canRoles = session.attribute("canRoles");
            if (island == null || member == null || roles == null || roles.isEmpty() || !Boolean.TRUE.equals(canRoles)) {
                return;
            }
            Player actor = click.player();
            UUID nextRole = cycleRole(roles, member.roleId());
            provider.islands().assignRole(island, member.playerId(), nextRole).thenRun(() ->
                    actor.getScheduler().run(plugin, t -> openMembersMenu(actor, island), null));
        });
        menuRegistry.registerAction("kick-member", (click, session) -> {
            Island island = session.attribute("island");
            IslandMember member = session.attribute("member");
            String memberName = session.attribute("memberName");
            Boolean canKick = session.attribute("canKick");
            if (island == null || member == null || !Boolean.TRUE.equals(canKick)) {
                return;
            }
            Player actor = click.player();
            openConfirm(actor, msg(actor, "ui.confirm-kick-title"),
                    msg(actor, "ui.confirm-kick-body", Placeholder.unparsed("player", memberName != null ? memberName : "")), () ->
                            provider.islands().removeMember(island, member.playerId(), true).thenRun(() ->
                                    actor.getScheduler().run(plugin, t -> openMembersMenu(actor, island), null)));
        });
        menuRegistry.registerAction("toggle_permission", (click, session) -> {
            Island island = session.attribute("island");
            IslandPermission perm = session.attribute("permission");
            IslandRole selectedRole = session.attribute("selectedRole");
            TriState cur = session.attribute("current");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || perm == null || cur == null || !Boolean.TRUE.equals(canEdit)) {
                return;
            }
            Player p = click.player();
            TriState next = switch (cur) {
                case INHERIT -> TriState.ALLOW;
                case ALLOW -> TriState.DENY;
                case DENY -> TriState.INHERIT;
            };
            if (selectedRole == null) {
                provider.islands().setGuestPermission(island, perm, next).thenRun(() ->
                        p.getScheduler().run(plugin, t -> openPermissionsMenu(p, island, null), null));
            } else {
                provider.islands().setRolePermission(island, selectedRole.id(), perm, next).thenRun(() ->
                        p.getScheduler().run(plugin, t -> openPermissionsMenu(p, island, selectedRole.id()), null));
            }
        });
        menuRegistry.registerAction("toggle_setting", (click, session) -> {
            Island island = session.attribute("island");
            IslandSetting setting = session.attribute("setting");
            Boolean cur = session.attribute("current");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || setting == null || cur == null || !Boolean.TRUE.equals(canEdit)) {
                return;
            }
            Player p = click.player();
            provider.islands().setSetting(island, setting, !cur).thenRun(() ->
                    p.getScheduler().run(plugin, t -> openSettingsMenu(p, island), null));
        });
        menuRegistry.registerAction("select_biome", (click, session) -> {
            Island island = session.attribute("island");
            Biome biome = session.attribute("biome");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || biome == null) {
                return;
            }
            Player p = click.player();
            if (!Boolean.TRUE.equals(canEdit)) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            p.closeInventory();
            String biomeKey = biome.getKey().getKey();
            provider.islands().setBiome(island, biome).whenComplete((v, err) ->
                    p.getScheduler().run(plugin, t -> {
                        if (err != null) {
                            sendAsyncError(p, err);
                        } else {
                            provider.messages().send(p, "ui.biome-applied", Placeholder.unparsed("biome", biomeKey));
                        }
                    }, null));
        });
        menuRegistry.registerAction("create-blueprint", (click, session) -> {
            String bundleId = session.attribute("bundleId");
            Player p = click.player();
            p.closeInventory();
            p.performCommand(bundleId != null && !bundleId.isBlank() ? "is create " + bundleId : "is create");
        });
        menuRegistry.registerAction("reset-blueprint", (click, session) -> {
            String bundleId = session.attribute("bundleId");
            if (bundleId == null || bundleId.isBlank()) return;
            Player p = click.player();
            openConfirm(p, msg(p, "ui.confirm-reset-title"), msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                p.performCommand("is reset " + bundleId + " confirm");
            });
        });
        menuRegistry.registerAction("preview-blueprint", (click, session) -> {
            GameModeAddon gameMode = session.attribute("gameMode");
            BlueprintBundle bundle = session.attribute("bundle");
            if (gameMode == null || bundle == null) return;
            Player p = click.player();
            p.closeInventory();
            provider.blueprints().startPreviewDetailed(p, gameMode, bundle)
                    .thenAccept(res -> handlePreviewResult(p, bundle, gameMode, res));
        });
        menuRegistry.registerAction("teleport-named-home", (click, session) -> {
            Island island = session.attribute("island");
            String homeName = session.attribute("homeName");
            if (island == null || homeName == null) return;
            Player p = click.player();
            p.closeInventory();
            provider.teleports().teleportWithWarmup(p,
                    () -> provider.teleports().teleportToIsland(p, island, homeName));
        });
        menuRegistry.registerAction("rename-home", (click, session) -> {
            Island island = session.attribute("island");
            String homeName = session.attribute("homeName");
            Boolean isDefault = session.attribute("isDefault");
            Boolean canManage = session.attribute("canManageHomes");
            if (island == null || homeName == null || Boolean.TRUE.equals(isDefault) || !Boolean.TRUE.equals(canManage)) {
                return;
            }
            Player p = click.player();
            openTextInput(p, msg(p, "ui.home-rename-title", Placeholder.unparsed("home", homeName)),
                    msg(p, "ui.home-rename-prompt"), homeName, newName -> {
                        if (!newName.isBlank()) {
                            provider.islands().renameHome(island, homeName, newName.trim())
                                    .whenComplete((ok, err) ->
                                            p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null));
                        }
                    });
        });
        menuRegistry.registerAction("delete-home", (click, session) -> {
            Island island = session.attribute("island");
            String homeName = session.attribute("homeName");
            Boolean isDefault = session.attribute("isDefault");
            Boolean canManage = session.attribute("canManageHomes");
            if (island == null || homeName == null || Boolean.TRUE.equals(isDefault) || !Boolean.TRUE.equals(canManage)) {
                return;
            }
            Player p = click.player();
            openConfirm(p, msg(p, "ui.confirm-delete-home-title"),
                    msg(p, "ui.confirm-delete-home-body", Placeholder.unparsed("home", homeName)),
                    () -> provider.islands().deleteHome(island, homeName).whenComplete((ok, err) ->
                            p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null)));
        });
        menuRegistry.registerAction("teleport-warp", (click, session) -> {
            IslandWarp warp = session.attribute("warp");
            if (warp == null) return;
            Player p = click.player();
            p.closeInventory();
            provider.teleports().teleportWithWarmup(p, () -> provider.teleports().teleportSafe(p, warp.location()));
        });
        menuRegistry.registerAction("toggle-warp-public", (click, session) -> {
            Island island = session.attribute("island");
            IslandWarp warp = session.attribute("warp");
            Boolean canManage = session.attribute("canManageWarps");
            if (island == null || warp == null || !Boolean.TRUE.equals(canManage)) return;
            Player p = click.player();
            provider.islands().setWarp(island, warp.name(), warp.location(), !warp.isPublic())
                    .whenComplete((w, err) -> {
                        if (err != null) {
                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                        } else {
                            p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                        }
                    });
        });
        menuRegistry.registerAction("delete-warp", (click, session) -> {
            Island island = session.attribute("island");
            IslandWarp warp = session.attribute("warp");
            Boolean canManage = session.attribute("canManageWarps");
            if (island == null || warp == null || !Boolean.TRUE.equals(canManage)) return;
            Player p = click.player();
            openConfirm(p, msg(p, "ui.confirm-delete-warp-title"),
                    msg(p, "ui.confirm-delete-warp-body", Placeholder.unparsed("warp", warp.name())),
                    () -> provider.islands().deleteWarp(island, warp.name()).whenComplete((ok, err) -> {
                        if (err != null) {
                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                        } else {
                            p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                        }
                    }));
        });
        menuRegistry.registerAction("inspect-template", (click, session) -> {
            String key = session.attribute("templateKey");
            if (key == null) return;
            Player p = click.player();
            p.closeInventory();
            p.performCommand("is template info " + key);
        });
        menuRegistry.registerAction("extend-coop", (click, session) -> {
            Island island = session.attribute("island");
            IslandCoop coop = session.attribute("coop");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || coop == null || !Boolean.TRUE.equals(canEdit)) return;
            Player actor = click.player();
            Duration currentRemaining = coop.expiresAt() != null
                    ? Duration.between(Instant.now(), coop.expiresAt())
                    : Duration.ofMinutes(30);
            Duration nextDuration = (currentRemaining.isNegative() ? Duration.ZERO : currentRemaining).plusMinutes(30);
            CoopGrantOptions nextOpts = new CoopGrantOptions(
                    coop.templateId(),
                    nextDuration,
                    coop.revokeOnOwnerOffline(),
                    coop.revokeOnAllMembersOffline(),
                    coop.revokeOnCoopOffline()
            );
            provider.islands().updateCoop(island, coop.playerId(), nextOpts).thenRun(() ->
                    actor.getScheduler().run(plugin, t -> openCoopsMenu(actor, island), null));
        });
        menuRegistry.registerAction("revoke-coop", (click, session) -> {
            Island island = session.attribute("island");
            IslandCoop coop = session.attribute("coop");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || coop == null || !Boolean.TRUE.equals(canEdit)) return;
            Player actor = click.player();
            provider.islands().removeCoop(island, coop.playerId()).thenRun(() ->
                    actor.getScheduler().run(plugin, t -> openCoopsMenu(actor, island), null));
        });
        menuRegistry.registerAction("unban-player", (click, session) -> {
            Island island = session.attribute("island");
            UUID bannedId = session.attribute("bannedId");
            String name = session.attribute("bannedName");
            Boolean canBan = session.attribute("canBan");
            if (island == null || bannedId == null || !Boolean.TRUE.equals(canBan)) return;
            Player p = click.player();
            openConfirm(p, msg(p, "ui.confirm-unban-title"),
                    msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name != null ? name : "")), () ->
                            provider.islands().unbanPlayer(island, bannedId).thenRun(() ->
                                    p.getScheduler().run(plugin, t -> openBansMenu(p, island), null)));
        });
        menuRegistry.registerAction("expel-visitor", (click, session) -> {
            Island island = session.attribute("island");
            UUID visitorId = session.attribute("visitorId");
            Boolean canManage = session.attribute("canManage");
            if (island == null || visitorId == null || !Boolean.TRUE.equals(canManage)) return;
            Player actor = click.player();
            provider.islands().expelPlayer(island, visitorId).thenRun(() ->
                    actor.getScheduler().run(plugin, t -> openVisitorsMenu(actor, island), null));
        });
        menuRegistry.registerAction("ban-visitor", (click, session) -> {
            Island island = session.attribute("island");
            UUID visitorId = session.attribute("visitorId");
            String visitorName = session.attribute("visitorName");
            Boolean canManage = session.attribute("canManage");
            if (island == null || visitorId == null || !Boolean.TRUE.equals(canManage)) return;
            Player actor = click.player();
            openConfirm(actor, msg(actor, "ui.confirm-ban-title"),
                    msg(actor, "ui.confirm-ban-body", Placeholder.unparsed("player", visitorName != null ? visitorName : "")), () ->
                            provider.islands().banPlayer(island, visitorId).thenRun(() ->
                                    actor.getScheduler().run(plugin, t -> openVisitorsMenu(actor, island), null)));
        });
        menuRegistry.registerAction("open:main", (click, session) -> {
            Island island = session.attribute("island");
            if (island != null) openMainPanel(click.player(), island, resolveGameMode(island));
        });
        menuRegistry.registerAction("toggle-fly", (click, session) -> {
            Island island = session.attribute("island");
            GameModeAddon gameMode = session.attribute("gameMode");
            if (island == null) return;
            Player p = click.player();
            boolean canFly = island.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.ISLAND_FLY)
                    || provider.isBypassing(p)
                    || p.hasPermission("aethersky.fly.bypass");
            if (!canFly) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            boolean next = !provider.players().getOrDefault(p.getUniqueId()).flyEnabled();
            p.performCommand("is fly " + (next ? "on" : "off"));
            p.getScheduler().runDelayed(plugin, t -> {
                if (p.isOnline()) openMainPanel(p, island, gameMode);
            }, null, 2L);
        });
        menuRegistry.registerAction("rename-island", (click, session) -> {
            Island island = session.attribute("island");
            GameModeAddon gameMode = session.attribute("gameMode");
            String displayName = session.attribute("displayName");
            if (island == null) return;
            Player p = click.player();
            if (!canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            openTextInput(p, msg(p, "ui.rename-title"), msg(p, "ui.rename-prompt"), displayName != null ? displayName : "", text -> {
                if (!text.isBlank()) {
                    provider.islands().setName(island, text).whenComplete((v, err) -> {
                        if (err != null) {
                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                        } else {
                            p.getScheduler().run(plugin, t -> openMainPanel(p, island, gameMode), null);
                        }
                    });
                }
            });
        });
        menuRegistry.registerAction("describe-island", (click, session) -> {
            Island island = session.attribute("island");
            GameModeAddon gameMode = session.attribute("gameMode");
            String description = session.attribute("description");
            if (island == null) return;
            Player p = click.player();
            if (!canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            openTextInput(p, msg(p, "ui.desc-title"), msg(p, "ui.desc-prompt"),
                    "-".equals(description) || description == null ? "" : description, text ->
                            provider.islands().setDescription(island, text).whenComplete((v, err) -> {
                                if (err != null) {
                                    p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                                } else {
                                    p.getScheduler().run(plugin, t -> openMainPanel(p, island, gameMode), null);
                                }
                            }));
        });
        menuRegistry.registerAction("open:reset", (click, session) -> {
            Island island = session.attribute("island");
            GameModeAddon gameMode = session.attribute("gameMode");
            if (island == null) return;
            Player p = click.player();
            if (!island.owner().equals(p.getUniqueId()) && !provider.isBypassing(p)) {
                provider.messages().send(p, "addon.error-owner-only");
                return;
            }
            if (gameMode != null && gameMode.supportsBlueprints()
                    && provider.blueprints().listBundles(gameMode.gameModeId()).size() > 1) {
                openResetMenu(p, island, gameMode);
                return;
            }
            openConfirm(p, msg(p, "ui.confirm-reset-title"), msg(p, "ui.confirm-reset-body"), () -> {
                p.closeInventory();
                p.performCommand("is reset confirm");
            });
        });
        menuRegistry.registerAction("set-border-color", (click, session) -> {
            Island island = session.attribute("island");
            BorderColor color = session.attribute("borderColor");
            if (island == null || color == null) return;
            Player p = click.player();
            provider.players().updateBorder(p.getUniqueId(), color, color != BorderColor.OFF).thenRun(() ->
                    p.getScheduler().run(plugin, t -> {
                        if (color == BorderColor.OFF) {
                            provider.visuals().borders().clearBorder(p);
                        } else {
                            provider.visuals().borders().applyBorder(p, island, color);
                        }
                        openBorderMenu(p, island);
                    }, null));
        });
        menuRegistry.registerAction("apply-radius", (click, session) -> {
            Island island = session.attribute("island");
            RadiusBounds bounds = session.attribute("bounds");
            Integer target = session.attribute("target");
            Boolean canEdit = session.attribute("canEdit");
            Boolean unchanged = session.attribute("unchanged");
            if (island == null || bounds == null || target == null) return;
            Player p = click.player();
            if (!Boolean.TRUE.equals(canEdit)) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            if (Boolean.TRUE.equals(unchanged)) return;
            secondaryMenus.applyRadiusFromUi(p, island, bounds, target);
        });
        menuRegistry.registerAction("custom-radius", (click, session) -> {
            Island island = session.attribute("island");
            RadiusBounds bounds = session.attribute("bounds");
            Integer current = session.attribute("current");
            Boolean canEdit = session.attribute("canEdit");
            if (island == null || bounds == null || current == null) return;
            Player p = click.player();
            if (!Boolean.TRUE.equals(canEdit)) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            openTextInput(p, msg(p, "ui.radius-custom-title"),
                    msg(p, "ui.radius-custom-prompt",
                            Placeholder.unparsed("min", String.valueOf(bounds.min())),
                            Placeholder.unparsed("max", String.valueOf(bounds.max()))),
                    String.valueOf(current), text -> {
                        int parsed;
                        try {
                            parsed = Integer.parseInt(text.trim());
                        } catch (NumberFormatException ex) {
                            provider.messages().send(p, "ui.radius-invalid-number");
                            return;
                        }
                        secondaryMenus.applyRadiusFromUi(p, island, bounds, parsed);
                    });
        });
        menuRegistry.registerAction("confirm-yes", (click, session) -> {
            Runnable onConfirm = session.attribute("onConfirm");
            click.player().closeInventory();
            if (onConfirm != null) onConfirm.run();
        });
        menuRegistry.registerAction("invite-member", (click, session) -> {
            Player p = click.player();
            openTextInput(p, msg(p, "ui.invite-title"), msg(p, "ui.invite-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand("is invite " + target.trim());
            });
        });
        menuRegistry.registerAction("switch-permission-role", (click, session) -> {
            Island island = session.attribute("island");
            List<IslandRole> roles = session.attribute("roles");
            IslandRole selectedRole = session.attribute("selectedRole");
            if (island == null || roles == null || roles.isEmpty()) return;
            Player p = click.player();
            if (selectedRole == null) {
                openPermissionsMenu(p, island, roles.getFirst().id());
            } else {
                int idx = -1;
                for (int i = 0; i < roles.size(); i++) {
                    if (roles.get(i).id().equals(selectedRole.id())) {
                        idx = i;
                        break;
                    }
                }
                if (idx < 0 || idx + 1 >= roles.size()) {
                    openPermissionsMenu(p, island, null);
                } else {
                    openPermissionsMenu(p, island, roles.get(idx + 1).id());
                }
            }
        });
        menuRegistry.registerAction("add-warp", (click, session) -> {
            Island island = session.attribute("island");
            if (island == null) return;
            Player p = click.player();
            openTextInput(p, msg(p, "ui.warp-create-title"), msg(p, "ui.warp-create-prompt"), "", name -> {
                if (name.isBlank()) return;
                if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                    provider.messages().send(p, "ui.must-stand-inside");
                    return;
                }
                provider.islands().setWarp(island, name.trim(), IslandPoint.of(p.getLocation()), true)
                        .whenComplete((w, err) -> {
                            if (err != null) {
                                p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                            } else {
                                p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                            }
                        });
            });
        });
        menuRegistry.registerAction("open:public-warps", (click, session) -> openWarpsMenu(click.player(), null));
        menuRegistry.registerAction("add-home", (click, session) -> {
            Island island = session.attribute("island");
            if (island == null) return;
            Player p = click.player();
            openTextInput(p, msg(p, "ui.home-create-title"), msg(p, "ui.home-create-prompt"), "", name -> {
                if (name.isBlank()) return;
                if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                    provider.messages().send(p, "ui.must-stand-inside");
                    return;
                }
                provider.islands().setHome(island, name.trim(), IslandPoint.of(p.getLocation()))
                        .whenComplete((v, err) -> {
                            if (err != null) {
                                p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                            } else {
                                p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null);
                            }
                        });
            });
        });
        menuRegistry.registerAction("reset-homes", (click, session) -> {
            Island island = session.attribute("island");
            if (island == null) return;
            Player p = click.player();
            openConfirm(p, msg(p, "ui.confirm-reset-homes-title"), msg(p, "ui.confirm-reset-homes-body"), () ->
                    provider.islands().resetHomesToDefault(island).whenComplete((v, err) ->
                            p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null)));
        });
        menuRegistry.registerAction("add-coop", (click, session) -> {
            Player p = click.player();
            openTextInput(p, msg(p, "ui.coop-add-title"), msg(p, "ui.coop-add-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand("is coop add " + target.trim());
            });
        });
        menuRegistry.registerAction("add-ban", (click, session) -> {
            Player p = click.player();
            openTextInput(p, msg(p, "ui.ban-add-title"), msg(p, "ui.ban-add-prompt"), "", target -> {
                if (!target.isBlank()) p.performCommand("is ban " + target.trim());
            });
        });
        menuRegistry.registerAction("toggle-visitors-lock", (click, session) -> {
            Island island = session.attribute("island");
            Boolean allowVisitors = session.attribute("allowVisitors");
            if (island == null || allowVisitors == null) return;
            Player p = click.player();
            provider.islands().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors).thenRun(() ->
                    p.getScheduler().run(plugin, t -> openVisitorsMenu(p, island), null));
        });
        menuRegistry.registerAction("expel-all-visitors", (click, session) -> {
            Island island = session.attribute("island");
            if (island == null) return;
            Player p = click.player();
            provider.islands().evacuateVisitors(island).thenAccept(count ->
                    p.getScheduler().run(plugin, t -> {
                        provider.messages().send(p, "ui.visitors-expelled-all", Placeholder.unparsed("count", String.valueOf(count)));
                        openVisitorsMenu(p, island);
                    }, null));
        });
    }

    MenuSession sessionFor(@Nullable Island island, @Nullable GameModeAddon gameMode, TagResolver... resolvers) {
        if (island == null && gameMode == null && (resolvers == null || resolvers.length == 0)) {
            return MenuSession.EMPTY;
        }
        java.util.Map<String, Object> attrs = new java.util.HashMap<>();
        if (island != null) attrs.put("island", island);
        if (gameMode != null) attrs.put("gameMode", gameMode);
        return new MenuSession("island", resolvers != null ? resolvers : new TagResolver[0], attrs);
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isDialogSupported() {
        return dialogAdapter != null;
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

    @Nullable MenuSpec menuSpec(String menuId) {
        CompiledMenu compiled = menuRegistry.menu(menuId);
        return compiled != null ? compiled.spec() : null;
    }

    @Nullable MenuIconSpec menuIconSpec(String menuId, char symbol) {
        MenuSpec spec = menuSpec(menuId);
        return spec != null ? spec.icon(symbol) : null;
    }

    @Nullable GuiItemSpec menuItemSpec(String menuId, String key) {
        MenuSpec spec = menuSpec(menuId);
        return (spec != null && key != null && key.length() == 1) ? spec.iconDisplay(key.charAt(0)) : null;
    }

    Component resolveTitle(Player player, String menuId, String langKey, TagResolver... resolvers) {
        MenuSpec spec = menuSpec(menuId);
        String customTitle = spec != null ? spec.customTitle() : null;
        if (customTitle != null) {
            return GuiItems.mm(customTitle, resolvers);
        }
        return msg(player, langKey, resolvers);
    }

    Item declarativeButton(
            String menuId,
            char symbol,
            Material fallbackIcon,
            Component fallbackName,
            List<Component> fallbackLore,
            boolean fallbackGlow,
            MenuSession session,
            TagResolver... resolvers
    ) {
        MenuIconSpec iconSpec = menuIconSpec(menuId, symbol);
        GuiItemSpec cfg = iconSpec != null ? iconSpec.display() : null;
        return Item.builder()
                .setItemProviderConstant(GuiItems.fromSpec(cfg, fallbackIcon, fallbackName, fallbackLore, fallbackGlow, null, resolvers))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> MenuAction.executeIconActions(iconSpec, click, session, menuRegistry))
                .build();
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        MenuSpec mainMenu = menuSpec("main");
        PlayerProfile profile = provider.players().getOrDefault(player.getUniqueId());
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());
        String description = island.identity().description() != null && !island.identity().description().isBlank()
                ? island.identity().description()
                : "-";

        java.util.Map<String, Object> mainAttrs = new java.util.HashMap<>();
        mainAttrs.put("island", island);
        if (gameMode != null) mainAttrs.put("gameMode", gameMode);
        mainAttrs.put("displayName", displayName);
        mainAttrs.put("description", description);
        MenuSession session = new MenuSession("island", new TagResolver[]{Placeholder.unparsed("island", displayName)}, mainAttrs);

        Item border = Item.simple(GuiItems.fromSpec(menuItemSpec("main", "#"),
                DEFAULT_SECONDARY_FILLER, Component.text(" "), List.of(), false, null));
        Item homeBtn = declarativeButton("main", 'H', Material.OAK_DOOR, msg(player, "ui.btn-home"),
                List.of(msg(player, "ui.lore-home"), msg(player, "ui.lore-home-actions")), false, session);
        Item membersBtn = declarativeButton("main", 'M', Material.PLAYER_HEAD, msg(player, "ui.btn-members"),
                List.of(GuiItems.plain(String.valueOf(island.membership().members().size() + 1), NamedTextColor.AQUA)), false, session);
        Item permsBtn = declarativeButton("main", 'P', Material.SHIELD, msg(player, "ui.btn-permissions"),
                List.of(msg(player, "ui.lore-permissions")), false, session);
        Item settingsBtn = declarativeButton("main", 'S', Material.COMPARATOR, msg(player, "ui.btn-settings"),
                List.of(msg(player, "ui.lore-settings")), false, session);
        Item warpsBtn = declarativeButton("main", 'W', Material.ENDER_PEARL, msg(player, "ui.btn-warps"),
                List.of(GuiItems.plain(String.valueOf(provider.islands().getWarps(island).size()), NamedTextColor.LIGHT_PURPLE)), false, session);
        Item borderBtn = declarativeButton("main", 'B', Material.BEACON, msg(player, "ui.btn-border"),
                List.of(GuiItems.plain(profile.effectiveBorderColor().name(), NamedTextColor.AQUA)), false, session);
        Item biomeBtn = declarativeButton("main", 'G', Material.GRASS_BLOCK, msg(player, "ui.btn-biome"),
                List.of(msg(player, "ui.lore-biome")), false, session);
        long activeCoops = island.membership().coops().stream()
                .filter(c -> !c.isExpired(Instant.now())).count();
        Item coopsBtn = declarativeButton("main", 'O', Material.CLOCK, msg(player, "ui.btn-coops"),
                List.of(GuiItems.plain(String.valueOf(activeCoops), NamedTextColor.GREEN), msg(player, "ui.lore-coops")), false, session);
        Item visitorsBtn = declarativeButton("main", 'V', Material.COMPASS, msg(player, "ui.btn-visitors"),
                List.of(msg(player, "ui.lore-visitors")), false, session);
        Item bansBtn = declarativeButton("main", 'X', Material.IRON_BARS, msg(player, "ui.btn-bans"),
                List.of(GuiItems.plain(String.valueOf(island.membership().banned().size()), NamedTextColor.RED)), false, session);
        boolean flyOn = profile.flyEnabled();
        Item flyBtn = declarativeButton("main", 'F', flyOn ? Material.FEATHER : Material.GRAY_DYE,
                msg(player, "ui.btn-fly"), List.of(msg(player, flyOn ? "ui.state-enabled" : "ui.state-disabled")), flyOn, session);
        Item renameBtn = declarativeButton("main", 'N', Material.NAME_TAG, msg(player, "ui.btn-rename"),
                List.of(GuiItems.plain(displayName, NamedTextColor.GOLD),
                        GuiItems.plain(description, NamedTextColor.GRAY),
                        msg(player, "ui.lore-rename-desc")), false, session);
        Item templatesBtn = declarativeButton("main", 'T', Material.BOOKSHELF, msg(player, "ui.btn-templates"),
                List.of(msg(player, "ui.lore-templates")), false, session);
        int curRadius = island.geometry().protectionRadius();
        int maxRadius = island.geometry().maxRadius();
        Item radiusBtn = declarativeButton("main", 'D', Material.PISTON, msg(player, "ui.btn-radius"),
                List.of(msg(player, "ui.lore-radius",
                        Placeholder.unparsed("radius", String.valueOf(curRadius)),
                        Placeholder.unparsed("max_radius", String.valueOf(maxRadius)),
                        Placeholder.unparsed("diameter", String.valueOf(curRadius * 2 + 1)))), false, session);
        Item resetBtn = declarativeButton("main", 'R', Material.TNT, msg(player, "ui.btn-reset"),
                List.of(msg(player, "ui.lore-reset")), false, session);
        Item closeBtn = declarativeButton("main", 'C', Material.BARRIER, msg(player, "ui.btn-close"),
                List.of(), false, session);

        String[] layout = mainMenu != null ? mainMenu.sanitizedLayout(DEFAULT_MAIN_LAYOUT) : DEFAULT_MAIN_LAYOUT.toArray(String[]::new);
        Pane.Builder<NormalPane, ?> paneBuilder = Pane.builder(sharedCache.structure(layout))
                .addIngredient('#', border)
                .addIngredient('H', homeBtn)
                .addIngredient('M', membersBtn)
                .addIngredient('P', permsBtn)
                .addIngredient('S', settingsBtn)
                .addIngredient('W', warpsBtn)
                .addIngredient('B', borderBtn)
                .addIngredient('G', biomeBtn)
                .addIngredient('O', coopsBtn)
                .addIngredient('V', visitorsBtn)
                .addIngredient('X', bansBtn)
                .addIngredient('F', flyBtn)
                .addIngredient('N', renameBtn)
                .addIngredient('T', templatesBtn)
                .addIngredient('D', radiusBtn)
                .addIngredient('R', resetBtn)
                .addIngredient('C', closeBtn);
        if (mainMenu != null ? mainMenu.hasSymbol('=') : DEFAULT_MAIN_LAYOUT.stream().anyMatch(r -> r.indexOf('=') >= 0)) {
            paneBuilder.addIngredient('=', Item.simple(GuiItems.fromSpec(menuItemSpec("main", "="),
                    DEFAULT_SECONDARY_FILLER, Component.text(" "), List.of(), false, null)));
        }
        if (mainMenu != null ? mainMenu.hasSymbol('.') : DEFAULT_MAIN_LAYOUT.stream().anyMatch(r -> r.indexOf('.') >= 0)) {
            paneBuilder.addIngredient('.', border);
        }

        MenuAction.populateExtraIcons(
                paneBuilder, mainMenu,
                Set.of('#', 'H', 'M', 'P', 'S', 'W', 'B', 'G', 'O', 'V', 'X', 'F', 'N', 'T', 'D', 'R', 'C', '=', '.'),
                session, menuRegistry
        );
        Window.Builder<?, ?> windowBuilder = Window.builder(paneBuilder.build())
                .setTitle(resolveTitle(player, "main", "ui.main-title", Placeholder.unparsed("island", displayName)))
                .setData(session);
        MenuAction.applyWindowEvents(windowBuilder, mainMenu, player, session, menuRegistry);
        windowBuilder.open(player);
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

    @Override
    public void openCreateMenu(Player player, GameModeAddon gameMode) {
        CoreConfig.BlueprintSection bpCfg = blueprintConfig.get();
        Collection<BlueprintBundle> rawBundles = provider.blueprints().listBundles(gameMode.gameModeId());
        List<Item> entries = new ArrayList<>();
        if (!rawBundles.isEmpty()) {
            List<BlueprintBundle> bundles = new ArrayList<>(rawBundles);
            bundles.sort(Comparator.comparingInt((BlueprintBundle b) -> b.slot() >= 0 ? b.slot() : Integer.MAX_VALUE)
                    .thenComparing(BlueprintBundle::id));
            MenuIconSpec createIconSpec = menuIconSpec("create", '.');
            GuiItemSpec entryCfg = createIconSpec != null ? createIconSpec.display() : null;
            for (BlueprintBundle bundle : bundles) {
                Material icon = resolveMaterial(bundle.icon(), Material.GRASS_BLOCK);
                Component title = GuiItems.mm(bundle.displayName());
                List<Component> lore = buildBundleLore(player, gameMode, bundle, bpCfg, true);
                MenuSession entrySession = new MenuSession("create", new TagResolver[0], Map.of(
                        "gameMode", gameMode,
                        "bundle", bundle,
                        "bundleId", bundle.id()
                ));
                entries.add(Item.builder()
                        .setItemProviderConstant(GuiItems.fromSpecWithFallbackIcon(
                                entryCfg, bundle.icon(), icon, title, lore, "default".equalsIgnoreCase(bundle.id()), null))
                        .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                        .addClickHandler(click -> MenuAction.executeIconActions(createIconSpec, click, entrySession, menuRegistry))
                        .build());
            }
        } else {
            MenuIconSpec createIconSpec = menuIconSpec("create", '.');
            GuiItemSpec entryCfg = createIconSpec != null ? createIconSpec.display() : null;
            Map<String, Path> schematics = gameMode.availableSchematics();
            if (schematics.isEmpty()) {
                MenuSession entrySession = new MenuSession("create", new TagResolver[0], Map.of("bundleId", ""));
                entries.add(Item.builder()
                        .setItemProviderConstant(GuiItems.fromSpec(entryCfg, Material.GRASS_BLOCK, msg(player, "ui.create-default"), List.of(), true, null))
                        .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                        .addClickHandler(click -> MenuAction.executeIconActions(createIconSpec, click, entrySession, menuRegistry))
                        .build());
            } else {
                for (String key : schematics.keySet()) {
                    MenuSession entrySession = new MenuSession("create", new TagResolver[0], Map.of("bundleId", key));
                    entries.add(Item.builder()
                            .setItemProviderConstant(GuiItems.fromSpec(entryCfg, Material.GRASS_BLOCK,
                                    GuiItems.plain(key, NamedTextColor.GREEN),
                                    List.of(msg(player, "ui.lore-click-create")),
                                    key.equalsIgnoreCase("default"), null))
                            .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                            .addClickHandler(click -> MenuAction.executeIconActions(createIconSpec, click, entrySession, menuRegistry))
                            .build());
                }
            }
        }
        PaginatedMenuBuilder.openMenu(player, "create", resolveTitle(player, "create", "ui.create-title"), entries, null, null, null, menuRegistry, MenuSession.EMPTY, msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
    }

    @Override
    public void openResetMenu(Player player, Island island, GameModeAddon gameMode) {
        CoreConfig.BlueprintSection bpCfg = blueprintConfig.get();
        Collection<BlueprintBundle> rawBundles = gameMode.supportsBlueprints()
                ? provider.blueprints().listBundles(gameMode.gameModeId())
                : List.of();
        if (rawBundles.size() <= 1) {
            openConfirm(player, msg(player, "ui.confirm-reset-title"), msg(player, "ui.confirm-reset-body"), () -> {
                player.closeInventory();
                player.performCommand("is reset confirm");
            });
            return;
        }
        List<BlueprintBundle> bundles = new ArrayList<>(rawBundles);
        bundles.sort(Comparator.comparingInt((BlueprintBundle b) -> b.slot() >= 0 ? b.slot() : Integer.MAX_VALUE)
                .thenComparing(BlueprintBundle::id));
        MenuIconSpec resetIconSpec = menuIconSpec("reset", '.');
        GuiItemSpec entryCfg = resetIconSpec != null ? resetIconSpec.display() : null;
        List<Item> entries = new ArrayList<>(bundles.size());
        for (BlueprintBundle bundle : bundles) {
            Material fallback = resolveMaterial(bundle.icon(), Material.GRASS_BLOCK);
            Component title = GuiItems.mm(bundle.displayName());
            List<Component> lore = buildBundleLore(player, gameMode, bundle, bpCfg, false);
            MenuSession entrySession = new MenuSession("reset", new TagResolver[0], Map.of(
                    "gameMode", gameMode,
                    "bundle", bundle,
                    "bundleId", bundle.id()
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpecWithFallbackIcon(
                            entryCfg, bundle.icon(), fallback, title, lore, "default".equalsIgnoreCase(bundle.id()), null))
                    .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(resetIconSpec, click, entrySession, menuRegistry))
                    .build());
        }
        PaginatedMenuBuilder.openMenu(player, "reset", resolveTitle(player, "reset", "ui.reset-title"), entries, null, null,
                () -> openMainPanel(player, island, gameMode), menuRegistry, MenuSession.EMPTY, msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
    }

    private List<Component> buildBundleLore(
            Player player,
            GameModeAddon gameMode,
            BlueprintBundle bundle,
            CoreConfig.BlueprintSection cfg,
            boolean forCreate
    ) {
        List<Component> lore = new ArrayList<>();
        for (String line : bundle.description()) {
            lore.add(GuiItems.mm(line));
        }
        if (bundle.initialRadius() > 0 || bundle.maxRadius() > 0) {
            int dispInit = bundle.initialRadius() > 0 ? bundle.initialRadius() : gameMode.defaultProtectionRadius();
            int dispMax = bundle.maxRadius() > 0 ? bundle.maxRadius() : gameMode.maxProtectionRadius();
            lore.add(msg(player, "ui.lore-blueprint-radius",
                    Placeholder.unparsed("initial", String.valueOf(dispInit)),
                    Placeholder.unparsed("max", String.valueOf(dispMax))));
        }
        if (cfg.showBlueprintCostInLore() && bundle.cost() > 0.0) {
            String formattedCost = provider.economy().isAvailable()
                    ? provider.economy().format(bundle.cost())
                    : String.format(Locale.ROOT, "%.2f", bundle.cost());
            lore.add(msg(player, "ui.lore-blueprint-cost", Placeholder.unparsed("cost", formattedCost)));
        }
        boolean hasPerm = !bundle.requirePermission()
                || player.hasPermission("aethersky.admin.bypass")
                || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
        if (!hasPerm) {
            lore.add(msg(player, "ui.lore-blueprint-no-perm"));
        }
        lore.add(msg(player, forCreate ? "ui.lore-click-create" : "ui.lore-click-reset"));
        if (cfg.showBlueprintPreviewHint() && bundle.previewEnabled() && hasPerm) {
            lore.add(msg(player, "ui.lore-right-preview"));
        }
        return lore;
    }

    private void handlePreviewResult(Player p, BlueprintBundle bundle, GameModeAddon gameMode, PreviewResult res) {
        if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
            return;
        }
        p.getScheduler().run(plugin, t -> {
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

    private static Material resolveMaterial(@Nullable String name, Material fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        Material matched = Material.matchMaterial(name.trim());
        return matched != null ? matched : fallback;
    }

    @Override
    public void openMembersMenu(Player player, Island island) {
        boolean canInvite = canManage(player, island, BuiltInPermissions.INVITE_MEMBER);
        boolean canKick = canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        boolean canRoles = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);

        List<Item> entries = new ArrayList<>();
        String ownerName = provider.players().resolveName(island.owner());
        entries.add(Item.simple(GuiItems.fromSpec(
                menuItemSpec("members", "."),
                Material.PLAYER_HEAD,
                GuiItems.plain(ownerName, NamedTextColor.GOLD),
                List.of(msg(player, "ui.role-owner")),
                false,
                Bukkit.getOfflinePlayer(island.owner()),
                Placeholder.unparsed("player", ownerName),
                Placeholder.unparsed("role", "OWNER")
        )));

        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

        MenuIconSpec memberIconSpec = menuIconSpec("members", '.');
        GuiItemSpec memberCfg = memberIconSpec != null ? memberIconSpec.display() : null;
        for (IslandMember member : island.membership().members()) {
            String mName = provider.players().resolveName(member.playerId());
            String roleName = member.roleId() != null
                    ? island.membership().role(member.roleId()).map(IslandRole::name).orElse("none")
                    : "none";
            List<Component> lore = new ArrayList<>();
            lore.add(msg(player, "ui.member-role", Placeholder.unparsed("role", roleName)));
            if (canRoles && !roles.isEmpty()) {
                lore.add(msg(player, "ui.lore-left-cycle-role"));
            }
            if (canKick) {
                lore.add(msg(player, "ui.lore-shift-kick"));
            }
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("player", mName),
                    Placeholder.unparsed("player_head", mName),
                    Placeholder.unparsed("role", roleName)
            };
            MenuSession entrySession = new MenuSession("member", resolvers, Map.of(
                    "island", island,
                    "member", member,
                    "memberName", mName,
                    "roles", roles,
                    "canRoles", canRoles,
                    "canKick", canKick
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(
                            memberCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(mName, NamedTextColor.AQUA), lore,
                            false, Bukkit.getOfflinePlayer(member.playerId()), resolvers))
                    .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(memberIconSpec, click, entrySession, menuRegistry))
                    .build());
        }

        Item inviteBtn = canInvite ? declarativeButton("members", 'L', Material.WRITABLE_BOOK, msg(player, "ui.btn-invite"),
                List.of(msg(player, "ui.lore-invite")), true, sessionFor(island, null))
                : null;

        PaginatedMenuBuilder.openMenu(player, "members", resolveTitle(player, "members", "ui.members-title"), entries, inviteBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)), menuRegistry, MenuSession.EMPTY, msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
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

    @Override
    public void openPermissionsMenu(Player player, Island island, @Nullable UUID roleId) {
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);
        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());
        IslandRole selectedRole = roleId != null ? island.membership().role(roleId).orElse(null) : null;

        MenuIconSpec permIconSpec = menuIconSpec("permissions", '.');
        GuiItemSpec permCfg = permIconSpec != null ? permIconSpec.display() : null;
        List<Item> entries = new ArrayList<>();
        for (IslandPermission perm : provider.permissions().allPermissions()) {
            TriState cur = selectedRole == null
                    ? island.permissions().getGuestPermission(perm)
                    : island.permissions().getRolePermission(selectedRole.id(), perm);
            Material icon = switch (cur) {
                case ALLOW -> Material.LIME_DYE;
                case DENY -> Material.RED_DYE;
                case INHERIT -> Material.GRAY_DYE;
            };
            Locale loc = locale(player);
            String flagKey = "permissions." + perm.key().value();
            Component name = provider.messages().hasKey(loc, flagKey)
                    ? provider.messages().render(loc, flagKey)
                    : GuiItems.plain(perm.key().value(), NamedTextColor.WHITE);
            List<Component> lore = List.of(
                    msg(player, "ui.flag-state", Placeholder.unparsed("state", cur.name())),
                    canEdit ? msg(player, "ui.lore-click-toggle") : msg(player, "ui.lore-read-only")
            );
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("status_material", icon.name()),
                    Placeholder.component("permission", name),
                    Placeholder.unparsed("state", cur.name()),
                    Placeholder.component("description", lore.getFirst())
            };
            java.util.Map<String, Object> attrs = new java.util.HashMap<>();
            attrs.put("island", island);
            attrs.put("permission", perm);
            if (selectedRole != null) attrs.put("selectedRole", selectedRole);
            attrs.put("current", cur);
            attrs.put("canEdit", canEdit);
            MenuSession entrySession = new MenuSession("permission", resolvers, attrs);
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(permCfg, icon, name, lore, cur == TriState.ALLOW, null, resolvers))
                    .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(permIconSpec, click, entrySession, menuRegistry))
                    .build());
        }

        // Top-left switches between Guest and island roles
        java.util.Map<String, Object> switchAttrs = new java.util.HashMap<>();
        switchAttrs.put("island", island);
        switchAttrs.put("roles", roles);
        if (selectedRole != null) switchAttrs.put("selectedRole", selectedRole);
        MenuSession switchSession = new MenuSession("permissions", new TagResolver[0], switchAttrs);
        Item switchRoleBtn = declarativeButton(
                "permissions",
                'L',
                Material.BOOK,
                msg(player, "ui.btn-switch-role", Placeholder.unparsed("role", selectedRole == null ? "guest" : selectedRole.name())),
                List.of(msg(player, "ui.lore-switch-role")),
                true,
                switchSession
        );

        String roleLabel = selectedRole == null ? "guest" : selectedRole.name();
        PaginatedMenuBuilder.openMenu(player, "permissions", resolveTitle(player, "permissions", "ui.permissions-title", Placeholder.unparsed("role", roleLabel)),
                entries, switchRoleBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)), menuRegistry, MenuSession.EMPTY, msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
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
        GuiPrompts.openTextInput(
                plugin,
                dialogAdapter,
                chatPrompts,
                pref != UiPreference.CHEST,
                player,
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
