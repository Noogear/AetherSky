package com.aether.sky.addon.ui;

import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSession;
import com.aether.item.GuiItems;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Declarative {@link MenuModule} registering core AetherSky {@link MenuDataSource}s with
 * {@link ActionHintRegistry} preview integration.
 */
final class SkyMenuDataSources implements MenuModule {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record BundleOption(
            String id,
            @Nullable BlueprintBundle bundle,
            String iconSpec,
            Component displayName,
            boolean isDefault,
            List<String> description,
            List<String> metaLore,
            List<String> previewLore,
            int initialRadius,
            int maxRadius,
            String formattedCost
    ) {
    }

    private record MemberRow(
            boolean isOwner,
            UUID playerId,
            @Nullable IslandMember member,
            String roleName
    ) {
    }

    private final SparrowUiService ui;

    SkyMenuDataSources(SparrowUiService ui) {
        this.ui = ui;
    }

    @Override
    public void register(MenuRegistry registry) {
        registry.registerDataSource("sky:create", MenuDataSource.ofList(
                (viewer, session) -> loadCreateOptions(viewer, session.get(SkyMenuKeys.GAME_MODE)),
                this::projectBundleOption
        ));
        registry.registerDataSource("sky:reset", MenuDataSource.ofList(
                (viewer, session) -> loadResetOptions(viewer, session.get(SkyMenuKeys.GAME_MODE), session.get(SkyMenuKeys.ISLAND)),
                this::projectBundleOption
        ));
        registry.registerDataSource("sky:members", MenuDataSource.ofList(
                (viewer, session) -> loadMemberRows(viewer, session.get(SkyMenuKeys.ISLAND)),
                this::projectMemberRow
        ));
        registry.registerDataSource("sky:permissions", MenuDataSource.ofList(
                (viewer, session) -> new ArrayList<>(ui.provider.permissions().allPermissions()),
                this::projectPermission
        ));
        registry.registerDataSource("sky:settings", MenuDataSource.ofList(
                (viewer, session) -> new ArrayList<>(ui.provider.permissions().allSettings()),
                this::projectSetting
        ));
        registry.registerDataSource("sky:homes", MenuDataSource.ofList(
                (viewer, session) -> loadHomes(session.get(SkyMenuKeys.ISLAND)),
                this::projectHome
        ));
        registry.registerDataSource("sky:biomes", MenuDataSource.ofList(
                (viewer, session) -> SkyMenuKeys.resolveConfiguredBiomes(ui.menuSpec("biomes")),
                this::projectBiome
        ));
        registry.registerDataSource("sky:coops", MenuDataSource.ofList(
                (viewer, session) -> loadActiveCoops(session.get(SkyMenuKeys.ISLAND)),
                this::projectCoop
        ));
        registry.registerDataSource("sky:templates", MenuDataSource.ofList(
                (viewer, session) -> loadTemplates(session.get(SkyMenuKeys.ISLAND)),
                this::projectTemplate
        ));
        registry.registerDataSource("sky:bans", MenuDataSource.ofList(
                (viewer, session) -> loadBans(session.get(SkyMenuKeys.ISLAND)),
                this::projectBan
        ));
        registry.registerDataSource("sky:visitors", MenuDataSource.ofList(
                (viewer, session) -> loadVisitors(session.get(SkyMenuKeys.ISLAND)),
                this::projectVisitor
        ));
    }

    private List<BundleOption> loadCreateOptions(Player viewer, @Nullable GameModeAddon gameMode) {
        if (gameMode == null) {
            return List.of();
        }
        UiConfig cfg = ui.uiConfig();
        Collection<BlueprintBundle> rawBundles = ui.provider.blueprints().listBundles(gameMode.gameModeId());
        List<BundleOption> out = new ArrayList<>();
        if (!rawBundles.isEmpty()) {
            List<BlueprintBundle> sorted = new ArrayList<>(rawBundles);
            sorted.sort(Comparator.comparingInt((BlueprintBundle b) -> b.slot() >= 0 ? b.slot() : Integer.MAX_VALUE)
                    .thenComparing(BlueprintBundle::id));
            for (BlueprintBundle bundle : sorted) {
                out.add(toBundleOption(viewer, gameMode, null, bundle, ActionHintRegistry.CREATE_ISLAND, cfg));
            }
            return out;
        }
        Map<String, Path> schematics = gameMode.availableSchematics();
        if (schematics.isEmpty()) {
            out.add(new BundleOption(
                    "", null, "GRASS_BLOCK", ui.msg(viewer, "ui.create-default"), true,
                    collectHintStatusLines(ActionHintRegistry.CREATE_ISLAND, viewer, null, gameMode, Map.of()),
                    List.of(), List.of(), gameMode.defaultProtectionRadius(), gameMode.maxProtectionRadius(), ""
            ));
            return out;
        }
        for (String key : schematics.keySet()) {
            out.add(new BundleOption(
                    key, null, "GRASS_BLOCK", GuiItems.plain(key, NamedTextColor.GREEN), "default".equalsIgnoreCase(key),
                    List.of(),
                    collectHintStatusLines(ActionHintRegistry.CREATE_ISLAND, viewer, null, gameMode, Map.of("blueprint", key)),
                    List.of(), gameMode.defaultProtectionRadius(), gameMode.maxProtectionRadius(), ""
            ));
        }
        return out;
    }

