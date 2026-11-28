package com.aether.sky.ui;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.ui.DialogAdapter;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.momirealms.sparrow.ui.SparrowUI;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Unified {@link UiService} built on {@link SparrowUI} chest GUIs and optional Paper 1.21.8+ native Dialogs.
 */
public final class SparrowUiService implements UiService, Listener {

    private static final String DIALOG_CLASS = "io.papermc.paper.dialog.Dialog";
    private static final String DIALOG_BACKEND_CLASS = "com.aether.sky.ui.dialog.PaperDialogBackend";

    private static final List<Biome> CURATED_BIOMES = List.of(
            Biome.PLAINS, Biome.FOREST, Biome.TAIGA, Biome.JUNGLE,
            Biome.SAVANNA, Biome.DESERT, Biome.SNOWY_PLAINS, Biome.SWAMP,
            Biome.MUSHROOM_FIELDS, Biome.CHERRY_GROVE, Biome.MEADOW, Biome.BEACH,
            Biome.RIVER, Biome.DEEP_OCEAN, Biome.NETHER_WASTES, Biome.THE_END
    );

    private final Plugin plugin;
    private final AetherSkyProvider provider;
    private final @Nullable DialogAdapter dialogAdapter;
    private final Map<UUID, Consumer<String>> chatPrompts = new ConcurrentHashMap<>();

    private SparrowUiService(Plugin plugin, AetherSkyProvider provider, @Nullable DialogAdapter dialogAdapter) {
        this.plugin = plugin;
        this.provider = provider;
        this.dialogAdapter = dialogAdapter;
    }

    public static SparrowUiService initialize(Plugin plugin, AetherSkyProvider provider) {
        SparrowUI.getInstance().setUp(plugin);
        DialogAdapter adapter = loadDialogBackend(plugin);
        SparrowUiService service = new SparrowUiService(plugin, provider, adapter);
        Bukkit.getPluginManager().registerEvents(service, plugin);
        return service;
    }

