package com.aether.sky.ui;
import com.aether.gui.menu.MenuRegistry;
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

    private static final List<Biome> CURATED_BIOMES = List.of(
            Biome.PLAINS, Biome.FOREST, Biome.TAIGA, Biome.JUNGLE,
            Biome.SAVANNA, Biome.DESERT, Biome.SNOWY_PLAINS, Biome.SWAMP,
            Biome.MUSHROOM_FIELDS, Biome.CHERRY_GROVE, Biome.MEADOW, Biome.BEACH,
            Biome.RIVER, Biome.DEEP_OCEAN, Biome.NETHER_WASTES, Biome.THE_END
    );

    private static final long CLICK_THROTTLE_MS = 100L;
    private static final String[] DEFAULT_MENU_RESOURCES = {
            "menus/main.yml",
            "menus/members.yml",
            "menus/settings.yml",
            "menus/permissions.yml",
            "menus/biomes.yml",
            "menus/blueprints.yml"
    };
    private final GuiSharedCache sharedCache = new GuiSharedCache();
    private final MenuRegistry menuRegistry = new MenuRegistry();
    private @Nullable DirectoryConfig<CompiledMenu> menusDirectory;
    private final Plugin plugin;
    private final AetherSkyProvider provider;
    private final @Nullable DialogAdapter dialogAdapter;
    private final @Nullable ConfigHandle<UiConfig> uiConfigHandle;
    private volatile UiConfig uiConfig;
    private final Map<UUID, Consumer<String>> chatPrompts = new ConcurrentHashMap<>();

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
            service.menusDirectory = configManager.directory(menusDir)
                    .factory(service.menuRegistry::loadAndCompile)
                    .defaults(PaperDiagnostics.resourceProvider(plugin), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, DEFAULT_MENU_RESOURCES)
                    .load();
        }
        Bukkit.getPluginManager().registerEvents(service, plugin);
        return service;
    }

    @Override
    public void reload() {
        if (menusDirectory != null) {
            try {
                menuRegistry.clearMenus();
                menusDirectory.reload();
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
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> { click.player().playSound(click.player().getLocation(), "minecraft:ui.button.click", 0.5f, 1.0f); action.accept(click.player()); })
                .build();
    }

    private Component resolveTitle(Player player, String menuId, String langKey, TagResolver... resolvers) {
        CompiledMenu compiled = menuRegistry.menu(menuId);
        if (compiled != null && compiled.spec().primaryTitle() != null && !compiled.spec().primaryTitle().isBlank()) {
            return UiItems.mm(compiled.spec().primaryTitle(), resolvers);
        }
        MenuConfig menu = uiConfig.menu(menuId);
        if (menu != null && menu.title() != null && !menu.title().isBlank()) {
            return UiItems.mm(menu.title(), resolvers);
        }
        return msg(player, langKey, resolvers);
    }

    private Item configuredButton(
            String menuId,
            String itemKey,
            Material fallbackIcon,
            Component fallbackName,
            List<Component> fallbackLore,
            boolean fallbackGlow,
            Consumer<Player> action,
            TagResolver... resolvers
    ) {
        MenuItemConfig cfg = uiConfig.menuItem(menuId, itemKey);
        return Item.builder()
                .setItemProviderConstant(UiItems.fromConfig(cfg, fallbackIcon, fallbackName, fallbackLore, fallbackGlow, null, resolvers))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> {
                    UiItems.playClickSound(click.player(), cfg);
                    action.accept(click.player());
                })
                .build();
    }

    private Item configuredHeadButton(
            String menuId,
            String itemKey,
            UUID headOwner,
            Component fallbackName,
            List<Component> fallbackLore,
            boolean fallbackGlow,
            Consumer<Player> action,
            TagResolver... resolvers
    ) {
        MenuItemConfig cfg = uiConfig.menuItem(menuId, itemKey);
        return Item.builder()
                .setItemProviderConstant(UiItems.fromConfig(cfg, Material.PLAYER_HEAD, fallbackName, fallbackLore, fallbackGlow, headOwner, resolvers))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> {
                    UiItems.playClickSound(click.player(), cfg);
                    action.accept(click.player());
                })
                .build();
    }

    private static org.bukkit.inventory.ItemStack resolveBundleItem(
            @Nullable MenuItemConfig entryCfg,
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
            return UiItems.iconButton(bundleIconSpec, fallbackIcon, fallbackTitle, fallbackLore, fallbackGlow);
        }
        return UiItems.fromConfig(entryCfg, fallbackIcon, fallbackTitle, fallbackLore, fallbackGlow, null);
    }

    private static boolean hasLayoutChar(List<String> layout, char ch) {
        for (String row : layout) {
            if (row != null && row.indexOf(ch) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static String[] sanitizeLayout(List<String> rows, List<String> fallback) {
        if (rows != null && rows.size() >= 1 && rows.size() <= 6
                && rows.stream().allMatch(r -> r != null && r.length() == 9)) {
            return rows.toArray(String[]::new);
        }
        return fallback.toArray(String[]::new);
    }

    @Override
    public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        UiConfig cfg = this.uiConfig;
        MenuConfig mainMenu = cfg.menu("main");
        PlayerProfile profile = provider.players().getOrDefault(player.getUniqueId());
        String displayName = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : provider.players().resolveName(island.owner());
        String description = island.identity().description() != null && !island.identity().description().isBlank()
                ? island.identity().description()
                : "-";

        Item border = Item.simple(UiItems.fromConfig(mainMenu != null ? mainMenu.item("#") : null,
                cfg.secondaryFillerMaterial(), Component.text(" "), List.of(), false, null));
        MenuItemConfig homeCfg = mainMenu != null ? mainMenu.item("H") : null;
        Item homeBtn = Item.builder()
                .setItemProviderConstant(UiItems.fromConfig(homeCfg, cfg.icon("home", Material.OAK_DOOR),
                        msg(player, "ui.btn-home"),
                        List.of(msg(player, "ui.lore-home"), msg(player, "ui.lore-home-actions")), false, null))
                .addClickHandler(click -> {
                    UiItems.playClickSound(click.player(), homeCfg);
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
                List.of(UiItems.plain(String.valueOf(island.membership().members().size() + 1), NamedTextColor.AQUA)),
                false, p -> openMembersMenu(p, island));
        Item permsBtn = configuredButton("main", "P", cfg.icon("perms", Material.SHIELD), msg(player, "ui.btn-permissions"),
                List.of(msg(player, "ui.lore-permissions")), false, p -> openPermissionsMenu(p, island, null));
        Item settingsBtn = configuredButton("main", "S", cfg.icon("settings", Material.COMPARATOR), msg(player, "ui.btn-settings"),
                List.of(msg(player, "ui.lore-settings")), false, p -> openSettingsMenu(p, island));
        Item warpsBtn = configuredButton("main", "W", cfg.icon("warps", Material.ENDER_PEARL), msg(player, "ui.btn-warps"),
                List.of(UiItems.plain(String.valueOf(provider.islands().getWarps(island).size()), NamedTextColor.LIGHT_PURPLE)),
                false, p -> openWarpsMenu(p, island));
        Item borderBtn = configuredButton("main", "B", cfg.icon("border", Material.BEACON), msg(player, "ui.btn-border"),
                List.of(UiItems.plain(profile.effectiveBorderColor().name(), NamedTextColor.AQUA)),
                false, p -> openBorderMenu(p, island));
        Item biomeBtn = configuredButton("main", "G", cfg.icon("biome", Material.GRASS_BLOCK), msg(player, "ui.btn-biome"),
                List.of(msg(player, "ui.lore-biome")), false, p -> openBiomeMenu(p, island));
        long activeCoops = island.membership().coops().stream()
                .filter(c -> !c.isExpired(Instant.now())).count();
        Item coopsBtn = configuredButton("main", "O", cfg.icon("coops", Material.CLOCK), msg(player, "ui.btn-coops"),
                List.of(UiItems.plain(String.valueOf(activeCoops), NamedTextColor.GREEN), msg(player, "ui.lore-coops")),
                false, p -> openCoopsMenu(p, island));
        Item visitorsBtn = configuredButton("main", "V", cfg.icon("visitors", Material.COMPASS), msg(player, "ui.btn-visitors"),
                List.of(msg(player, "ui.lore-visitors")), false, p -> openVisitorsMenu(p, island));
        Item bansBtn = configuredButton("main", "X", cfg.icon("banlist", Material.IRON_BARS), msg(player, "ui.btn-bans"),
                List.of(UiItems.plain(String.valueOf(island.membership().banned().size()), NamedTextColor.RED)),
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

        MenuItemConfig renameCfg = mainMenu != null ? mainMenu.item("N") : null;
        Item renameBtn = Item.builder()
                .setItemProviderConstant(UiItems.fromConfig(renameCfg, cfg.icon("rename", Material.NAME_TAG),
                        msg(player, "ui.btn-rename"),
                        List.of(UiItems.plain(displayName, NamedTextColor.GOLD),
                                UiItems.plain(description, NamedTextColor.GRAY),
                                msg(player, "ui.lore-rename-desc")), false, null))
                .addClickHandler(click -> {
                    UiItems.playClickSound(click.player(), renameCfg);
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
            paneBuilder.addIngredient('=', Item.simple(UiItems.fromConfig(mainMenu != null ? mainMenu.item("=") : null,
                    cfg.secondaryFillerMaterial(), Component.text(" "), List.of(), false, null)));
        }
        if (hasLayoutChar(sanitizedList, '.')) {
            paneBuilder.addIngredient('.', border);
        }

        Window.builder(paneBuilder.build())
                .setTitle(resolveTitle(player, "main", "ui.main-title", Placeholder.unparsed("island", displayName)))
                .open(player);
    }

    private void openPaginated(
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
                uiConfig.menu(menuId), compiled != null ? compiled.spec() : null,
                uiConfig.fillerMaterial(), msg(player, "ui.btn-back"), msg(player, "ui.btn-close"));
    }

    private void sendAsyncError(Player player, Throwable err) {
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
                Component title = UiItems.mm(bundle.displayName());
                List<Component> lore = buildBundleLore(player, gameMode, bundle, cfg, true);
                boolean unlocked = !bundle.requirePermission()
                        || player.hasPermission("aethersky.admin.bypass")
                        || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
                MenuItemConfig entryCfg = cfg.menuItem("create", unlocked ? "entry" : "locked_entry");
                entries.add(Item.builder()
                        .setItemProviderConstant(resolveBundleItem(
                                entryCfg, bundle.icon(), icon, title, lore, "default".equalsIgnoreCase(bundle.id())))
                        .addClickHandler(click -> {
                            UiItems.playClickSound(click.player(), entryCfg);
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
                            UiItems.plain(key, NamedTextColor.GREEN),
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
            Component title = UiItems.mm(bundle.displayName());
            List<Component> lore = buildBundleLore(player, gameMode, bundle, cfg, false);
            boolean unlocked = !bundle.requirePermission()
                    || player.hasPermission("aethersky.admin.bypass")
                    || player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()));
            MenuItemConfig entryCfg = cfg.menuItem("reset", unlocked ? "entry" : "locked_entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(resolveBundleItem(
                            entryCfg, bundle.icon(), fallback, title, lore, "default".equalsIgnoreCase(bundle.id())))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), entryCfg);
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
            lore.add(UiItems.mm(line));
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
        entries.add(Item.simple(UiItems.fromConfig(
                uiConfig.menuItem("members", "owner_entry"),
                Material.PLAYER_HEAD,
                UiItems.plain(ownerName, NamedTextColor.GOLD),
                List.of(msg(player, "ui.role-owner")),
                false,
                island.owner(),
                Placeholder.unparsed("player", ownerName)
        )));

        List<IslandRole> roles = new ArrayList<>(island.membership().roles());
        roles.sort(Comparator.comparingInt(IslandRole::priority).reversed());

        MenuItemConfig memberCfg = uiConfig.menuItem("members", "entry");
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
                    .setItemProviderConstant(UiItems.fromConfig(
                            memberCfg, Material.PLAYER_HEAD,
                            UiItems.plain(holder.name, NamedTextColor.AQUA), holder.lore,
                            false, member.playerId(),
                            Placeholder.unparsed("player", holder.name),
                            Placeholder.unparsed("role", roleName)))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), memberCfg);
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
                    : UiItems.plain(perm.key().value(), NamedTextColor.WHITE);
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
            entries.add(configuredButton("settings", cur ? "enabled" : "disabled",
                    cur ? Material.LIME_CONCRETE : Material.RED_CONCRETE, name, lore, cur, p -> {
                if (!canEdit) {
                    return;
                }
                provider.islands().setSetting(island, setting, !cur).thenRun(() ->
                        p.getScheduler().run(plugin, t -> openSettingsMenu(p, island), null));
            }));
        }
        openPaginated(player, "settings", resolveTitle(player, "settings", "ui.settings-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openWarpsMenu(Player player, @Nullable Island island) {
        boolean canManageWarps = island != null && canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<IslandWarp> list = new ArrayList<>(
                island != null ? provider.islands().getWarps(island) : provider.islands().allPublicWarps()
        );
        list.sort(Comparator.comparing(IslandWarp::name, String.CASE_INSENSITIVE_ORDER));
        List<Item> entries = new ArrayList<>(list.size());
        for (IslandWarp warp : list) {
            String ownerName = provider.spatial().getIslandById(warp.islandId())
                    .map(isl -> provider.players().resolveName(isl.owner()))
                    .orElse("Unknown");
            List<Component> lore = new ArrayList<>();
            lore.add(UiItems.plain(ownerName, NamedTextColor.GRAY));
            lore.add(msg(player, warp.isPublic() ? "ui.warp-public" : "ui.warp-private"));
            if (canManageWarps) {
                lore.add(msg(player, "ui.lore-warp-manage"));
            }
            MenuItemConfig warpCfg = uiConfig.menuItem("warps", warp.isPublic() ? "entry" : "private_entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.fromConfig(
                            warpCfg,
                            warp.isPublic() ? Material.ENDER_EYE : Material.ENDER_PEARL,
                            UiItems.plain(warp.name(), NamedTextColor.LIGHT_PURPLE),
                            lore,
                            warp.isPublic(),
                            null,
                            Placeholder.unparsed("warp", warp.name()),
                            Placeholder.unparsed("owner", ownerName)))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), warpCfg);
                        Player p = click.player();
                        if (canManageWarps && click.clickType().isShiftClick()) {
                            openConfirm(p, msg(p, "ui.confirm-delete-warp-title"),
                                    msg(p, "ui.confirm-delete-warp-body", Placeholder.unparsed("warp", warp.name())),
                                    () -> provider.islands().deleteWarp(island, warp.name()).whenComplete((ok, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    }));
                            return;
                        }
                        if (canManageWarps && click.clickType().isRightClick()) {
                            provider.islands().setWarp(island, warp.name(), warp.location(), !warp.isPublic())
                                    .whenComplete((w, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    });
                            return;
                        }
                        p.closeInventory();
                        provider.teleports().teleportWithWarmup(p,
                                () -> provider.teleports().teleportSafe(p, warp.location()));
                    })
                    .build());
        }
        Item addWarpBtn = canManageWarps
                ? configuredButton("warps", "L", Material.ANVIL, msg(player, "ui.btn-add-warp"),
                        List.of(msg(player, "ui.lore-add-warp")), true, p ->
                                openTextInput(p, msg(p, "ui.warp-create-title"), msg(p, "ui.warp-create-prompt"), "", name -> {
                                    if (name.isBlank()) {
                                        return;
                                    }
                                    if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                                        provider.messages().send(p, "ui.must-stand-inside");
                                        return;
                                    }
                                    IslandPoint here = IslandPoint.of(p.getLocation());
                                    provider.islands().setWarp(island, name.trim(), here, true).whenComplete((w, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(plugin, t -> sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    });
                                }))
                : null;
        Item switchGlobalBtn = island != null
                ? configuredButton("warps", "R", Material.COMPASS, msg(player, "ui.btn-public-warps"),
                        List.of(), false, p -> openWarpsMenu(p, null))
                : null;

        openPaginated(player, "warps",
                resolveTitle(player, "warps", island != null ? "ui.warps-title" : "ui.public-warps-title"),
                entries, addWarpBtn, switchGlobalBtn,
                island != null ? () -> openMainPanel(player, island, resolveGameMode(island)) : null);
    }

    @Override
    public void openBorderMenu(Player player, Island island) {
        UiConfig cfg = this.uiConfig;
        MenuConfig borderMenu = cfg.menu("border");
        PlayerProfile cur = provider.players().getOrDefault(player.getUniqueId());
        Item filler = Item.simple(UiItems.fromConfig(borderMenu != null ? borderMenu.item("#") : null,
                cfg.fillerMaterial(), Component.text(" "), List.of(), false, null));

        Item blueBtn = borderColorButton(player, island, BorderColor.BLUE, "1", Material.BLUE_STAINED_GLASS, cur);
        Item greenBtn = borderColorButton(player, island, BorderColor.GREEN, "2", Material.GREEN_STAINED_GLASS, cur);
        Item redBtn = borderColorButton(player, island, BorderColor.RED, "3", Material.RED_STAINED_GLASS, cur);
        Item offBtn = borderColorButton(player, island, BorderColor.OFF, "4", Material.BARRIER, cur);
        Item radiusLink = configuredButton("border", "D", cfg.icon("radius", Material.PISTON), msg(player, "ui.btn-radius"),
                List.of(msg(player, "ui.lore-radius",
                        Placeholder.unparsed("radius", String.valueOf(island.geometry().protectionRadius())),
                        Placeholder.unparsed("max_radius", String.valueOf(island.geometry().maxRadius())),
                        Placeholder.unparsed("diameter", String.valueOf(island.geometry().protectionRadius() * 2 + 1)))),
                false, p -> openRadiusMenu(p, island));
        Item backBtn = configuredButton("border", "B", Material.ARROW, msg(player, "ui.btn-back"),
                List.of(), false, p -> openMainPanel(p, island, resolveGameMode(island)));

        String[] layout = sanitizeLayout(
                borderMenu != null ? borderMenu.layout() : List.of(),
                List.of("#########", "#.1.2.3.#", "##4###D##", "####B####"));
        Pane.Builder<NormalPane, ?> pane = Pane.builder(sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('1', blueBtn)
                .addIngredient('2', greenBtn)
                .addIngredient('3', redBtn)
                .addIngredient('4', offBtn)
                .addIngredient('D', radiusLink)
                .addIngredient('B', backBtn);
        if (hasLayoutChar(List.of(layout), '.')) {
            pane.addIngredient('.', Item.simple(UiItems.fromConfig(borderMenu != null ? borderMenu.item(".") : null,
                    cfg.fillerMaterial(), Component.text(" "), List.of(), false, null)));
        }

        Window.builder(pane.build()).setTitle(resolveTitle(player, "border", "ui.border-title")).open(player);
    }

    @Override
    public void openRadiusMenu(Player player, Island island) {
        UiConfig cfg = this.uiConfig;
        MenuConfig radiusMenu = cfg.menu("radius");
        RadiusBounds bounds = provider.islands().radiusBounds(island);
        int current = island.geometry().protectionRadius();
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_BORDER);

        Item filler = Item.simple(UiItems.fromConfig(radiusMenu != null ? radiusMenu.item("#") : null,
                cfg.fillerMaterial(), Component.text(" "), List.of(), false, null));
        double stepUnitCost = current < bounds.max() ? provider.islands().radiusChangeCost(island, current + 1) : 0.0;
        List<Component> infoLore = new ArrayList<>();
        infoLore.add(msg(player, "ui.radius-info-current",
                Placeholder.unparsed("radius", String.valueOf(current)),
                Placeholder.unparsed("diameter", String.valueOf(current * 2 + 1))));
        infoLore.add(msg(player, "ui.radius-info-bounds",
                Placeholder.unparsed("min", String.valueOf(bounds.min())),
                Placeholder.unparsed("initial", String.valueOf(bounds.initial())),
                Placeholder.unparsed("max", String.valueOf(bounds.max()))));
        infoLore.add(msg(player, "ui.radius-info-remaining",
                Placeholder.unparsed("remaining", String.valueOf(Math.max(0, bounds.max() - current)))));
        if (stepUnitCost > 0.0) {
            infoLore.add(msg(player, "ui.radius-info-cost", Placeholder.unparsed("cost", formatMoney(stepUnitCost))));
        } else {
            infoLore.add(msg(player, "ui.radius-info-free"));
        }
        Item infoBtn = Item.simple(UiItems.fromConfig(radiusMenu != null ? radiusMenu.item("I") : null,
                cfg.icon("radius", Material.BEACON),
                msg(player, "ui.radius-info-title"), infoLore, true, null));

        Item sub16 = radiusStepButton(player, island, bounds, -16, "-16", "1", Material.RED_CONCRETE, canEdit);
        Item sub5 = radiusStepButton(player, island, bounds, -5, "-5", "2", Material.ORANGE_CONCRETE, canEdit);
        Item sub1 = radiusStepButton(player, island, bounds, -1, "-1", "3", Material.YELLOW_CONCRETE, canEdit);
        Item add1 = radiusStepButton(player, island, bounds, 1, "+1", "4", Material.LIME_CONCRETE, canEdit);
        Item add5 = radiusStepButton(player, island, bounds, 5, "+5", "5", Material.GREEN_CONCRETE, canEdit);
        Item add16 = radiusStepButton(player, island, bounds, 16, "+16", "6", Material.EMERALD_BLOCK, canEdit);
        Item maxBtn = radiusTargetButton(player, island, bounds, bounds.max(),
                msg(player, "ui.radius-max-btn", Placeholder.unparsed("max", String.valueOf(bounds.max()))),
                "M", Material.GOLD_BLOCK, canEdit);

        Item customBtn = configuredButton("radius", "C", Material.ANVIL, msg(player, "ui.radius-custom-btn"),
                List.of(canEdit ? msg(player, "ui.lore-click-toggle") : msg(player, "ui.lore-read-only")),
                false, p -> {
                    if (!canEdit) {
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
                                applyRadiusFromUi(p, island, bounds, parsed);
                            });
                });

        Item backBtn = configuredButton("radius", "B", Material.ARROW, msg(player, "ui.btn-back"),
                List.of(), false, p -> openMainPanel(p, island, resolveGameMode(island)));

        String[] layout = sanitizeLayout(
                radiusMenu != null ? radiusMenu.layout() : List.of(),
                List.of("####I####", "#123.456#", "##C###M##", "####B####"));
        Pane.Builder<NormalPane, ?> pane = Pane.builder(sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('I', infoBtn)
                .addIngredient('1', sub16)
                .addIngredient('2', sub5)
                .addIngredient('3', sub1)
                .addIngredient('4', add1)
                .addIngredient('5', add5)
                .addIngredient('6', add16)
                .addIngredient('C', customBtn)
                .addIngredient('M', maxBtn)
                .addIngredient('B', backBtn);
        if (hasLayoutChar(List.of(layout), '.')) {
            pane.addIngredient('.', Item.simple(UiItems.fromConfig(radiusMenu != null ? radiusMenu.item(".") : null,
                    cfg.fillerMaterial(), Component.text(" "), List.of(), false, null)));
        }

        Window.builder(pane.build()).setTitle(resolveTitle(player, "radius", "ui.radius-title")).open(player);
    }

    private Item radiusStepButton(
            Player viewer, Island island, RadiusBounds bounds, int delta, String label, String itemKey, Material activeMat, boolean canEdit
    ) {
        int current = island.geometry().protectionRadius();
        int target = bounds.clamp(current + delta);
        return radiusTargetButton(viewer, island, bounds, target,
                msg(viewer, "ui.radius-step-btn",
                        Placeholder.unparsed("label", label),
                        Placeholder.unparsed("target", String.valueOf(target))),
                itemKey, activeMat, canEdit);
    }

    private Item radiusTargetButton(
            Player viewer, Island island, RadiusBounds bounds, int target, Component title, String itemKey, Material activeMat, boolean canEdit
    ) {
        int current = island.geometry().protectionRadius();
        boolean unchanged = target == current;
        double cost = provider.islands().radiusChangeCost(island, target);
        List<Component> lore = new ArrayList<>();
        lore.add(msg(viewer, "ui.radius-target-lore",
                Placeholder.unparsed("diameter", String.valueOf(target * 2 + 1))));
        if (cost > 0.0) {
            lore.add(msg(viewer, "ui.radius-cost-lore", Placeholder.unparsed("cost", formatMoney(cost))));
        }
        if (unchanged) {
            lore.add(msg(viewer, "ui.radius-limit-reached", Placeholder.unparsed("target", String.valueOf(target))));
        } else if (!canEdit) {
            lore.add(msg(viewer, "ui.lore-read-only"));
        }
        return configuredButton("radius", itemKey, unchanged ? Material.GRAY_DYE : activeMat, title, lore, false, p -> {
            if (!canEdit) {
                provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            if (unchanged) {
                return;
            }
            applyRadiusFromUi(p, island, bounds, target);
        }, Placeholder.unparsed("target", String.valueOf(target)));
    }

    private void applyRadiusFromUi(Player player, Island island, RadiusBounds bounds, int target) {
        if (!bounds.contains(target)) {
            provider.messages().send(player, "ui.radius-out-of-range",
                    Placeholder.unparsed("min", String.valueOf(bounds.min())),
                    Placeholder.unparsed("max", String.valueOf(bounds.max())));
            return;
        }
        provider.islands().setProtectionRadius(island, target).whenComplete((v, err) -> {
            if (err != null) {
                player.getScheduler().run(plugin, t -> sendAsyncError(player, err), null);
                return;
            }
            player.getScheduler().run(plugin, t -> {
                int applied = island.geometry().protectionRadius();
                provider.messages().send(player, "ui.radius-updated",
                        Placeholder.unparsed("radius", String.valueOf(applied)),
                        Placeholder.unparsed("max", String.valueOf(bounds.max())),
                        Placeholder.unparsed("diameter", String.valueOf(applied * 2 + 1)));
                if (provider.visuals().overlays().isAvailable() && player.getLocation().getWorld() != null) {
                    var w = player.getLocation().getWorld();
                    int cx = island.geometry().centerX();
                    int cz = island.geometry().centerZ();
                    int py = player.getLocation().getBlockY();
                    provider.visuals().overlays().showCuboid(
                            player,
                            "radius_preview",
                            new org.bukkit.Location(w, cx - applied, py - 4, cz - applied),
                            new org.bukkit.Location(w, cx + applied + 1, py + 16, cz + applied + 1),
                            Material.LIME_STAINED_GLASS,
                            null,
                            Component.text((applied * 2 + 1) + "x" + (applied * 2 + 1), NamedTextColor.GREEN),
                            100L
                    );
                }
                openRadiusMenu(player, island);
            }, null);
        });
    }

    @Override
    public void openHomesMenu(Player player, Island island) {
        UiConfig cfg = this.uiConfig;
        boolean canManageHomes = canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Map.Entry<String, IslandPoint>> sorted = new ArrayList<>(island.geometry().homes().entrySet());
        sorted.sort((a, b) -> {
            boolean ad = "default".equalsIgnoreCase(a.getKey());
            boolean bd = "default".equalsIgnoreCase(b.getKey());
            if (ad != bd) {
                return ad ? -1 : 1;
            }
            return a.getKey().compareToIgnoreCase(b.getKey());
        });

        List<Item> entries = new ArrayList<>(sorted.size());
        for (Map.Entry<String, IslandPoint> entry : sorted) {
            String homeName = entry.getKey();
            IslandPoint pt = entry.getValue();
            boolean isDefault = "default".equalsIgnoreCase(homeName);
            List<Component> lore = new ArrayList<>();
            lore.add(UiItems.plain(String.format(Locale.ROOT, "%s (%d, %d, %d)",
                    pt.worldName(), (int) Math.floor(pt.x()), (int) Math.floor(pt.y()), (int) Math.floor(pt.z())),
                    NamedTextColor.GRAY));
            if (isDefault) {
                lore.add(msg(player, "ui.lore-home-default-only"));
            } else if (canManageHomes) {
                lore.add(msg(player, "ui.home-right-manage"));
            }
            MenuItemConfig homeEntryCfg = cfg.menuItem("homes", isDefault ? "main_entry" : "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.fromConfig(
                            homeEntryCfg,
                            isDefault ? Material.RED_BED : Material.LIGHT_BLUE_BED,
                            UiItems.plain(homeName, isDefault ? NamedTextColor.GOLD : NamedTextColor.AQUA),
                            lore, isDefault, null, Placeholder.unparsed("home", homeName)))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), homeEntryCfg);
                        Player p = click.player();
                        if (!isDefault && canManageHomes && click.clickType().isShiftClick()) {
                            openConfirm(p, msg(p, "ui.confirm-delete-home-title"),
                                    msg(p, "ui.confirm-delete-home-body", Placeholder.unparsed("home", homeName)),
                                    () -> provider.islands().deleteHome(island, homeName).whenComplete((ok, err) ->
                                            p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null)));
                            return;
                        }
                        if (!isDefault && canManageHomes && click.clickType().isRightClick()) {
                            openTextInput(p, msg(p, "ui.home-rename-title", Placeholder.unparsed("home", homeName)),
                                    msg(p, "ui.home-rename-prompt"), homeName, newName -> {
                                        if (!newName.isBlank()) {
                                            provider.islands().renameHome(island, homeName, newName.trim())
                                                    .whenComplete((ok, err) ->
                                                            p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null));
                                        }
                                    });
                            return;
                        }
                        p.closeInventory();
                        provider.teleports().teleportWithWarmup(p,
                                () -> provider.teleports().teleportToIsland(p, island, homeName));
                    })
                    .build());
        }

        Item addHomeBtn = canManageHomes
                ? configuredButton("homes", "L", cfg.icon("homes", Material.LIME_BED), msg(player, "ui.btn-add-home"),
                        List.of(msg(player, "ui.lore-add-home")), true, p ->
                                openTextInput(p, msg(p, "ui.home-create-title"), msg(p, "ui.home-create-prompt"), "", name -> {
                                    if (name.isBlank()) {
                                        return;
                                    }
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
                                }))
                : null;
        Item resetHomesBtn = canManageHomes
                ? configuredButton("homes", "R", Material.TNT, msg(player, "ui.btn-reset-homes"),
                        List.of(msg(player, "ui.lore-reset-homes")), false, p ->
                                openConfirm(p, msg(p, "ui.confirm-reset-homes-title"),
                                        msg(p, "ui.confirm-reset-homes-body"),
                                        () -> provider.islands().resetHomesToDefault(island).whenComplete((v, err) ->
                                                p.getScheduler().run(plugin, t -> openHomesMenu(p, island), null))))
                : null;

        openPaginated(player, "homes", resolveTitle(player, "homes", "ui.homes-title"), entries, addHomeBtn, resetHomesBtn,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    private String formatMoney(double amount) {
        return provider.economy().isAvailable()
                ? provider.economy().format(amount)
                : String.format(Locale.ROOT, "%.2f", amount);
    }

    private Item borderColorButton(Player viewer, Island island, BorderColor color, String itemKey, Material icon, PlayerProfile cur) {
        boolean active = color == BorderColor.OFF ? !cur.borderEnabled() : (cur.borderEnabled() && cur.borderColor() == color);
        return configuredButton("border", itemKey, icon, UiItems.plain(color.name(), NamedTextColor.AQUA),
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
        UiConfig cfg = this.uiConfig;
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Biome> biomes = resolveConfiguredBiomes(cfg);
        List<Item> entries = new ArrayList<>();
        for (Biome biome : biomes) {
            entries.add(configuredButton("biome", "entry", cfg.biomeIcon(biome),
                    UiItems.plain(biome.getKey().getKey(), NamedTextColor.GREEN),
                    List.of(canEdit ? msg(player, "ui.lore-click-biome") : msg(player, "ui.lore-read-only")),
                    false, p -> {
                        if (!canEdit) {
                            provider.messages().send(p, "addon.error-no-perm");
                            return;
                        }
                        p.closeInventory();
                        provider.islands().setBiome(island, biome).whenComplete((v, err) ->
                                p.getScheduler().run(plugin, t -> {
                                    if (err != null) {
                                        sendAsyncError(p, err);
                                    } else {
                                        provider.messages().send(p, "ui.biome-applied",
                                                Placeholder.unparsed("biome", biome.getKey().getKey()));
                                    }
                                }, null));
                    }, Placeholder.unparsed("biome", biome.getKey().getKey())));
        }
        openPaginated(player, "biome", resolveTitle(player, "biome", "ui.biome-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    private static List<Biome> resolveConfiguredBiomes(UiConfig cfg) {
        var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
        List<Biome> resolved = new ArrayList<>();
        for (String key : cfg.curatedBiomes()) {
            if (key == null || key.isBlank()) {
                continue;
            }
            NamespacedKey ns = NamespacedKey.fromString(key.trim().toLowerCase(Locale.ROOT));
            Biome b = ns != null ? reg.get(ns) : null;
            if (b != null) {
                resolved.add(b);
            }
        }
        return resolved.isEmpty() ? CURATED_BIOMES : resolved;
    }

    @Override
    public void openCoopsMenu(Player player, Island island) {
        boolean canEdit = canManage(player, island, BuiltInPermissions.MANAGE_ROLES)
                || canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        Instant now = Instant.now();
        List<Item> entries = new ArrayList<>();
        for (IslandCoop coop : island.membership().coops()) {
            if (coop.isExpired(now)) {
                continue;
            }
            String name = provider.players().resolveName(coop.playerId());
            List<Component> lore = new ArrayList<>();
            if (coop.expiresAt() != null) {
                long mins = Math.max(1L, Duration.between(now, coop.expiresAt()).toMinutes());
                lore.add(UiItems.plain(mins + "m remaining", NamedTextColor.AQUA));
            } else {
                lore.add(UiItems.plain("Permanent (until revoked)", NamedTextColor.AQUA));
            }
            if (canEdit) {
                lore.add(msg(player, "ui.lore-coop-extend"));
                lore.add(msg(player, "ui.lore-coop-revoke"));
            } else {
                lore.add(msg(player, "ui.lore-read-only"));
            }
            MenuItemConfig coopCfg = uiConfig.menuItem("coops", "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.fromConfig(coopCfg, Material.PLAYER_HEAD,
                            UiItems.plain(name, NamedTextColor.GREEN), lore, false, coop.playerId(),
                            Placeholder.unparsed("player", name)))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), coopCfg);
                        if (!canEdit) {
                            return;
                        }
                        Player actor = click.player();
                        if (click.clickType().isShiftClick()) {
                            provider.islands().removeCoop(island, coop.playerId()).thenRun(() ->
                                    actor.getScheduler().run(plugin, t -> openCoopsMenu(actor, island), null));
                            return;
                        }
                        Duration currentRemaining = coop.expiresAt() != null
                                ? Duration.between(Instant.now(), coop.expiresAt())
                                : Duration.ofMinutes(30);
                        Duration nextDuration = (currentRemaining.isNegative() ? Duration.ZERO : currentRemaining)
                                .plusMinutes(30);
                        CoopGrantOptions nextOpts = new CoopGrantOptions(
                                coop.templateId(),
                                nextDuration,
                                coop.revokeOnOwnerOffline(),
                                coop.revokeOnAllMembersOffline(),
                                coop.revokeOnCoopOffline()
                        );
                        provider.islands().updateCoop(island, coop.playerId(), nextOpts).thenRun(() ->
                                actor.getScheduler().run(plugin, t -> openCoopsMenu(actor, island), null));
                    })
                    .build());
        }
        Item addCoopBtn = canEdit
                ? configuredButton("coops", "L", Material.WRITABLE_BOOK, msg(player, "ui.btn-add-coop"),
                        List.of(msg(player, "ui.lore-add-coop")), true, p ->
                                openTextInput(p, msg(p, "ui.coop-add-title"), msg(p, "ui.coop-add-prompt"), "", target -> {
                                    if (!target.isBlank()) {
                                        p.performCommand("is coop add " + target.trim());
                                    }
                                }))
                : null;
        openPaginated(player, "coops", resolveTitle(player, "coops", "ui.coops-title"), entries, addCoopBtn, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openTemplatesMenu(Player player, Island island) {
        List<PermissionTemplate> templates = new ArrayList<>();
        templates.addAll(provider.templates().listPresets());
        templates.addAll(provider.templates().listOwnerTemplates(island.owner()));
        List<Item> entries = new ArrayList<>();
        for (PermissionTemplate tpl : templates) {
            boolean isServer = tpl.source() == TemplateSource.SERVER_PRESET;
            Material icon = isServer ? Material.WRITABLE_BOOK : Material.BOOK;
            List<Component> lore = List.of(
                    UiItems.plain("Key: " + tpl.key(), NamedTextColor.GRAY),
                    UiItems.plain("Scope: " + tpl.scope().name() + " | Entries: " + tpl.entries().size(), NamedTextColor.AQUA),
                    msg(player, "ui.lore-template-inspect")
            );
            entries.add(configuredButton("templates", isServer ? "preset_entry" : "entry", icon,
                    UiItems.plain(tpl.displayName(), isServer ? NamedTextColor.GOLD : NamedTextColor.GREEN),
                    lore, isServer, p -> {
                        p.closeInventory();
                        p.performCommand("is template info " + tpl.key());
                    }, Placeholder.unparsed("key", tpl.key()), Placeholder.unparsed("name", tpl.displayName())));
        }
        openPaginated(player, "templates", resolveTitle(player, "templates", "ui.templates-title"), entries, null, null,
                () -> openMainPanel(player, island, resolveGameMode(island)));
    }

    @Override
    public void openBansMenu(Player player, Island island) {
        boolean canBan = canManage(player, island, BuiltInPermissions.BAN_PLAYER);
        List<Item> entries = new ArrayList<>();
        for (UUID bannedId : island.membership().banned()) {
            String name = provider.players().resolveName(bannedId);
            entries.add(configuredHeadButton("bans", "entry", bannedId, UiItems.plain(name, NamedTextColor.RED),
                    List.of(canBan ? msg(player, "ui.lore-click-unban") : msg(player, "ui.lore-read-only")),
                    false, p -> {
                        if (!canBan) {
                            return;
                        }
                        openConfirm(p, msg(p, "ui.confirm-unban-title"),
                                msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name)), () ->
                                        provider.islands().unbanPlayer(island, bannedId).thenRun(() ->
                                                p.getScheduler().run(plugin, t -> openBansMenu(p, island), null)));
                    }, Placeholder.unparsed("player", name)));
        }
        Item addBanBtn = canBan
                ? configuredButton("bans", "L", Material.ANVIL, msg(player, "ui.btn-add-ban"),
                        List.of(msg(player, "ui.lore-add-ban")), true, p ->
                                openTextInput(p, msg(p, "ui.ban-add-title"), msg(p, "ui.ban-add-prompt"), "", target -> {
                                    if (!target.isBlank()) {
                                        p.performCommand("is ban " + target.trim());
                                    }
                                }))
                : null;
        openPaginated(player, "bans", resolveTitle(player, "bans", "ui.bans-title"), entries, addBanBtn, null,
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
            MenuItemConfig visitorCfg = uiConfig.menuItem("visitors", "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(UiItems.fromConfig(visitorCfg, Material.PLAYER_HEAD,
                            UiItems.plain(online.getName(), NamedTextColor.YELLOW),
                            canManage ? List.of(msg(player, "ui.lore-visitor-expel"), msg(player, "ui.lore-visitor-ban"))
                                    : List.of(msg(player, "ui.lore-read-only")),
                            false, online.getUniqueId(), Placeholder.unparsed("player", online.getName())))
                    .addClickHandler(click -> {
                        UiItems.playClickSound(click.player(), visitorCfg);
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
                ? configuredButton("visitors", allowVisitors ? "L" : "L_locked",
                        allowVisitors ? Material.OAK_FENCE_GATE : Material.IRON_DOOR,
                        msg(player, allowVisitors ? "ui.visitors-open" : "ui.visitors-locked"),
                        List.of(msg(player, "ui.lore-click-toggle")), !allowVisitors, p ->
                                provider.islands().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors).thenRun(() ->
                                        p.getScheduler().run(plugin, t -> openVisitorsMenu(p, island), null)))
                : null;
        Item expelAllBtn = canManage
                ? configuredButton("visitors", "R", Material.TNT, msg(player, "ui.btn-expel-all"),
                        List.of(msg(player, "ui.lore-expel-all")), false, p ->
                                provider.islands().evacuateVisitors(island).thenAccept(count ->
                                        p.getScheduler().run(plugin, t -> {
                                            provider.messages().send(p, "ui.visitors-expelled-all",
                                                    Placeholder.unparsed("count", String.valueOf(count)));
                                            openVisitorsMenu(p, island);
                                        }, null)))
                : null;
        openPaginated(player, "visitors", resolveTitle(player, "visitors", "ui.visitors-title"), entries, lockBtn, expelAllBtn,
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
        MenuConfig confirmMenu = uiConfig.menu("confirm");
        Item filler = Item.simple(UiItems.fromConfig(confirmMenu != null ? confirmMenu.item("#") : null,
                uiConfig.fillerMaterial(), Component.text(" "), List.of(), false, null));
        Item yesBtn = configuredButton("confirm", "Y", Material.LIME_WOOL, msg(player, "ui.confirm-yes"), List.of(body), true, p -> {
            p.closeInventory();
            onConfirm.run();
        });
        Item noBtn = configuredButton("confirm", "N", Material.RED_WOOL, msg(player, "ui.confirm-no"), List.of(), false, Player::closeInventory);
        String[] layout = sanitizeLayout(
                confirmMenu != null ? confirmMenu.layout() : List.of(),
                List.of("#########", "##Y###N##", "#########"));
        NormalPane pane = Pane.builder(sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('Y', yesBtn)
                .addIngredient('N', noBtn)
                .build();
        Component resolvedTitle = confirmMenu != null && confirmMenu.title() != null && !confirmMenu.title().isBlank()
                ? UiItems.mm(confirmMenu.title(), Placeholder.component("title", title))
                : title;
        Window.builder(pane).setTitle(resolvedTitle).open(player);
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