    private List<BundleOption> loadResetOptions(Player viewer, @Nullable GameModeAddon gameMode, @Nullable Island island) {
        if (gameMode == null || !gameMode.supportsBlueprints()) {
            return List.of();
        }
        UiConfig cfg = ui.uiConfig();
        List<BlueprintBundle> sorted = new ArrayList<>(ui.provider.blueprints().listBundles(gameMode.gameModeId()));
        sorted.sort(Comparator.comparingInt((BlueprintBundle b) -> b.slot() >= 0 ? b.slot() : Integer.MAX_VALUE)
                .thenComparing(BlueprintBundle::id));
        List<BundleOption> out = new ArrayList<>(sorted.size());
        for (BlueprintBundle bundle : sorted) {
            out.add(toBundleOption(viewer, gameMode, island, bundle, ActionHintRegistry.RESET_ISLAND, cfg));
        }
        return out;
    }

    private BundleOption toBundleOption(
            Player viewer,
            GameModeAddon gameMode,
            @Nullable Island island,
            BlueprintBundle bundle,
            NamespacedKey actionKey,
            UiConfig cfg
    ) {
        List<String> metaLore = new ArrayList<>();
        int dispInit = bundle.initialRadius() > 0 ? bundle.initialRadius() : gameMode.defaultProtectionRadius();
        int dispMax = bundle.maxRadius() > 0 ? bundle.maxRadius() : gameMode.maxProtectionRadius();
        if (bundle.initialRadius() > 0 || bundle.maxRadius() > 0) {
            metaLore.add("<lang:ui.lore-blueprint-radius>");
        }

        Map<String, Object> hintParams = new LinkedHashMap<>();
        hintParams.put("blueprint", bundle.id());
        if (bundle.cost() > 0.0) {
            hintParams.put("cost", bundle.cost());
        }
        List<ActionHintRegistry.ActionHint> hints = ui.provider.actionHints().collect(
                new ActionHintRegistry.ActionContext(actionKey, viewer, island, gameMode, hintParams)
        );
        String formattedCost = "";
        if (cfg.showBlueprintCostInLore()) {
            for (ActionHintRegistry.ActionHint hint : hints) {
                if (hint.formattedCost() != null && !hint.formattedCost().isBlank()) {
                    formattedCost = hint.formattedCost();
                    break;
                }
                if (hint.monetaryCost() != null && hint.monetaryCost() > 0.0) {
                    formattedCost = ui.formatMoney(hint.monetaryCost());
                    break;
                }
            }
            if (formattedCost.isEmpty() && bundle.cost() > 0.0) {
                formattedCost = ui.formatMoney(bundle.cost());
            }
            if (!formattedCost.isEmpty()) {
                metaLore.add("<lang:ui.lore-blueprint-cost>");
            }
        }
        for (ActionHintRegistry.ActionHint hint : hints) {
            if (hint.statusLine() != null) {
                metaLore.add(MM.serialize(hint.statusLine()));
            }
        }
        boolean hasPerm = !bundle.requirePermission()
                || viewer.hasPermission("aethersky.admin.bypass")
                || viewer.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
        if (!hasPerm) {
            metaLore.add("<lang:ui.lore-blueprint-no-perm>");
        }
        List<String> previewLore = (cfg.showBlueprintPreviewHint() && bundle.previewEnabled() && hasPerm)
                ? List.of("<lang:ui.lore-right-preview>")
                : List.of();
        return new BundleOption(
                bundle.id(),
                bundle,
                bundle.icon(),
                GuiItems.mm(bundle.displayName()),
                "default".equalsIgnoreCase(bundle.id()),
                bundle.description(),
                metaLore,
                previewLore,
                dispInit,
                dispMax,
                formattedCost
        );
    }