    private static @Nullable DialogAdapter loadDialogBackend(Plugin plugin) {
        try {
            Class.forName(DIALOG_CLASS);
            Class<?> impl = Class.forName(DIALOG_BACKEND_CLASS);
            return (DialogAdapter) impl.getDeclaredConstructor().newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isDialogSupported() {
        return dialogAdapter != null;
    }

    private Locale locale(Player player) {
        String custom = provider.players().getOrDefault(player.getUniqueId()).preferredLocale();
        if (custom != null && !custom.isBlank()) {
            Locale parsed = Locale.forLanguageTag(custom.replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return player.locale();
    }

    private Component msg(Player player, String key, TagResolver... placeholders) {
        return provider.messages().render(locale(player), key, placeholders);
    }

    private boolean canManage(Player player, Island island, IslandPermission perm) {
        return island.owner().equals(player.getUniqueId())
                || provider.isBypassing(player)
                || island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.ADMIN_OVERRIDE)
                || island.permissions().hasPermission(player.getUniqueId(), perm);
    }

    private GameModeAddon resolveGameMode(Island island) {
        return provider.addons().getGameMode(island.gameModeId())
                .orElseGet(() -> provider.addons().gameModes().iterator().next());
    }

    private static Item actionButton(Material icon, Component name, List<Component> lore, boolean glow, Consumer<Player> action) {
        return Item.builder()
                .setItemProviderConstant(UiItems.button(icon, name, lore, glow))
                .addClickHandler(click -> action.accept(click.player()))
                .build();
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        PlayerProfile profile = provider.players().getOrDefault(player.getUniqueId());
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());

        Item border = Item.simple(UiItems.filler(Material.BLACK_STAINED_GLASS_PANE));
        Item homeBtn = actionButton(Material.OAK_DOOR, msg(player, "ui.btn-home"),
                List.of(msg(player, "ui.lore-home")), false, p -> {
                    p.closeInventory();
                    provider.teleports().teleportWithWarmup(p, () -> provider.teleports().teleportToIsland(p, island, "default"));
                });
        Item membersBtn = actionButton(Material.PLAYER_HEAD, msg(player, "ui.btn-members"),
                List.of(UiItems.plain(String.valueOf(island.membership().members().size() + 1), NamedTextColor.AQUA)),
                false, p -> openMembersMenu(p, island));
        Item permsBtn = actionButton(Material.SHIELD, msg(player, "ui.btn-permissions"),
                List.of(msg(player, "ui.lore-permissions")), false, p -> openPermissionsMenu(p, island, null));
        Item settingsBtn = actionButton(Material.COMPARATOR, msg(player, "ui.btn-settings"),
                List.of(msg(player, "ui.lore-settings")), false, p -> openSettingsMenu(p, island));
        Item warpsBtn = actionButton(Material.ENDER_PEARL, msg(player, "ui.btn-warps"),
                List.of(UiItems.plain(String.valueOf(provider.islands().getWarps(island).size()), NamedTextColor.LIGHT_PURPLE)),
                false, p -> openWarpsMenu(p, island));
        Item borderBtn = actionButton(Material.LIGHT_BLUE_STAINED_GLASS_PANE, msg(player, "ui.btn-border"),
                List.of(UiItems.plain(profile.effectiveBorderColor().name(), NamedTextColor.AQUA)),
                false, p -> openBorderMenu(p, island));
        Item biomeBtn = actionButton(Material.GRASS_BLOCK, msg(player, "ui.btn-biome"),
                List.of(msg(player, "ui.lore-biome")), false, p -> openBiomeMenu(p, island));
        Item visitorsBtn = actionButton(Material.COMPASS, msg(player, "ui.btn-visitors"),
                List.of(msg(player, "ui.lore-visitors")), false, p -> openVisitorsMenu(p, island));
        Item bansBtn = actionButton(Material.IRON_BARS, msg(player, "ui.btn-bans"),
                List.of(UiItems.plain(String.valueOf(island.membership().banned().size()), NamedTextColor.RED)),
                false, p -> openBansMenu(p, island));

        boolean flyOn = profile.flyEnabled();
        Item flyBtn = actionButton(flyOn ? Material.FEATHER : Material.GRAY_DYE, msg(player, "ui.btn-fly"),
                List.of(msg(player, flyOn ? "ui.state-enabled" : "ui.state-disabled")), flyOn, p -> {
                    boolean next = !provider.players().getOrDefault(p.getUniqueId()).flyEnabled();
                    provider.players().updateFly(p.getUniqueId(), next).thenRun(() ->
                            p.getScheduler().run(plugin, t -> {
                                p.performCommand("is fly " + (next ? "on" : "off"));
                                openMainPanel(p, island, gameMode);
                            }, null));
                });

        Item renameBtn = actionButton(Material.NAME_TAG, msg(player, "ui.btn-rename"),
                List.of(UiItems.plain(displayName, NamedTextColor.GOLD)), false, p -> {
                    if (!canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                        provider.messages().send(p, "addon.error-no-perm");
                        return;
                    }
                    openTextInput(p, msg(p, "ui.rename-title"), msg(p, "ui.rename-prompt"), displayName, text -> {
                        if (!text.isBlank()) {
                            provider.islands().setName(island, text).thenRun(() ->
                                    p.getScheduler().run(plugin, t -> openMainPanel(p, island, gameMode), null));
                        }
                    });
                });

        Item resetBtn = actionButton(Material.TNT, msg(player, "ui.btn-reset"),
                List.of(msg(player, "ui.lore-reset")), false, p -> {
                    if (!island.owner().equals(p.getUniqueId()) && !provider.isBypassing(p)) {
                        provider.messages().send(p, "addon.error-owner-only");
                        return;
                    }
                    openConfirm(p, msg(p, "ui.confirm-reset-title"), msg(p, "ui.confirm-reset-body"), () -> {
                        p.closeInventory();
                        p.performCommand("is reset");
                    });
                });

        Item closeBtn = actionButton(Material.BARRIER, UiItems.plain("Close", NamedTextColor.RED),
                List.of(), false, Player::closeInventory);

        NormalPane pane = Pane.builder(
                        "#########",
                        "#H.M.P.S#",
                        "#.W.B.G.#",
                        "#V.X.F.N#",
                        "#...R...#",
                        "####C####"
                )
                .addIngredient('#', border)
                .addIngredient('H', homeBtn)
                .addIngredient('M', membersBtn)
                .addIngredient('P', permsBtn)
                .addIngredient('S', settingsBtn)
                .addIngredient('W', warpsBtn)
                .addIngredient('B', borderBtn)
                .addIngredient('G', biomeBtn)
                .addIngredient('V', visitorsBtn)
                .addIngredient('X', bansBtn)
                .addIngredient('F', flyBtn)
                .addIngredient('N', renameBtn)
                .addIngredient('R', resetBtn)
                .addIngredient('C', closeBtn)
                .build();

        Window.builder(pane)
                .setTitle(msg(player, "ui.main-title", Placeholder.unparsed("island", displayName)))
                .open(player);
    }

    @Override
    public void openCreateMenu(Player player, GameModeAddon gameMode) {
        Map<String, java.nio.file.Path> schematics = gameMode.availableSchematics();
        List<Item> entries = new ArrayList<>();
        if (schematics.isEmpty()) {
            entries.add(actionButton(Material.GRASS_BLOCK, msg(player, "ui.create-default"), List.of(), true, p -> {
                p.closeInventory();
                p.performCommand("is create");
            }));
        } else {
            for (String key : schematics.keySet()) {
                entries.add(actionButton(Material.GRASS_BLOCK,
                        UiItems.plain(key, NamedTextColor.GREEN),
                        List.of(msg(player, "ui.lore-click-create")),
                        key.equalsIgnoreCase("default"),
                        p -> {
                            p.closeInventory();
                            p.performCommand("is create " + key);
                        }));
            }
        }
        PaginatedMenuBuilder.open(player, msg(player, "ui.create-title"), entries, null, null, null);
    }

    @Override
    public void openMembersMenu(Player player, Island island) {
        boolean canInvite = canManage(player, island, BuiltInPermissions.INVITE_MEMBER);
        boolean canKick = canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        boolean canRoles = canManage(player, island, BuiltInPermissions.MANAGE_ROLES);

        List<Item> entries = new ArrayList<>();
        String ownerName = provider.players().resolveName(island.owner());
        entries.add(Item.simple(UiItems.playerHead(
                island.owner(),
                UiItems.plain(ownerName, NamedTextColor.GOLD),
                List.of(msg(player, "ui.role-owner"))
        )));

        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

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
            ItemStackHolder holder = new ItemStackHolder(member, mName, lore);
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.playerHead(member.playerId(), UiItems.plain(holder.name, NamedTextColor.AQUA), holder.lore))
                    .addClickHandler(click -> {
                        Player actor = click.player();
                        if (click.clickType().isShiftClick() && canKick) {
                            openConfirm(actor, msg(actor, "ui.confirm-kick-title"),
                                    msg(actor, "ui.confirm-kick-body", Placeholder.unparsed("player", mName)), () ->
                                            provider.islands().removeMember(island, member.playerId(), true).thenRun(() ->
                                                    actor.getScheduler().run(plugin, t -> openMembersMenu(actor, island), null)));
                            return;
                        }
                        if (canRoles && !roles.isEmpty()) {
                            UUID nextRole = cycleRole(roles, member.roleId());
                            provider.islands().assignRole(island, member.playerId(), nextRole).thenRun(() ->
                                    actor.getScheduler().run(plugin, t -> openMembersMenu(actor, island), null));
                        }
                    })
                    .build());
        }

