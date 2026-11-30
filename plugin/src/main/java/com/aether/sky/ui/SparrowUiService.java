package com.aether.sky.ui;

import com.aether.gui.menu.PaginatedMenuBuilder;
import com.aether.gui.menu.MenuDirectoryLoader;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.CompiledMenu;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.AetherDataLayout;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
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
import com.aether.sky.api.ui.DialogAdapter;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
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
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Unified {@link UiService} built on {@link SparrowUI} chest GUIs and optional Paper 1.21.8+ native Dialogs.
 */
public final class SparrowUiService implements UiService, Listener {

    private static final String DIALOG_CLASS = "io.papermc.paper.dialog.Dialog";
    private static final String DIALOG_BACKEND_CLASS = "com.aether.sky.ui.dialog.PaperDialogBackend";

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
            "menus/radius.yml", "menus/homes.yml", "menus/biomes.yml", "menus/blueprints.yml",
            "menus/coops.yml", "menus/templates.yml", "menus/bans.yml", "menus/visitors.yml",
            "menus/confirm.yml"
    };
    final GuiSharedCache sharedCache = new GuiSharedCache();
    final MenuRegistry menuRegistry = new MenuRegistry();
    private @Nullable MenuDirectoryLoader menusLoader;
    final Plugin plugin;
    final AetherSkyProvider provider;
    final @Nullable DialogAdapter dialogAdapter;
    private final @Nullable ConfigHandle<UiConfig> uiConfigHandle;
    volatile UiConfig uiConfig;
    private final Map<UUID, Consumer<String>> chatPrompts = new ConcurrentHashMap<>();
    private final SparrowSecondaryMenus secondaryMenus = new SparrowSecondaryMenus(this);

    private SparrowUiService(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable DialogAdapter dialogAdapter,
            @Nullable ConfigHandle<UiConfig> uiConfigHandle,
            UiConfig uiConfig
    ) {
        this.plugin = plugin;
        this.provider = provider;
        this.dialogAdapter = dialogAdapter;
        this.uiConfigHandle = uiConfigHandle;
        this.uiConfig = uiConfig != null ? uiConfig : UiConfig.DEFAULTS;
    }

    public static SparrowUiService initialize(Plugin plugin, AetherSkyProvider provider) {
        return initialize(plugin, provider, null, null);
    }

    public static SparrowUiService initialize(
            Plugin plugin,
            AetherSkyProvider provider,
            @Nullable ConfigManager configManager,
            @Nullable Path uiConfigPath
    ) {
        SparrowUI.getInstance().setUp(plugin);
        DialogAdapter adapter = loadDialogBackend(plugin);
        ConfigHandle<UiConfig> handle = null;
        UiConfig cfg = UiConfig.DEFAULTS;
        if (configManager != null && uiConfigPath != null) {
            handle = configManager.load(UiConfig.class, uiConfigPath);
            cfg = handle.get();
        }
        SparrowUiService service = new SparrowUiService(plugin, provider, adapter, handle, cfg);
        if (configManager != null) {
            Path menusDir = AetherDataLayout.of(plugin.getDataPath()).menusDir();
            service.menusLoader = new MenuDirectoryLoader(
                    menusDir,
                    configManager,
                    service.menuRegistry,
                    PaperDiagnostics.resourceProvider(plugin),
                    List.of(DEFAULT_MENU_RESOURCES)
            );
            service.menusLoader.loadAll();
        }
        Bukkit.getPluginManager().registerEvents(service, plugin);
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
        if (uiConfigHandle != null) {
            try {
                uiConfigHandle.reload();
                this.uiConfig = uiConfigHandle.get();
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("Failed to reload ui.yml", ex);
            }
        }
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

    private static Item actionButton(Material icon, Component name, List<Component> lore, boolean glow, Consumer<Player> action) {
        return Item.builder()
                .setItemProviderConstant(GuiItems.button(icon, name, lore, glow))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> { click.player().playSound(click.player().getLocation(), "minecraft:ui.button.click", 0.5f, 1.0f); action.accept(click.player()); })
                .build();
    }

    @Nullable MenuSpec menuSpec(String menuId) {
        CompiledMenu compiled = menuRegistry.menu(menuId);
        if (compiled == null && "biome".equals(menuId)) {
            compiled = menuRegistry.menu("biomes");
        }
        return compiled != null ? compiled.spec() : null;
    }

    @Nullable GuiItemSpec menuItemSpec(String menuId, String key) {
        MenuSpec spec = menuSpec(menuId);
        if (spec == null || key == null || key.length() != 1) {
            return null;
        }
        MenuIconSpec icon = spec.icon(key.charAt(0));
        return icon != null ? icon.display() : null;
    }

    List<String> menuLayout(String menuId, List<String> fallback) {
        MenuSpec spec = menuSpec(menuId);
        return (spec != null && !spec.layout().isEmpty()) ? spec.layout() : fallback;
    }

    Component resolveTitle(Player player, String menuId, String langKey, TagResolver... resolvers) {
        MenuSpec spec = menuSpec(menuId);
        if (spec != null && spec.primaryTitle() != null && !spec.primaryTitle().isBlank() && !spec.primaryTitle().equals(spec.id())) {
            return GuiItems.mm(spec.primaryTitle(), resolvers);
        }
        return msg(player, langKey, resolvers);
    }

    Item configuredButton(
            String menuId,
            String itemKey,
            Material fallbackIcon,
            Component fallbackName,
            List<Component> fallbackLore,
            boolean fallbackGlow,
            Consumer<Player> action,
            TagResolver... resolvers
    ) {
        GuiItemSpec cfg = menuItemSpec(menuId, itemKey);
        return Item.builder()
                .setItemProviderConstant(GuiItems.fromConfig(cfg, fallbackIcon, fallbackName, fallbackLore, fallbackGlow, null, resolvers))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> {
                    GuiItems.playClickSound(click.player(), cfg);
                    action.accept(click.player());
                })
                .build();
    }

    Item configuredHeadButton(
            String menuId,
            String itemKey,
            UUID headOwner,
            Component fallbackName,
            List<Component> fallbackLore,
            boolean fallbackGlow,
            Consumer<Player> action,
            TagResolver... resolvers
    ) {
        GuiItemSpec cfg = menuItemSpec(menuId, itemKey);
        return Item.builder()
                .setItemProviderConstant(GuiItems.fromConfig(cfg, Material.PLAYER_HEAD, fallbackName, fallbackLore, fallbackGlow, headOwner, resolvers))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> {
                    GuiItems.playClickSound(click.player(), cfg);
                    action.accept(click.player());
                })
                .build();
    }

    private static org.bukkit.inventory.ItemStack resolveBundleItem(
            @Nullable GuiItemSpec entryCfg,
            @Nullable String bundleIconSpec,
            Material fallbackIcon,
            Component fallbackTitle,
            List<Component> fallbackLore,
            boolean fallbackGlow
    ) {
        boolean hasOverride = entryCfg != null && (
                (entryCfg.material() != null && !entryCfg.material().isBlank())
                        || (entryCfg.head() != null && !entryCfg.head().isBlank())
                        || (entryCfg.itemModel() != null && !entryCfg.itemModel().isBlank())
                        || entryCfg.customModelData() != null
                        || entryCfg.name() != null
                        || !entryCfg.lore().isEmpty()
        );
        if (!hasOverride && bundleIconSpec != null && !bundleIconSpec.isBlank()) {
            return GuiItems.iconButton(bundleIconSpec, fallbackIcon, fallbackTitle, fallbackLore, fallbackGlow);
        }
        return GuiItems.fromConfig(entryCfg, fallbackIcon, fallbackTitle, fallbackLore, fallbackGlow, null);
    }

    static boolean hasLayoutChar(List<String> layout, char ch) {
        for (String row : layout) {
            if (row != null && row.indexOf(ch) >= 0) {
                return true;
            }
        }
        return false;
    }

    static String[] sanitizeLayout(List<String> rows, List<String> fallback) {
        if (rows != null && rows.size() >= 1 && rows.size() <= 6
                && rows.stream().allMatch(r -> r != null && r.length() == 9)) {
            return rows.toArray(String[]::new);
        }
        return fallback.toArray(String[]::new);
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        UiConfig cfg = this.uiConfig;
        MenuSpec mainMenu = menuSpec("main");
        PlayerProfile profile = provider.players().getOrDefault(player.getUniqueId());
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());
        String description = island.identity().description() != null && !island.identity().description().isBlank()
                ? island.identity().description()
                : "-";

        Item border = Item.simple(GuiItems.fromConfig(menuItemSpec("main", "#"),
                cfg.secondaryFillerMaterial(), Component.text(" "), List.of(), false, null));
        GuiItemSpec homeCfg = menuItemSpec("main", "H");
        Item homeBtn = Item.builder()
                .setItemProviderConstant(GuiItems.fromConfig(homeCfg, cfg.icon("home", Material.OAK_DOOR),
                        msg(player, "ui.btn-home"),
                        List.of(msg(player, "ui.lore-home"), msg(player, "ui.lore-home-actions")), false, null))
                .addClickHandler(click -> {
                    GuiItems.playClickSound(click.player(), homeCfg);
                    Player p = click.player();
                    if (click.clickType().isRightClick()) {
                        openHomesMenu(p, island);
                        return;
                    }
                    p.closeInventory();
                    provider.teleports().teleportWithWarmup(p, () -> provider.teleports().teleportToIsland(p, island, "default"));
                })
                .build();
        Item membersBtn = configuredButton("main", "M", cfg.icon("members", Material.PLAYER_HEAD), msg(player, "ui.btn-members"),
                List.of(GuiItems.plain(String.valueOf(island.membership().members().size() + 1), NamedTextColor.AQUA)),
                false, p -> openMembersMenu(p, island));
        Item permsBtn = configuredButton("main", "P", cfg.icon("perms", Material.SHIELD), msg(player, "ui.btn-permissions"),
                List.of(msg(player, "ui.lore-permissions")), false, p -> openPermissionsMenu(p, island, null));
        Item settingsBtn = configuredButton("main", "S", cfg.icon("settings", Material.COMPARATOR), msg(player, "ui.btn-settings"),
                List.of(msg(player, "ui.lore-settings")), false, p -> openSettingsMenu(p, island));
        Item warpsBtn = configuredButton("main", "W", cfg.icon("warps", Material.ENDER_PEARL), msg(player, "ui.btn-warps"),
                List.of(GuiItems.plain(String.valueOf(provider.islands().getWarps(island).size()), NamedTextColor.LIGHT_PURPLE)),
                false, p -> openWarpsMenu(p, island));
        Item borderBtn = configuredButton("main", "B", cfg.icon("border", Material.BEACON), msg(player, "ui.btn-border"),
                List.of(GuiItems.plain(profile.effectiveBorderColor().name(), NamedTextColor.AQUA)),
                false, p -> openBorderMenu(p, island));
        Item biomeBtn = configuredButton("main", "G", cfg.icon("biome", Material.GRASS_BLOCK), msg(player, "ui.btn-biome"),
                List.of(msg(player, "ui.lore-biome")), false, p -> openBiomeMenu(p, island));
        long activeCoops = island.membership().coops().stream()
                .filter(c -> !c.isExpired(Instant.now())).count();
        Item coopsBtn = configuredButton("main", "O", cfg.icon("coops", Material.CLOCK), msg(player, "ui.btn-coops"),
                List.of(GuiItems.plain(String.valueOf(activeCoops), NamedTextColor.GREEN), msg(player, "ui.lore-coops")),
                false, p -> openCoopsMenu(p, island));
        Item visitorsBtn = configuredButton("main", "V", cfg.icon("visitors", Material.COMPASS), msg(player, "ui.btn-visitors"),
                List.of(msg(player, "ui.lore-visitors")), false, p -> openVisitorsMenu(p, island));
        Item bansBtn = configuredButton("main", "X", cfg.icon("banlist", Material.IRON_BARS), msg(player, "ui.btn-bans"),
                List.of(GuiItems.plain(String.valueOf(island.membership().banned().size()), NamedTextColor.RED)),
                false, p -> openBansMenu(p, island));

        boolean flyOn = profile.flyEnabled();
        Item flyBtn = configuredButton("main", flyOn ? "F" : "F_off",
                flyOn ? cfg.icon("fly", Material.FEATHER) : Material.GRAY_DYE,
                msg(player, "ui.btn-fly"),
                List.of(msg(player, flyOn ? "ui.state-enabled" : "ui.state-disabled")), flyOn, p -> {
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
                        if (p.isOnline()) {
                            openMainPanel(p, island, gameMode);
                        }
                    }, null, 2L);
                });

        GuiItemSpec renameCfg = menuItemSpec("main", "N");
        Item renameBtn = Item.builder()
                .setItemProviderConstant(GuiItems.fromConfig(renameCfg, cfg.icon("rename", Material.NAME_TAG),
                        msg(player, "ui.btn-rename"),
                        List.of(GuiItems.plain(displayName, NamedTextColor.GOLD),
                                GuiItems.plain(description, NamedTextColor.GRAY),
                                msg(player, "ui.lore-rename-desc")), false, null))
                .addClickHandler(click -> {
                    GuiItems.playClickSound(click.player(), renameCfg);
                    Player p = click.player();
                    if (!canManage(p, island, BuiltInPermissions.MANAGE_SETTINGS)) {
                        provider.messages().send(p, "addon.error-no-perm");
                        return;
                    }
                    if (click.clickType().isRightClick()) {
                        openTextInput(p, msg(p, "ui.desc-title"), msg(p, "ui.desc-prompt"),
                                "-".equals(description) ? "" : description, text ->
                                        provider.islands().setDescription(island, text).whenComplete((v, err) -> {
                                            if (err != null) {
                                                p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                                            } else {
                                                p.getScheduler().run(plugin, t -> openMainPanel(p, island, gameMode), null);
                                            }
                                        }));
                        return;
                    }
                    openTextInput(p, msg(p, "ui.rename-title"), msg(p, "ui.rename-prompt"), displayName, text -> {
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
                })
                .build();

        Item templatesBtn = configuredButton("main", "T", cfg.icon("templates", Material.BOOKSHELF), msg(player, "ui.btn-templates"),
                List.of(msg(player, "ui.lore-templates")), false, p -> openTemplatesMenu(p, island));

        int curRadius = island.geometry().protectionRadius();
        int maxRadius = island.geometry().maxRadius();
        Item radiusBtn = configuredButton("main", "D", cfg.icon("radius", Material.PISTON), msg(player, "ui.btn-radius"),
                List.of(msg(player, "ui.lore-radius",
                        Placeholder.unparsed("radius", String.valueOf(curRadius)),
                        Placeholder.unparsed("max_radius", String.valueOf(maxRadius)),
                        Placeholder.unparsed("diameter", String.valueOf(curRadius * 2 + 1)))),
                false, p -> openRadiusMenu(p, island));

        Item resetBtn = configuredButton("main", "R", cfg.icon("reset", Material.TNT), msg(player, "ui.btn-reset"),
                List.of(msg(player, "ui.lore-reset")), false, p -> {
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

        Item closeBtn = configuredButton("main", "C", cfg.icon("close", Material.BARRIER), msg(player, "ui.btn-close"),
                List.of(), false, Player::closeInventory);

        List<String> layoutList = mainMenu != null && !mainMenu.layout().isEmpty()
                ? mainMenu.layout()
                : cfg.mainPanelLayout();
        String[] layout = sanitizeMainLayout(layoutList);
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
        List<String> sanitizedList = List.of(layout);
        if (hasLayoutChar(sanitizedList, '=')) {
            paneBuilder.addIngredient('=', Item.simple(GuiItems.fromConfig(menuItemSpec("main", "="),
                    cfg.secondaryFillerMaterial(), Component.text(" "), List.of(), false, null)));
        }
        if (hasLayoutChar(sanitizedList, '.')) {
            paneBuilder.addIngredient('.', border);
        }

        Window.builder(paneBuilder.build())
                .setTitle(resolveTitle(player, "main", "ui.main-title", Placeholder.unparsed("island", displayName)))
                .open(player);
    }

    void openPaginated(
            Player player,
            String menuId,
            Component title,
            List<Item> entries,
            @Nullable Item topExtraLeft,
            @Nullable Item topExtraRight,
            @Nullable Runnable onBack
    ) {
        CompiledMenu compiled = menuRegistry.menu(menuId);
        PaginatedMenuBuilder.open(player, title, entries, topExtraLeft, topExtraRight, onBack,
                compiled != null ? compiled.spec() : null,
                uiConfig.fillerMaterial(), msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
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

    private static String[] sanitizeMainLayout(List<String> rows) {
        if (rows != null && rows.size() >= 1 && rows.size() <= 6
                && rows.stream().allMatch(r -> r != null && r.length() == 9)) {
            return rows.toArray(String[]::new);
        }
        return UiConfig.DEFAULTS.mainPanelLayout().toArray(String[]::new);
    }

    @Override
    public void openCreateMenu(Player player, GameModeAddon gameMode) {
        UiConfig cfg = this.uiConfig;
        Collection<BlueprintBundle> rawBundles = provider.blueprints().listBundles(gameMode.gameModeId());
        List<Item> entries = new ArrayList<>();
        if (!rawBundles.isEmpty()) {
            List<BlueprintBundle> bundles = new ArrayList<>(rawBundles);
            bundles.sort(Comparator.comparingInt((BlueprintBundle b) -> b.slot() >= 0 ? b.slot() : Integer.MAX_VALUE)
                    .thenComparing(BlueprintBundle::id));
            for (BlueprintBundle bundle : bundles) {
                Material icon = resolveMaterial(bundle.icon(), Material.GRASS_BLOCK);
                Component title = GuiItems.mm(bundle.displayName());
                List<Component> lore = buildBundleLore(player, gameMode, bundle, cfg, true);
                boolean unlocked = !bundle.requirePermission()
                        || player.hasPermission("aethersky.admin.bypass")
                        || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
                GuiItemSpec entryCfg = menuItemSpec("create", unlocked ? "entry" : "locked_entry");
                entries.add(Item.builder()
                        .setItemProviderConstant(resolveBundleItem(
                                entryCfg, bundle.icon(), icon, title, lore, "default".equalsIgnoreCase(bundle.id())))
                        .addClickHandler(click -> {
                            GuiItems.playClickSound(click.player(), entryCfg);
                            Player p = click.player();
                            if (click.clickType().isRightClick()) {
                                p.closeInventory();
                                provider.blueprints().startPreviewDetailed(p, gameMode, bundle)
                                        .thenAccept(res -> handlePreviewResult(p, bundle, gameMode, res));
                                return;
                            }
                            p.closeInventory();
                            p.performCommand("is create " + bundle.id());
                        })
                        .build());
            }
        } else {
            Map<String, Path> schematics = gameMode.availableSchematics();
            if (schematics.isEmpty()) {
                entries.add(configuredButton("create", "entry", Material.GRASS_BLOCK, msg(player, "ui.create-default"), List.of(), true, p -> {
                    p.closeInventory();
                    p.performCommand("is create");
                }));
            } else {
                for (String key : schematics.keySet()) {
                    entries.add(configuredButton("create", "entry", Material.GRASS_BLOCK,
                            GuiItems.plain(key, NamedTextColor.GREEN),
                            List.of(msg(player, "ui.lore-click-create")),
                            key.equalsIgnoreCase("default"),
                            p -> {
                                p.closeInventory();
                                p.performCommand("is create " + key);
                            }));
                }
            }
        }
        openPaginated(player, "create", resolveTitle(player, "create", "ui.create-title"), entries, null, null, null);
    }

    @Override
    public void openResetMenu(Player player, Island island, GameModeAddon gameMode) {
        UiConfig cfg = this.uiConfig;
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
        List<Item> entries = new ArrayList<>(bundles.size());
        for (BlueprintBundle bundle : bundles) {
            Material fallback = resolveMaterial(bundle.icon(), Material.GRASS_BLOCK);
            Component title = GuiItems.mm(bundle.displayName());
            List<Component> lore = buildBundleLore(player, gameMode, bundle, cfg, false);
            boolean unlocked = !bundle.requirePermission()
                    || player.hasPermission("aethersky.admin.bypass")
                    || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
            GuiItemSpec entryCfg = menuItemSpec("reset", unlocked ? "entry" : "locked_entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(resolveBundleItem(
                            entryCfg, bundle.icon(), fallback, title, lore, "default".equalsIgnoreCase(bundle.id())))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), entryCfg);
                        Player p = click.player();
                        if (click.clickType().isRightClick()) {
                            p.closeInventory();
                            provider.blueprints().startPreviewDetailed(p, gameMode, bundle)
                                    .thenAccept(res -> handlePreviewResult(p, bundle, gameMode, res));
                            return;
                        }
                        openConfirm(p, msg(p, "ui.confirm-reset-title"), msg(p, "ui.confirm-reset-body"), () -> {
                            p.closeInventory();
                            p.performCommand("is reset " + bundle.id() + " confirm");
                        });
                    })
                    .build());
        }
        openPaginated(player, "reset", resolveTitle(player, "reset", "ui.reset-title"), entries, null, null,
                () -> openMainPanel(player, island, gameMode));
    }

    private List<Component> buildBundleLore(
            Player player,
            GameModeAddon gameMode,
            BlueprintBundle bundle,
            UiConfig cfg,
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
        entries.add(Item.simple(GuiItems.fromConfig(
                menuItemSpec("members", "owner_entry"),
                Material.PLAYER_HEAD,
                GuiItems.plain(ownerName, NamedTextColor.GOLD),
                List.of(msg(player, "ui.role-owner")),
                false,
                island.owner(),
                Placeholder.unparsed("player", ownerName)
        )));

        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

        GuiItemSpec memberCfg = menuItemSpec("members", "entry");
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
                    .setItemProviderConstant(GuiItems.fromConfig(
                            memberCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(holder.name, NamedTextColor.AQUA), holder.lore,
                            false, member.playerId(),
                            Placeholder.unparsed("player", holder.name),
                            Placeholder.unparsed("role", roleName)))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), memberCfg);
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

        Item inviteBtn = canInvite ? configuredButton("members", "L", Material.WRITABLE_BOOK, msg(player, "ui.btn-invite"),
                List.of(msg(player, "ui.lore-invite")), true, p ->
                        openTextInput(p, msg(p, "ui.invite-title"), msg(p, "ui.invite-prompt"), "", target -> {
                            if (!target.isBlank()) {
                                p.performCommand("is invite " + target.trim());
                            }
                        }))
                : null;

        openPaginated(player, "members", resolveTitle(player, "members", "ui.members-title"), entries, inviteBtn, null,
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
            String stateKey = switch (cur) {
                case ALLOW -> "allow";
                case DENY -> "deny";
                case INHERIT -> "inherit";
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
            entries.add(configuredButton("permissions", stateKey, icon, name, lore, cur == TriState.ALLOW, p -> {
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
        Item switchRoleBtn = configuredButton(
                "permissions",
                "L",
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
        openPaginated(player, "permissions",
                resolveTitle(player, "permissions", "ui.permissions-title", Placeholder.unparsed("role", roleLabel)),
                entries, switchRoleBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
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