    private List<String> collectHintStatusLines(
            NamespacedKey actionKey,
            Player viewer,
            @Nullable Island island,
            @Nullable GameModeAddon gameMode,
            Map<String, Object> params
    ) {
        List<ActionHintRegistry.ActionHint> hints = ui.provider.actionHints().collect(
                new ActionHintRegistry.ActionContext(actionKey, viewer, island, gameMode, params)
        );
        List<String> lines = new ArrayList<>();
        for (ActionHintRegistry.ActionHint h : hints) {
            if (h.formattedCost() != null && !h.formattedCost().isBlank()) {
                lines.add("<gold>" + h.formattedCost());
            }
            if (h.statusLine() != null) {
                lines.add(MM.serialize(h.statusLine()));
            }
        }
        return lines;
    }

    private EntryData projectBundleOption(Player viewer, MenuSession parent, BundleOption opt) {
        MenuIconSpec.IconParts iconParts = MenuIconSpec.splitIconSpec(opt.iconSpec(), "GRASS_BLOCK");
        EntryData.Builder b = EntryData.builder(parent)
                .attr(SkyMenuKeys.BUNDLE_ID, opt.id())
                .var("bundle.id", opt.id())
                .var("bundle.is_default", opt.isDefault())
                .var("bundle.icon_material", iconParts.material())
                .var("bundle.icon_head", iconParts.head())
                .componentVar("bundle.name", opt.displayName())
                .var("initial", opt.initialRadius())
                .var("max", opt.maxRadius())
                .var("cost", opt.formattedCost())
                .loreVar("bundle.description", opt.description())
                .loreVar("bundle.meta_lore", opt.metaLore())
                .loreVar("bundle.preview_lore", opt.previewLore());
        if (opt.bundle() != null) {
            b.attr(SkyMenuKeys.BUNDLE, opt.bundle());
        }
        return b.build();
    }