        Item inviteBtn = canInvite ? actionButton(Material.WRITABLE_BOOK, msg(player, "ui.btn-invite"),
                List.of(msg(player, "ui.lore-invite")), true, p ->
                        openTextInput(p, msg(p, "ui.invite-title"), msg(p, "ui.invite-prompt"), "", target -> {
                            if (!target.isBlank()) {
                                p.performCommand("is invite " + target.trim());
                            }
                        }))
                : null;

        PaginatedMenuBuilder.open(player, msg(player, "ui.members-title"), entries, inviteBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    private record ItemStackHolder(IslandMember member, String name, List<Component> lore) {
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
                    : UiItems.plain(perm.key().value(), NamedTextColor.WHITE);
            List<Component> lore = List.of(
                    msg(player, "ui.flag-state", Placeholder.unparsed("state", cur.name())),
                    canEdit ? msg(player, "ui.lore-click-toggle") : msg(player, "ui.lore-read-only")
            );
            entries.add(actionButton(icon, name, lore, cur == TriState.ALLOW, p -> {
                if (!canEdit) {
                    return;
                }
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
            }));
        }

        // Top-left switches between Guest and island roles
        Item switchRoleBtn = actionButton(
                Material.BOOK,
                msg(player, "ui.btn-switch-role", Placeholder.unparsed("role", selectedRole == null ? "guest" : selectedRole.name())),
                List.of(msg(player, "ui.lore-switch-role")),
                true,
                p -> {
                    if (roles.isEmpty()) {
                        return;
                    }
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
                        UUID nextId = (idx >= 0 && idx + 1 < roles.size()) ? roles.get(idx + 1).id() : null;
                        openPermissionsMenu(p, island, nextId);
                    }
                }
        );

