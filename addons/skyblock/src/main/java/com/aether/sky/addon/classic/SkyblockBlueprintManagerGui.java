package com.aether.sky.addon.classic;

import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.MenuAction;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.menu.MenuSpec;
import com.aether.gui.menu.PaginatedMenuBuilder;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.pane.Structure;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * In-game visual blueprint bundle manager for {@code AS-skyblock} built on Sparrow-UI,
 * {@link PaginatedMenuBuilder}, and declarative {@code menus/*.yml} actions via {@link MenuRegistry}.
 */
final class SkyblockBlueprintManagerGui {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final long CLICK_THROTTLE_MS = 100L;
    private static final Pattern VALID_SCHEM_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final List<String> DEFAULT_EDITOR_LAYOUT = List.of(
            "####F####",
            "#NIOHECP#",
            "#SUDGYVA#",
            "#WKTJ####",
            "#########",
            "Q###M###B"
    );
    private static final Set<Character> EDITOR_SYMBOLS = Set.of(
            '#', 'F', 'N', 'I', 'O', 'H', 'E', 'C', 'P', 'S', 'U', 'D', 'G', 'Y', 'V', 'A', 'W', 'K', 'T', 'J', 'Q', 'M', 'B'
    );

    private final AddonContext ctx;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;

    SkyblockBlueprintManagerGui(AddonContext ctx, ClassicSkyblockAddon addon) {
        this.ctx = ctx;
        this.addon = addon;
        this.api = ctx.api();
        registerActions(addon.menuRegistry());
    }

    private void registerActions(MenuRegistry registry) {
        registry.registerAction("edit-bundle", (click, session) -> {
            Player p = click.player();
            String id = session.attribute("bundleId");
            if (p.hasPermission("aethersky.admin") && id != null) openEditor(p, id);
        });
        registry.registerAction("preview-bundle", (click, session) -> {
            Player p = click.player();
            String id = session.attribute("bundleId");
            if (!p.hasPermission("aethersky.admin") || id == null) return;
            p.closeInventory();
            addon.blueprintBundle(id).ifPresent(b ->
                    api.blueprints().startPreviewDetailed(p, addon, b)
                            .thenAccept(res -> sendPreviewFeedback(p, b, res)));
        });
        registry.registerAction("new-bundle", (click, session) -> {
            Player p = click.player();
            if (!p.hasPermission("aethersky.admin")) return;
            p.closeInventory();
            api.ui().openTextInput(p,
                    addon.messages().render(p.locale(), "blueprint-gui.new-id-title"),
                    addon.messages().render(p.locale(), "blueprint-gui.new-id-prompt"),
                    "",
                    raw -> {
                        String id = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase(Locale.ROOT);
                        if (id.isEmpty()) {
                            openList(p);
                            return;
                        }
                        if (!addon.blueprintsConfig().bundles().containsKey(id)) {
                            ClassicBlueprintsConfig.BundleEntry created = ClassicBlueprintsConfig.defaultsFor(addon.config())
                                    .bundles().get("default");
                            ClassicBlueprintsConfig.BundleEntry clean = new ClassicBlueprintsConfig.BundleEntry(
                                    "<aqua><bold>" + id + "</bold></aqua>",
                                    List.of("<gray>Custom starter blueprint: " + id),
                                    "GRASS_BLOCK", -1,
                                    created != null ? created.overworld() : addon.config().defaultSchematic(),
                                    null, null, false, null, 0.0, 0, true,
                                    0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                                    true, true, true, 0, List.of(), 0, 0, null, null, null
                            );
                            addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withBundle(id, clean));
                        }
                        openEditor(p, id);
                    });
        });
        registry.registerAction("reload-bundles", (click, session) -> {
            Player p = click.player();
            if (!p.hasPermission("aethersky.admin")) return;
            addon.onReloadAsync().thenRun(() ->
                    p.getScheduler().run(api.plugin(), t -> openList(p), null));
        });
        registry.registerAction("back-list", (click, session) -> {
            Player p = click.player();
            if (p.hasPermission("aethersky.admin")) openList(p);
        });
        registry.registerAction("edit-name", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                promptText(p, id, "Display Name", entry.displayName(),
                        val -> saveAndReopen(p, id, copyWith(entry, val, entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())))));
        registry.registerAction("edit-icon", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            boolean right = click.clickType().isRightClick();
            ItemStack cursor = p.getItemOnCursor();
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (!right && cursor.getType() != Material.AIR) {
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), cursor.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else if (!right && hand.getType() != Material.AIR) {
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), hand.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else {
                promptText(p, id, "GUI Icon (Material / head:<b64> / MAT|ns:model)", entry.icon(),
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), val.trim(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            }
        }));
        registry.registerAction("edit-overworld", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (click.clickType().isRightClick()) {
                promptText(p, id, "Overworld Schematic", nonNullOr(entry.overworld(), ""), val -> {
                    String trimmed = val != null ? val.trim() : "";
                    if (trimmed.isEmpty()
                            || !VALID_SCHEM_NAME.matcher(trimmed).matches()
                            || ClassicSkyblockAddon.resolveSafeSchematic(addon.schematicsDirectory(), trimmed) == null) {
                        addon.messages().send(p, "blueprint-gui.invalid-schematic");
                        openEditor(p, id);
                        return;
                    }
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), trimmed, entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                });
            } else {
                String next = cycleSchematic(entry.overworld(), false);
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), next, entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            }
        }));
        registry.registerAction("edit-nether", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            String next = click.clickType().isRightClick() ? null : cycleSchematic(entry.nether(), true);
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), next, entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        }));
        registry.registerAction("edit-end", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            String next = click.clickType().isRightClick() ? null : cycleSchematic(entry.end(), true);
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), next,
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        }));
        registry.registerAction("edit-cost", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                promptText(p, id, "Vault Cost", String.valueOf(entry.cost()), val -> {
                    double cost = parseDoubleOr(val, entry.cost());
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), Math.max(0.0, cost), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                })));
        registry.registerAction("edit-permission", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (click.clickType().isRightClick()) {
                promptText(p, id, "Permission Node", nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id),
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), val.isBlank() ? null : val.trim(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            } else {
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        !entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            }
        }));
        registry.registerAction("edit-slot", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                promptText(p, id, "GUI Slot (-1 for auto)", String.valueOf(entry.slot()), val -> {
                    int s = parseIntOr(val, entry.slot());
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), Math.max(-1, s),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                })));
        registry.registerAction("edit-max-uses", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                promptText(p, id, "Max Uses (0 = unlimited)", String.valueOf(entry.maxUses()), val -> {
                    int uses = Math.max(0, parseIntOr(val, entry.maxUses()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), uses, entry.slot(),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                })));
        registry.registerAction("edit-radius", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (click.clickType().isRightClick()) {
                promptText(p, id, "Max Radius Override (0 = inherit)", String.valueOf(entry.maxRadius()), val -> {
                    int mr = Math.max(0, parseIntOr(val, entry.maxRadius()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), mr, entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                });
            } else {
                promptText(p, id, "Initial Radius Override (0 = inherit)", String.valueOf(entry.initialRadius()), val -> {
                    int ir = Math.max(0, parseIntOr(val, entry.initialRadius()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            ir, entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                });
            }
        }));
        registry.registerAction("edit-biome", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (click.clickType().isRightClick()) {
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), null, entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else {
                promptText(p, id, "Default Biome (e.g. plains)", nonNullOr(entry.defaultBiome(), "plains"),
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), val.isBlank() ? null : val.trim(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            }
        }));
        registry.registerAction("edit-paste-y", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (click.clickType().isRightClick()) {
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), null,
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else {
                promptText(p, id, "Overworld Paste Y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : "100",
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), parseNullableInt(val),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            }
        }));
        registry.registerAction("toggle-preview", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        !entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registry.registerAction("toggle-bedrock-anchor", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), !entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registry.registerAction("toggle-ignore-air", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), !entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registry.registerAction("toggle-copy-entities", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), !entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registry.registerAction("toggle-copy-biomes", (click, session) -> withBundle(click.player(), session, (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), !entry.copyBiomes(), entry.rotation()))));
        registry.registerAction("cycle-rotation", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            int nextRot = (entry.rotation() + 90) % 360;
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), nextRot));
        }));
        registry.registerAction("delete-bundle", (click, session) -> withBundle(click.player(), session, (p, id, entry) -> {
            if (!"default".equalsIgnoreCase(id)) {
                api.ui().openConfirm(p,
                        addon.messages().render(p.locale(), "blueprint-gui.confirm-delete-title"),
                        addon.messages().render(p.locale(), "blueprint-gui.confirm-delete-body", Placeholder.unparsed("id", id)),
                        () -> {
                            addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withoutBundle(id));
                            openList(p);
                        });
            }
        }));
    }

    @FunctionalInterface
    private interface BundleAction {
        void accept(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry entry);
    }

    private void withBundle(Player player, MenuSession session, BundleAction action) {
        if (!player.hasPermission("aethersky.admin")) return;
        String id = session.attribute("bundleId");
        if (id == null) return;
        ClassicBlueprintsConfig.BundleEntry entry = addon.blueprintsConfig().bundles().get(id);
        if (entry == null) {
            openList(player);
            return;
        }
        action.accept(player, id, entry);
    }

    void openList(Player player) {
        if (!player.hasPermission("aethersky.admin")) {
            return;
        }
        ClassicBlueprintsConfig cfg = addon.blueprintsConfig();
        MenuSpec gui = addon.menuSpec("blueprint-manager");
        MenuIconSpec entryIconSpec = gui != null ? gui.icon('.') : null;
        GuiItemSpec entryDisplay = entryIconSpec != null ? entryIconSpec.display() : null;

        List<Map.Entry<String, ClassicBlueprintsConfig.BundleEntry>> sorted = new ArrayList<>(cfg.bundles().entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> e) ->
                        e.getValue().slot() >= 0 ? e.getValue().slot() : Integer.MAX_VALUE)
                .thenComparing(Map.Entry::getKey));

        List<Item> entries = new ArrayList<>(sorted.size());
        for (Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> mapEntry : sorted) {
            String id = mapEntry.getKey();
            ClassicBlueprintsConfig.BundleEntry entry = mapEntry.getValue();
            List<Component> lore = List.of(
                    mm("<gray>ID: <white>" + id),
                    MM.deserialize("<gray>Overworld: <white>" + nonNullOr(entry.overworld(), "-")),
                    MM.deserialize("<gray>Nether: <white>" + nonNullOr(entry.nether(), "-")),
                    MM.deserialize("<gray>End: <white>" + nonNullOr(entry.end(), "-")),
                    mm("<gray>Cost: <gold>" + entry.cost() + " <gray>| Slot: <white>" + entry.slot()),
                    MM.deserialize("<gray>Perm: <white>" + (entry.requirePermission()
                            ? nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id) : "None")),
                    addon.messages().render(player.locale(), "blueprint-gui.list-entry-hint")
            );
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("id", id),
                    Placeholder.unparsed("cost", String.valueOf(entry.cost()))
            };
            MenuSession entrySession = new MenuSession("bundle", resolvers, Map.of("bundleId", id));
            ItemStack stack = GuiItems.fromSpecWithFallbackIcon(entryDisplay, entry.icon(), Material.GRASS_BLOCK, mm(entry.displayName()), lore, false, null, resolvers);
            entries.add(Item.builder()
                    .setItemProviderConstant(stack)
                    .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(entryIconSpec, click, entrySession, addon.menuRegistry()))
                    .build());
        }

        Item newBtn = declarativeBtn(gui, 'L', null, Material.EMERALD_BLOCK,
                addon.messages().render(player.locale(), "blueprint-gui.btn-new-bundle"),
                List.of(addon.messages().render(player.locale(), "blueprint-gui.lore-new-bundle")),
                MenuSession.EMPTY);
        Item reloadBtn = declarativeBtn(gui, 'R', null, Material.SUNFLOWER,
                addon.messages().render(player.locale(), "blueprint-gui.btn-reload"),
                List.of(),
                MenuSession.EMPTY);

        String configuredTitle = gui != null ? gui.customTitle() : null;
        Component title = configuredTitle != null
                ? MM.deserialize(configuredTitle)
                : addon.messages().render(player.locale(), "blueprint-gui.list-title",
                        Placeholder.unparsed("page", "1"),
                        Placeholder.unparsed("pages", "1"));

        PaginatedMenuBuilder.open(
                player,
                title,
                entries,
                newBtn,
                reloadBtn,
                null,
                gui,
                MenuSession.EMPTY,
                addon.menuRegistry(),
                addon.messages().render(player.locale(), "blueprint-gui.btn-back"),
                addon.messages().render(player.locale(), "blueprint-gui.btn-close")
        );
    }

    void openEditor(Player player, String bundleId) {
        if (!player.hasPermission("aethersky.admin")) {
            return;
        }
        ClassicBlueprintsConfig cfg = addon.blueprintsConfig();
        ClassicBlueprintsConfig.BundleEntry entry = cfg.bundles().get(bundleId);
        if (entry == null) {
            openList(player);
            return;
        }
        MenuSpec gui = addon.menuSpec("blueprint-editor");
        List<String> layout = gui != null ? gui.sanitizedLayoutList(DEFAULT_EDITOR_LAYOUT) : DEFAULT_EDITOR_LAYOUT;
        String configuredTitle = gui != null ? gui.customTitle() : null;
        Component title = configuredTitle != null
                ? MM.deserialize(configuredTitle, Placeholder.unparsed("id", bundleId))
                : addon.messages().render(player.locale(), "blueprint-gui.editor-title",
                        Placeholder.unparsed("id", bundleId));

        MenuSession editorSession = new MenuSession("editor", new TagResolver[]{Placeholder.unparsed("id", bundleId)}, Map.of("bundleId", bundleId));
        Item filler = Item.simple(GuiItems.fromSpec(gui != null ? gui.iconDisplay('#') : null, Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of(), false, null));
        Item infoItem = Item.simple(GuiItems.fromSpecWithFallbackIcon(gui != null ? gui.iconDisplay('F') : null, entry.icon(), Material.GRASS_BLOCK,
                mm(entry.displayName()), List.of(mm("<gray>Bundle ID: <yellow>" + bundleId)), false, null));

        Pane.Builder<NormalPane, ?> pane = Pane.builder(Structure.of(layout.toArray(String[]::new)))
                .addIngredient('#', filler)
                .addIngredient('F', infoItem)
                .addIngredient('N', declarativeBtn(gui, 'N', null, Material.NAME_TAG,
                        mm("<gold>Display Name"),
                        List.of(mm("<gray>Current: " + entry.displayName()), mm("<yellow>Click to edit via text input")), editorSession))
                .addIngredient('I', declarativeBtn(gui, 'I', entry.icon(), Material.ITEM_FRAME,
                        mm("<aqua>GUI Icon"),
                        List.of(mm("<gray>Current: <white>" + entry.icon()),
                                mm("<yellow>Left-click with item: Use held/cursor item"),
                                mm("<aqua>Right-click: Enter head:/model spec")), editorSession))
                .addIngredient('O', declarativeBtn(gui, 'O', null, Material.GRASS_BLOCK,
                        mm("<green>Overworld Schematic"),
                        List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.overworld(), "-")),
                                mm("<yellow>Left-click: Cycle .schem | Right-click: Type name")), editorSession))
                .addIngredient('H', declarativeBtn(gui, 'H', null, Material.NETHERRACK,
                        mm("<red>Nether Schematic"),
                        List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.nether(), "(none)")),
                                mm("<yellow>Left-click: Cycle .schem | Right-click: Clear")), editorSession))
                .addIngredient('E', declarativeBtn(gui, 'E', null, Material.END_STONE,
                        mm("<light_purple>End Schematic"),
                        List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.end(), "(none)")),
                                mm("<yellow>Left-click: Cycle .schem | Right-click: Clear")), editorSession))
                .addIngredient('C', declarativeBtn(gui, 'C', null, Material.GOLD_INGOT,
                        mm("<gold>Vault Cost"),
                        List.of(mm("<gray>Current: <white>" + entry.cost()), mm("<yellow>Click to edit")), editorSession))
                .addIngredient('P', declarativeBtn(gui, 'P', null,
                        entry.requirePermission() ? Material.REDSTONE_TORCH : Material.LEVER,
                        mm("<light_purple>Permission Gate"),
                        List.of(MM.deserialize("<gray>Required: " + boolBadge(entry.requirePermission())),
                                MM.deserialize("<gray>Node: <white>" + nonNullOr(entry.permission(), "aethersky.blueprint.classic." + bundleId)),
                                mm("<yellow>Left-click: Toggle | Right-click: Edit node")), editorSession))
                .addIngredient('S', declarativeBtn(gui, 'S', null, Material.CHEST,
                        mm("<aqua>GUI Slot"),
                        List.of(mm("<gray>Current: <white>" + entry.slot() + " <dark_gray>(-1 = auto)"), mm("<yellow>Click to edit")), editorSession))
                .addIngredient('U', declarativeBtn(gui, 'U', null, Material.REPEATER,
                        mm("<gold>Max Uses Per Player"),
                        List.of(mm("<gray>Current: <white>" + entry.maxUses() + " <dark_gray>(0 = unlimited)"), mm("<yellow>Click to edit")), editorSession))
                .addIngredient('D', declarativeBtn(gui, 'D', null, Material.PISTON,
                        mm("<aqua>Radius Overrides"),
                        List.of(mm("<gray>Initial: <white>" + entry.initialRadius() + " <gray>| Max: <white>" + entry.maxRadius()),
                                mm("<yellow>Left-click: Edit initial | Right-click: Edit max")), editorSession))
                .addIngredient('G', declarativeBtn(gui, 'G', null, Material.OAK_SAPLING,
                        mm("<green>Default Biome"),
                        List.of(MM.deserialize("<gray>Current: <white>" + nonNullOr(entry.defaultBiome(), "(inherit)")),
                                mm("<yellow>Left-click: Edit | Right-click: Clear")), editorSession))
                .addIngredient('Y', declarativeBtn(gui, 'Y', null, Material.LADDER,
                        mm("<aqua>Overworld Paste Y"),
                        List.of(mm("<gray>Current: <white>" + (entry.overworldY() != null ? entry.overworldY() : "(default)")),
                                mm("<yellow>Left-click: Edit | Right-click: Clear")), editorSession))
                .addIngredient('V', declarativeBtn(gui, 'V', null, Material.SPYGLASS,
                        mm("<aqua>Client Preview"),
                        List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.previewEnabled())), mm("<yellow>Click to toggle")), editorSession))
                .addIngredient('A', declarativeBtn(gui, 'A', null, Material.BEDROCK,
                        mm("<gold>Auto Bedrock Anchor"),
                        List.of(MM.deserialize("<gray>Detect Bedrock: " + boolBadge(entry.detectBedrockAnchor())), mm("<yellow>Click to toggle")), editorSession))
                .addIngredient('W', declarativeBtn(gui, 'W', null, Material.GLASS,
                        mm("<gray>Ignore Air Blocks"),
                        List.of(MM.deserialize("<gray>Value: " + boolBadge(entry.ignoreAir())), mm("<yellow>Click to toggle")), editorSession))
                .addIngredient('K', declarativeBtn(gui, 'K', null, Material.ARMOR_STAND,
                        mm("<yellow>Copy Entities"),
                        List.of(MM.deserialize("<gray>Value: " + boolBadge(entry.copyEntities())), mm("<yellow>Click to toggle")), editorSession))
                .addIngredient('T', declarativeBtn(gui, 'T', null, Material.MOSS_BLOCK,
                        mm("<green>Copy Biomes"),
                        List.of(MM.deserialize("<gray>Value: " + boolBadge(entry.copyBiomes())), mm("<yellow>Click to toggle")), editorSession))
                .addIngredient('J', declarativeBtn(gui, 'J', null, Material.COMPASS,
                        mm("<aqua>Rotation"),
                        List.of(mm("<gray>Current: <white>" + entry.rotation() + "°"), mm("<yellow>Click to cycle (0/90/180/270)")), editorSession))
                .addIngredient('Q', declarativeBtn(gui, 'Q', null, Material.ENDER_EYE,
                        mm("<aqua>Preview Blueprint"),
                        List.of(mm("<gray>Test client preview right now")), editorSession))
                .addIngredient('M', !"default".equalsIgnoreCase(bundleId)
                        ? declarativeBtn(gui, 'M', null, Material.TNT,
                                mm("<red>Delete Bundle"),
                                List.of(mm("<red>Click to delete '" + bundleId + "' from blueprints.yml")), editorSession)
                        : filler)
                .addIngredient('B', declarativeBtn(gui, 'B', null, Material.OAK_DOOR,
                        addon.messages().render(player.locale(), "blueprint-gui.btn-back"),
                        List.of(), editorSession));

        MenuAction.populateExtraIcons(pane, gui, EDITOR_SYMBOLS, editorSession, addon.menuRegistry());
        Window.Builder<?, ?> windowBuilder = Window.builder(pane.build()).setTitle(title).setData(editorSession);
        MenuAction.applyWindowEvents(windowBuilder, gui, player, editorSession, addon.menuRegistry());
        windowBuilder.open(player);
    }

    private Item declarativeBtn(
            @Nullable MenuSpec gui,
            char symbol,
            @Nullable String iconOverride,
            Material fallback,
            Component name,
            List<Component> lore,
            MenuSession session
    ) {
        MenuIconSpec iconSpec = gui != null ? gui.icon(symbol) : null;
        GuiItemSpec display = iconSpec != null ? iconSpec.display() : null;
        return Item.builder()
                .setItemProviderConstant(GuiItems.fromSpecWithFallbackIcon(display, iconOverride, fallback, name, lore, false, null))
                .addClickGuard(ItemGuards.throttle(CLICK_THROTTLE_MS))
                .addClickHandler(click -> MenuAction.executeIconActions(iconSpec, click, session, addon.menuRegistry()))
                .build();
    }

    private void sendPreviewFeedback(Player player, BlueprintBundle bundle, PreviewResult res) {
        if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
            return;
        }
        player.getScheduler().run(api.plugin(), t -> {
            if (!player.isOnline()) {
                return;
            }
            switch (res) {
                case NO_PERMISSION -> addon.messages().send(player, "preview.no-permission",
                        Placeholder.unparsed("permission", bundle.effectivePermission(addon.gameModeId())));
                case SCHEMATIC_MISSING -> addon.messages().send(player, "preview.missing-schematic");
                case EMPTY_SCHEMATIC -> addon.messages().send(player, "preview.empty");
                case ERROR -> addon.messages().send(player, "preview.error");
                case DISABLED -> addon.messages().send(player, "preview.unavailable");
                default -> {
                }
            }
        }, null);
    }

    private void saveAndReopen(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry updated) {
        addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withBundle(bundleId, updated));
        openEditor(player, bundleId);
    }

    private void promptText(
            Player player,
            String bundleId,
            String fieldTitle,
            String initial,
            Consumer<String> onSubmit
    ) {
        player.closeInventory();
        api.ui().openTextInput(player,
                addon.messages().render(player.locale(), "blueprint-editor.prompt-title", Placeholder.unparsed("field", fieldTitle)),
                addon.messages().render(player.locale(), "blueprint-editor.prompt-body", Placeholder.unparsed("bundle", bundleId), Placeholder.unparsed("field", fieldTitle)),
                initial,
                onSubmit);
    }

    private @Nullable String cycleSchematic(@Nullable String current, boolean allowEmpty) {
        List<Path> files = api.blueprints().listSchematicFiles(addon.gameModeId());
        if (files.isEmpty()) {
            return current;
        }
        List<String> names = new ArrayList<>(files.size() + 1);
        for (Path p : files) {
            names.add(p.getFileName().toString());
        }
        if (current == null || current.isBlank()) {
            return names.getFirst();
        }
        int idx = names.indexOf(current);
        if (idx < 0) {
            return names.getFirst();
        }
        if (idx + 1 >= names.size()) {
            return allowEmpty ? null : names.getFirst();
        }
        return names.get(idx + 1);
    }

    private static Component mm(String input) {
        return GuiItems.mm(input);
    }

    private static ClassicBlueprintsConfig.BundleEntry copyWith(
            ClassicBlueprintsConfig.BundleEntry cur,
            String displayName,
            String icon,
            String overworld,
            @Nullable String nether,
            @Nullable String end,
            boolean requirePermission,
            @Nullable String permission,
            double cost,
            int maxUses,
            int slot,
            int initialRadius,
            int maxRadius,
            @Nullable String defaultBiome,
            @Nullable Integer overworldY,
            boolean previewEnabled,
            boolean detectBedrockAnchor,
            boolean ignoreAir,
            boolean copyEntities,
            boolean copyBiomes,
            int rotation
    ) {
        return new ClassicBlueprintsConfig.BundleEntry(
                displayName,
                cur.description(),
                icon,
                slot,
                overworld,
                nether,
                end,
                requirePermission,
                permission,
                cost,
                maxUses,
                previewEnabled,
                cur.spawnOffsetX(),
                cur.spawnOffsetY(),
                cur.spawnOffsetZ(),
                cur.spawnYaw(),
                cur.spawnPitch(),
                detectBedrockAnchor,
                defaultBiome,
                ignoreAir,
                copyEntities,
                copyBiomes,
                rotation,
                cur.postPasteCommands(),
                initialRadius,
                maxRadius,
                overworldY,
                cur.netherY(),
                cur.endY()
        );
    }

    private static String boolBadge(boolean val) {
        return val ? "<green>TRUE" : "<red>FALSE";
    }

    private static String nonNullOr(@Nullable String val, String fallback) {
        return val != null && !val.isBlank() ? val : fallback;
    }

    private static int parseIntOr(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static @Nullable Integer parseNullableInt(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static double parseDoubleOr(String raw, double fallback) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