    private List<MemberRow> loadMemberRows(Player viewer, @Nullable Island island) {
        if (island == null) {
            return List.of();
        }
        String noneRole = ui.messages.raw(ui.locale(viewer), "ui.role-none");
        List<MemberRow> rows = new ArrayList<>(island.membership().members().size() + 1);
        rows.add(new MemberRow(true, island.owner(), null, ""));
        for (IslandMember member : island.membership().members()) {
            String roleName = member.roleId() != null
                    ? island.membership().role(member.roleId()).map(IslandRole::name).orElse(noneRole)
                    : noneRole;
            rows.add(new MemberRow(false, member.playerId(), member, roleName));
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private EntryData projectMemberRow(Player viewer, MenuSession parent, MemberRow row) {
        String name = ui.provider.players().resolveName(row.playerId());
        EntryData.Builder b = EntryData.builder(parent)
                .skullOwner(Bukkit.getOfflinePlayer(row.playerId()))
                .var("player", name)
                .var("player_head", name)
                .var("member.is_owner", row.isOwner())
                .var("role", row.roleName());
        if (!row.isOwner() && row.member() != null) {
            boolean canRoles = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_ROLES));
            boolean canKick = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_KICK));
            List<IslandRole> roles = (List<IslandRole>) parent.get(SkyMenuKeys.ROLES);
            List<String> actionLore = new ArrayList<>(2);
            if (canRoles && roles != null && !roles.isEmpty()) {
                actionLore.add("<lang:ui.lore-left-cycle-role>");
            }
            if (canKick) {
                actionLore.add("<lang:ui.lore-shift-kick>");
            }
            b.attr(SkyMenuKeys.MEMBER, row.member())
                    .attr(SkyMenuKeys.MEMBER_NAME, name)
                    .loreVar("member.action_lore", actionLore);
        } else {
            b.loreVar("member.action_lore", List.of());
        }
        return b.build();
    }

    private EntryData projectPermission(Player viewer, MenuSession parent, IslandPermission perm) {
        Island island = parent.require(SkyMenuKeys.ISLAND);
        IslandRole selectedRole = parent.get(SkyMenuKeys.SELECTED_ROLE);
        boolean canEdit = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_EDIT));
        TriState cur = selectedRole == null
                ? island.permissions().getGuestPermission(perm)
                : island.permissions().getRolePermission(selectedRole.id(), perm);
        Locale loc = ui.locale(viewer);
        String flagKey = "permissions." + perm.key().value();
        Component permName = ui.messages.hasKey(loc, flagKey)
                ? ui.messages.render(loc, flagKey)
                : GuiItems.plain(perm.key().value(), NamedTextColor.WHITE);
        String stateLangKey = switch (cur) {
            case ALLOW -> "ui.perm-state-allow";
            case DENY -> "ui.perm-state-deny";
            case INHERIT -> "ui.perm-state-inherit";
        };
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.PERMISSION, perm)
                .attr(SkyMenuKeys.PERM_STATE, cur)
                .var("perm.state", cur.name())
                .componentVar("permission", permName)
                .componentVar("state", ui.msg(viewer, stateLangKey))
                .componentVar("edit_hint", ui.msg(viewer, canEdit ? "ui.lore-click-toggle" : "ui.lore-read-only"))
                .build();
    }

    private EntryData projectSetting(Player viewer, MenuSession parent, IslandSetting setting) {
        Island island = parent.require(SkyMenuKeys.ISLAND);
        boolean canEdit = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_EDIT));
        boolean cur = island.permissions().getSetting(setting);
        Locale loc = ui.locale(viewer);
        String flagKey = "settings." + setting.key().value();
        Component name = ui.messages.hasKey(loc, flagKey)
                ? ui.messages.render(loc, flagKey)
                : GuiItems.plain(setting.key().value(), NamedTextColor.WHITE);
        Component stateComp = ui.msg(viewer, cur ? "ui.state-enabled" : "ui.state-disabled");
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.SETTING, setting)
                .attr(SkyMenuKeys.SETTING_VALUE, cur)
                .var("setting.enabled", cur)
                .componentVar("setting", name)
                .componentVar("state", stateComp)
                .componentVar("edit_hint", ui.msg(viewer, canEdit ? "ui.lore-click-toggle" : "ui.lore-read-only"))
                .build();
    }

    private List<Map.Entry<String, IslandPoint>> loadHomes(@Nullable Island island) {
        if (island == null) {
            return List.of();
        }
        List<Map.Entry<String, IslandPoint>> sorted = new ArrayList<>(island.geometry().homes().entrySet());
        sorted.sort((a, b) -> {
            boolean ad = "default".equalsIgnoreCase(a.getKey());
            boolean bd = "default".equalsIgnoreCase(b.getKey());
            if (ad != bd) {
                return ad ? -1 : 1;
            }
            return a.getKey().compareToIgnoreCase(b.getKey());
        });
        return sorted;
    }

    private EntryData projectHome(Player viewer, MenuSession parent, Map.Entry<String, IslandPoint> entry) {
        String homeName = entry.getKey();
        IslandPoint pt = entry.getValue();
        boolean isDefault = "default".equalsIgnoreCase(homeName);
        boolean canManage = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_MANAGE_HOMES));
        List<String> actionLore = isDefault
                ? List.of("<lang:ui.lore-home-default-only>")
                : (canManage ? List.of("<lang:ui.home-right-manage>") : List.of());
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.HOME_NAME, homeName)
                .attr(SkyMenuKeys.HOME_IS_DEFAULT, isDefault)
                .var("home", homeName)
                .var("home.is_default", isDefault)
                .var("world", pt.worldName())
                .var("x", (int) Math.floor(pt.x()))
                .var("y", (int) Math.floor(pt.y()))
                .var("z", (int) Math.floor(pt.z()))
                .loreVar("home.action_lore", actionLore)
                .build();
    }

    private EntryData projectBiome(Player viewer, MenuSession parent, Biome biome) {
        Island island = parent.get(SkyMenuKeys.ISLAND);
        boolean canEdit = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_EDIT));
        String biomeKey = biome.getKey().getKey();
        Material biomeIcon = SkyMenuKeys.resolveBiomeIcon(ui.menuSpec("biomes"), biome);
        List<ActionHintRegistry.ActionHint> hints = ui.provider.actionHints().collect(
                new ActionHintRegistry.ActionContext(ActionHintRegistry.SET_BIOME, viewer, island, ui.resolveGameMode(island), Map.of("biome", biomeKey))
        );
        String cost = ui.formatMoney(0.0);
        for (ActionHintRegistry.ActionHint h : hints) {
            if (h.formattedCost() != null && !h.formattedCost().isBlank()) {
                cost = h.formattedCost();
                break;
            }
            if (h.monetaryCost() != null && h.monetaryCost() > 0.0) {
                cost = ui.formatMoney(h.monetaryCost());
                break;
            }
        }
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.BIOME, biome)
                .var("biome", biomeKey)
                .var("biome_name", biomeKey)
                .var("biome_material", biomeIcon.name())
                .var("cost", cost)
                .componentVar("edit_hint", ui.msg(viewer, canEdit ? "ui.lore-click-biome" : "ui.lore-read-only"))
                .build();
    }

    private List<IslandCoop> loadActiveCoops(@Nullable Island island) {
        if (island == null) {
            return List.of();
        }
        Instant now = Instant.now();
        List<IslandCoop> active = new ArrayList<>();
        for (IslandCoop coop : island.membership().coops()) {
            if (!coop.isExpired(now)) {
                active.add(coop);
            }
        }
        return active;
    }

    private EntryData projectCoop(Player viewer, MenuSession parent, IslandCoop coop) {
        boolean canEdit = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_EDIT));
        String name = ui.provider.players().resolveName(coop.playerId());
        Component remaining;
        if (coop.expiresAt() != null) {
            long mins = Math.max(1L, Duration.between(Instant.now(), coop.expiresAt()).toMinutes());
            remaining = ui.msg(viewer, "ui.coop-remaining-minutes", Placeholder.unparsed("minutes", String.valueOf(mins)));
        } else {
            remaining = ui.msg(viewer, "ui.coop-permanent");
        }
        List<String> actionLore = canEdit
                ? List.of("<lang:ui.lore-coop-extend>", "<lang:ui.lore-coop-revoke>")
                : List.of("<lang:ui.lore-read-only>");
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.COOP, coop)
                .skullOwner(Bukkit.getOfflinePlayer(coop.playerId()))
                .var("player", name)
                .componentVar("remaining", remaining)
                .loreVar("coop.action_lore", actionLore)
                .build();
    }

    private List<PermissionTemplate> loadTemplates(@Nullable Island island) {
        List<PermissionTemplate> templates = new ArrayList<>();
        templates.addAll(ui.provider.templates().listPresets());
        if (island != null) {
            templates.addAll(ui.provider.templates().listOwnerTemplates(island.owner()));
        }
        return templates;
    }

    private EntryData projectTemplate(Player viewer, MenuSession parent, PermissionTemplate tpl) {
        boolean isServer = tpl.source() == TemplateSource.SERVER_PRESET;
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.TEMPLATE_KEY, tpl.key())
                .var("key", tpl.key())
                .var("name", tpl.displayName())
                .var("scope", tpl.scope().name())
                .var("entries", tpl.entries().size())
                .var("template.is_server", isServer)
                .build();
    }

    private List<UUID> loadBans(@Nullable Island island) {
        return island != null ? new ArrayList<>(island.membership().banned()) : List.of();
    }

    private EntryData projectBan(Player viewer, MenuSession parent, UUID bannedId) {
        boolean canBan = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_BAN));
        String name = ui.provider.players().resolveName(bannedId);
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.BANNED_ID, bannedId)
                .attr(SkyMenuKeys.BANNED_NAME, name)
                .skullOwner(Bukkit.getOfflinePlayer(bannedId))
                .var("player", name)
                .componentVar("edit_hint", ui.msg(viewer, canBan ? "ui.lore-click-unban" : "ui.lore-read-only"))
                .build();
    }

    private List<Player> loadVisitors(@Nullable Island island) {
        if (island == null) {
            return List.of();
        }
        List<Player> visitors = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (island.membership().isTrusted(online.getUniqueId())) {
                continue;
            }
            boolean onThisIsland = ui.provider.spatial().getIslandAt(online.getLocation())
                    .map(i -> i.id().equals(island.id())).orElse(false);
            if (onThisIsland) {
                visitors.add(online);
            }
        }
        return visitors;
    }

    private EntryData projectVisitor(Player viewer, MenuSession parent, Player visitor) {
        boolean canManage = Boolean.TRUE.equals(parent.get(SkyMenuKeys.CAN_MANAGE_VISITORS));
        List<String> actionLore = canManage
                ? List.of("<lang:ui.lore-visitor-expel>", "<lang:ui.lore-visitor-ban>")
                : List.of("<lang:ui.lore-read-only>");
        return EntryData.builder(parent)
                .attr(SkyMenuKeys.VISITOR_ID, visitor.getUniqueId())
                .attr(SkyMenuKeys.VISITOR_NAME, visitor.getName())
                .skullOwner(visitor)
                .var("player", visitor.getName())
                .loreVar("visitor.action_lore", actionLore)
                .build();
    }
}