        String roleLabel = selectedRole == null ? "guest" : selectedRole.name();
        PaginatedMenuBuilder.open(player,
                msg(player, "ui.permissions-title", Placeholder.unparsed("role", roleLabel)),
                entries, switchRoleBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openSettingsMenu(Player player, Island island) {
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Item> entries = new ArrayList<>();
        for (IslandSetting setting : provider.permissions().allSettings()) {
            boolean cur = island.permissions().getSetting(setting);
            Locale loc = locale(player);
            String flagKey = "settings." + setting.key().value();
            Component name = provider.messages().hasKey(loc, flagKey)
                    ? provider.messages().render(loc, flagKey)
                    : UiItems.plain(setting.key().value(), NamedTextColor.WHITE);
            List<Component> lore = List.of(
                    msg(player, cur ? "ui.state-enabled" : "ui.state-disabled"),
                    canEdit ? msg(player, "ui.lore-click-toggle") : msg(player, "ui.lore-read-only")
            );
            entries.add(actionButton(cur ? Material.LIME_CONCRETE : Material.RED_CONCRETE, name, lore, cur, p -> {
                if (!canEdit) {
                    return;
                }
                provider.islands().setSetting(island, setting, !cur).thenRun(() ->
                        p.getScheduler().run(plugin, t -> openSettingsMenu(p, island), null));
            }));
        }
        PaginatedMenuBuilder.open(player, msg(player, "ui.settings-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openWarpsMenu(Player player, @Nullable Island island) {
        List<IslandWarp> list = new ArrayList<>(
                island != null ? provider.islands().getWarps(island) : provider.islands().allPublicWarps()
        );
        list.sort(Comparator.comparing(IslandWarp::name, String.CASE_INSENSITIVE_ORDER));
        List<Item> entries = new ArrayList<>(list.size());
        for (IslandWarp warp : list) {
            String ownerName = provider.spatial().getIslandById(warp.islandId())
                    .map(isl -> provider.players().resolveName(isl.owner()))
                    .orElse("Unknown");
            entries.add(actionButton(
                    warp.isPublic() ? Material.ENDER_EYE : Material.ENDER_PEARL,
                    UiItems.plain(warp.name(), NamedTextColor.LIGHT_PURPLE),
                    List.of(
                            UiItems.plain(ownerName, NamedTextColor.GRAY),
                            msg(player, warp.isPublic() ? "ui.warp-public" : "ui.warp-private")
                    ),
                    warp.isPublic(),
                    p -> {
                        p.closeInventory();
                        provider.teleports().teleportWithWarmup(p,
                                () -> provider.teleports().teleportSafe(p, warp.location()));
                    }
            ));
        }
        Item addWarpBtn = (island != null && canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS))
                ? actionButton(Material.ANVIL, msg(player, "ui.btn-add-warp"),
                        List.of(msg(player, "ui.lore-add-warp")), true, p ->
                                openTextInput(p, msg(p, "ui.warp-create-title"), msg(p, "ui.warp-create-prompt"), "", name -> {
                                    if (!name.isBlank()) {
                                        IslandPoint here = IslandPoint.of(p.getLocation());
                                        provider.islands().setWarp(island, name.trim(), here, true).thenRun(() ->
                                                p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null));
                                    }
                                }))
                : null;
        Item switchGlobalBtn = island != null
                ? actionButton(Material.COMPASS, msg(player, "ui.btn-public-warps"),
                        List.of(), false, p -> openWarpsMenu(p, null))
                : null;

        PaginatedMenuBuilder.open(player,
                msg(player, island != null ? "ui.warps-title" : "ui.public-warps-title"),
                entries, addWarpBtn, switchGlobalBtn,
                island != null ? () -> openMainPanel(player, island, resolveGameMode(island)) : null);
    }

    @Override
    public void openBorderMenu(Player player, Island island) {
        PlayerProfile cur = provider.players().getOrDefault(player.getUniqueId());
        Item filler = Item.simple(UiItems.filler(Material.GRAY_STAINED_GLASS_PANE));

        Item blueBtn = borderColorButton(player, island, BorderColor.BLUE, Material.BLUE_STAINED_GLASS, cur);
        Item greenBtn = borderColorButton(player, island, BorderColor.GREEN, Material.GREEN_STAINED_GLASS, cur);
        Item redBtn = borderColorButton(player, island, BorderColor.RED, Material.RED_STAINED_GLASS, cur);
        Item offBtn = borderColorButton(player, island, BorderColor.OFF, Material.BARRIER, cur);
        Item backBtn = actionButton(Material.ARROW, UiItems.plain("Back", NamedTextColor.RED),
                List.of(), false, p -> openMainPanel(p, island, resolveGameMode(island)));

        NormalPane pane = Pane.builder(
                        "#########",
                        "#.1.2.3.#",
                        "####4####",
                        "####B####"
                )
                .addIngredient('#', filler)
                .addIngredient('1', blueBtn)
                .addIngredient('2', greenBtn)
                .addIngredient('3', redBtn)
                .addIngredient('4', offBtn)
                .addIngredient('B', backBtn)
                .build();

        Window.builder(pane).setTitle(msg(player, "ui.border-title")).open(player);
    }

    private Item borderColorButton(Player viewer, Island island, BorderColor color, Material icon, PlayerProfile cur) {
        boolean active = color == BorderColor.OFF ? !cur.borderEnabled() : (cur.borderEnabled() && cur.borderColor() == color);
        return actionButton(icon, UiItems.plain(color.name(), NamedTextColor.AQUA),
                List.of(msg(viewer, active ? "ui.state-enabled" : "ui.state-disabled")), active, p ->
                        provider.players().updateBorder(p.getUniqueId(), color, color != BorderColor.OFF).thenRun(() ->
                                p.getScheduler().run(plugin, t -> {
                                    if (color == BorderColor.OFF) {
                                        provider.visuals().borders().clearBorder(p);
                                    } else {
                                        provider.visuals().borders().applyBorder(p, island, color);
                                    }
                                    openBorderMenu(p, island);
                                }, null)));
    }

    @Override
    public void openBiomeMenu(Player player, Island island) {
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Item> entries = new ArrayList<>();
        for (Biome biome : CURATED_BIOMES) {
            entries.add(actionButton(Material.GRASS_BLOCK,
                    UiItems.plain(biome.getKey().getKey(), NamedTextColor.GREEN),
                    List.of(canEdit ? msg(player, "ui.lore-click-biome") : msg(player, "ui.lore-read-only")),
                    false, p -> {
                        if (!canEdit) {
                            provider.messages().send(p, "addon.error-no-perm");
                            return;
                        }
                        p.closeInventory();
                        provider.islands().setBiome(island, biome).thenRun(() ->
                                p.getScheduler().run(plugin, t -> provider.messages().send(p, "ui.biome-applied",
                                        Placeholder.unparsed("biome", biome.getKey().getKey())), null));
                    }));
        }
        PaginatedMenuBuilder.open(player, msg(player, "ui.biome-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openBansMenu(Player player, Island island) {
        boolean canBan = canManage(player, island, BuiltInPermissions.BAN_PLAYER);
        List<Item> entries = new ArrayList<>();
        for (UUID bannedId : island.membership().banned()) {
            String name = provider.players().resolveName(bannedId);
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.playerHead(bannedId, UiItems.plain(name, NamedTextColor.RED),
                            List.of(canBan ? msg(player, "ui.lore-click-unban") : msg(player, "ui.lore-read-only"))))
                    .addClickHandler(click -> {
                        if (!canBan) {
                            return;
                        }
                        Player p = click.player();
                        openConfirm(p, msg(p, "ui.confirm-unban-title"),
                                msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name)), () ->
                                        provider.islands().unbanPlayer(island, bannedId).thenRun(() ->
                                                p.getScheduler().run(plugin, t -> openBansMenu(p, island), null)));
                    })
                    .build());
        }
        PaginatedMenuBuilder.open(player, msg(player, "ui.bans-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openVisitorsMenu(Player player, Island island) {
        boolean canManage = canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        List<Item> entries = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (island.membership().isTrusted(online.getUniqueId())) {
                continue;
            }
            boolean onThisIsland = provider.spatial().getIslandAt(online.getLocation())
                    .map(i -> i.id().equals(island.id())).orElse(false);
            if (!onThisIsland) {
                continue;
            }
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.playerHead(online.getUniqueId(),
                            UiItems.plain(online.getName(), NamedTextColor.YELLOW),
                            canManage ? List.of(msg(player, "ui.lore-visitor-expel"), msg(player, "ui.lore-visitor-ban"))
                                    : List.of(msg(player, "ui.lore-read-only"))))
                    .addClickHandler(click -> {
                        if (!canManage) {
                            return;
                        }
                        Player actor = click.player();
                        if (click.clickType().isShiftClick()) {
                            openConfirm(actor, msg(actor, "ui.confirm-ban-title"),
                                    msg(actor, "ui.confirm-ban-body", Placeholder.unparsed("player", online.getName())), () ->
                                            provider.islands().banPlayer(island, online.getUniqueId()).thenRun(() ->
                                                    actor.getScheduler().run(plugin, t -> openVisitorsMenu(actor, island), null)));
                        } else {
                            provider.islands().expelPlayer(island, online.getUniqueId()).thenRun(() ->
                                    actor.getScheduler().run(plugin, t -> openVisitorsMenu(actor, island), null));
                        }
                    })
                    .build());
        }
        boolean allowVisitors = island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW);
        Item lockBtn = canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS)
                ? actionButton(allowVisitors ? Material.OAK_FENCE_GATE : Material.IRON_DOOR,
                        msg(player, allowVisitors ? "ui.visitors-open" : "ui.visitors-locked"),
                        List.of(msg(player, "ui.lore-click-toggle")), !allowVisitors, p ->
                                provider.islands().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors).thenRun(() ->
                                        p.getScheduler().run(plugin, t -> openVisitorsMenu(p, island), null)))
                : null;
        PaginatedMenuBuilder.open(player, msg(player, "ui.visitors-title"), entries, lockBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openConfirm(Player player, Component title, Component body, Runnable onConfirm) {
        UiPreference pref = provider.players().getOrDefault(player.getUniqueId()).uiPreference();
        if (dialogAdapter != null && pref != UiPreference.CHEST) {
            dialogAdapter.showConfirm(plugin, player, title, body,
                    msg(player, "ui.confirm-yes"), msg(player, "ui.confirm-no"), onConfirm);
            return;
        }
        Item filler = Item.simple(UiItems.filler(Material.GRAY_STAINED_GLASS_PANE));
        Item yesBtn = actionButton(Material.LIME_WOOL, msg(player, "ui.confirm-yes"), List.of(body), true, p -> {
            p.closeInventory();
            onConfirm.run();
        });
        Item noBtn = actionButton(Material.RED_WOOL, msg(player, "ui.confirm-no"), List.of(), false, Player::closeInventory);
        NormalPane pane = Pane.builder(
                        "#########",
                        "##Y###N##",
                        "#########"
                )
                .addIngredient('#', filler)
                .addIngredient('Y', yesBtn)
                .addIngredient('N', noBtn)
                .build();
        Window.builder(pane).setTitle(title).open(player);
    }

    @Override
    public void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit) {
        UiPreference pref = provider.players().getOrDefault(player.getUniqueId()).uiPreference();
        if (dialogAdapter != null && pref != UiPreference.CHEST) {
            dialogAdapter.showTextInput(plugin, player, title, prompt, initial,
                    msg(player, "ui.input-submit"), msg(player, "ui.confirm-no"), onSubmit);
            return;
        }
        player.closeInventory();
        chatPrompts.put(player.getUniqueId(), onSubmit);
        player.sendMessage(msg(player, "ui.chat-input-prompt", Placeholder.component("prompt", prompt)));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChatPrompt(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Consumer<String> handler = chatPrompts.remove(player.getUniqueId());
        if (handler == null) {
            return;
        }
        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        if (text.equalsIgnoreCase("cancel") || text.equals("取消")) {
            provider.messages().send(player, "ui.chat-input-cancelled");
            return;
        }
        player.getScheduler().run(plugin, t -> {
            if (player.isOnline()) {
                handler.accept(text);
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        chatPrompts.remove(event.getPlayer().getUniqueId());
    }
}
