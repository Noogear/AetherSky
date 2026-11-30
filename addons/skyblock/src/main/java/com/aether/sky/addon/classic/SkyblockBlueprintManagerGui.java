package com.aether.sky.addon.classic;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * In-game visual blueprint bundle manager for {@code AS-skyblock} built on Paper's
 * {@link InventoryHolder} and {@link com.aether.sky.api.ui.UiService} (Paper 1.21.8+ Dialogs).
 */
final class SkyblockBlueprintManagerGui implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final int MM_CACHE_LIMIT = 512;
    private static final java.util.concurrent.ConcurrentHashMap<String, Component> MM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static Component mm(String input) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        Component cached = MM_CACHE.get(input);
        if (cached != null) {
            return cached;
        }
        Component parsed = mm(input);
        if (MM_CACHE.size() >= MM_CACHE_LIMIT) {
            MM_CACHE.clear();
        }
        MM_CACHE.putIfAbsent(input, parsed);
        return parsed;
    }
    private static final int BUNDLES_PER_PAGE = 36;
    private static final Pattern VALID_SCHEM_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private record ManagerHolder(
            boolean editor,
            int page,
            @Nullable String bundleId,
            Map<Integer, String> bundleBySlot,
            Map<Integer, String> actionBySlot
    ) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final AddonContext ctx;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;

    SkyblockBlueprintManagerGui(AddonContext ctx, ClassicSkyblockAddon addon) {
        this.ctx = ctx;
        this.addon = addon;
        this.api = ctx.api();
    }

    void openList(Player player) {
        openList(player, 0);
    }

    void openList(Player player, int requestedPage) {
        ClassicBlueprintsConfig cfg = addon.blueprintsConfig();
        BlueprintManagerGuiConfig.GuiLayoutSection gui = addon.blueprintGuiConfig().listMenu();
        List<String> layout = sanitizeRows(gui.layout(), BlueprintManagerGuiConfig.defaultListMenu().layout());
        List<Integer> entrySlots = new ArrayList<>();
        for (int r = 0; r < layout.size(); r++) {
            String row = layout.get(r);
            for (int c = 0; c < 9; c++) {
                if (row.charAt(c) == '.') {
                    entrySlots.add(r * 9 + c);
                }
            }
        }
        int perPage = Math.max(1, entrySlots.isEmpty() ? BUNDLES_PER_PAGE : entrySlots.size());

        List<Map.Entry<String, ClassicBlueprintsConfig.BundleEntry>> entries = new ArrayList<>(cfg.bundles().entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> e) ->
                        e.getValue().slot() >= 0 ? e.getValue().slot() : Integer.MAX_VALUE)
                .thenComparing(Map.Entry::getKey));

        int totalPages = Math.max(1, (int) Math.ceil((double) entries.size() / perPage));
        int page = Math.max(0, Math.min(totalPages - 1, requestedPage));
        int start = page * perPage;
        int end = Math.min(entries.size(), start + perPage);

        Map<Integer, String> bundleBySlot = new LinkedHashMap<>();
        Map<Integer, String> actionBySlot = new LinkedHashMap<>();

        ManagerHolder holder = new ManagerHolder(false, page, null, bundleBySlot, actionBySlot);
        Component title = gui.title() != null && !gui.title().isBlank()
                ? MM.deserialize(gui.title(),
                        Placeholder.unparsed("page", String.valueOf(page + 1)),
                        Placeholder.unparsed("pages", String.valueOf(totalPages)))
                : addon.messages().render(player.locale(), "blueprint-gui.list-title",
                        Placeholder.unparsed("page", String.valueOf(page + 1)),
                        Placeholder.unparsed("pages", String.valueOf(totalPages)));
        Inventory inv = Bukkit.createInventory(holder, layout.size() * 9, title);

        ItemStack filler = itemFromConfig(gui.item("#"), null, Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        BlueprintManagerGuiConfig.GuiItemSpec entrySpec = gui.item("bundle_entry");

        int entryIdx = start;
        for (int r = 0; r < layout.size(); r++) {
            String row = layout.get(r);
            for (int c = 0; c < 9; c++) {
                int slot = r * 9 + c;
                char sym = row.charAt(c);
                switch (sym) {
                    case '.' -> {
                        if (entryIdx < end) {
                            String id = entries.get(entryIdx++).getKey();
                            ClassicBlueprintsConfig.BundleEntry entry = cfg.bundles().get(id);
                            bundleBySlot.put(slot, id);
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
                            inv.setItem(slot, itemFromConfig(entrySpec, entry.icon(), Material.GRASS_BLOCK,
                                    mm(entry.displayName()), lore,
                                    Placeholder.unparsed("id", id),
                                    Placeholder.unparsed("cost", String.valueOf(entry.cost()))));
                        } else {
                            inv.setItem(slot, filler);
                        }
                    }
                    case 'N' -> {
                        actionBySlot.put(slot, "N");
                        inv.setItem(slot, itemFromConfig(gui.item("N"), null, Material.EMERALD_BLOCK,
                                addon.messages().render(player.locale(), "blueprint-gui.btn-new-bundle"),
                                List.of(addon.messages().render(player.locale(), "blueprint-gui.lore-new-bundle"))));
                    }
                    case '<' -> {
                        if (page > 0) {
                            actionBySlot.put(slot, "<");
                            inv.setItem(slot, itemFromConfig(gui.item("<"), null, Material.ARROW,
                                    Component.text("<< " + page + "/" + totalPages, NamedTextColor.YELLOW), List.of(),
                                    Placeholder.unparsed("page", String.valueOf(page)),
                                    Placeholder.unparsed("pages", String.valueOf(totalPages))));
                        } else {
                            inv.setItem(slot, filler);
                        }
                    }
                    case 'R' -> {
                        actionBySlot.put(slot, "R");
                        inv.setItem(slot, itemFromConfig(gui.item("R"), null, Material.SUNFLOWER,
                                addon.messages().render(player.locale(), "blueprint-gui.btn-reload"),
                                List.of(addon.messages().render(player.locale(), "blueprint-gui.lore-reload"))));
                    }
                    case '>' -> {
                        if (page < totalPages - 1) {
                            actionBySlot.put(slot, ">");
                            inv.setItem(slot, itemFromConfig(gui.item(">"), null, Material.ARROW,
                                    Component.text((page + 2) + "/" + totalPages + " >>", NamedTextColor.YELLOW), List.of(),
                                    Placeholder.unparsed("next_page", String.valueOf(page + 2)),
                                    Placeholder.unparsed("pages", String.valueOf(totalPages))));
                        } else {
                            inv.setItem(slot, filler);
                        }
                    }
                    case 'X' -> {
                        actionBySlot.put(slot, "X");
                        inv.setItem(slot, itemFromConfig(gui.item("X"), null, Material.BARRIER,
                                addon.messages().render(player.locale(), "blueprint-gui.btn-close"), List.of()));
                    }
                    default -> inv.setItem(slot, filler);
                }
            }
        }

        player.openInventory(inv);
    }

    void openEditor(Player player, String bundleId) {
        ClassicBlueprintsConfig cfg = addon.blueprintsConfig();
        ClassicBlueprintsConfig.BundleEntry entry = cfg.bundles().get(bundleId);
        if (entry == null) {
            openList(player, 0);
            return;
        }
        BlueprintManagerGuiConfig.GuiLayoutSection gui = addon.blueprintGuiConfig().editorMenu();
        List<String> layout = sanitizeRows(gui.layout(), BlueprintManagerGuiConfig.defaultEditorMenu().layout());
        Map<Integer, String> actionBySlot = new LinkedHashMap<>();
        ManagerHolder holder = new ManagerHolder(true, 0, bundleId, Map.of(), actionBySlot);
        Component title = gui.title() != null && !gui.title().isBlank()
                ? MM.deserialize(gui.title(), Placeholder.unparsed("id", bundleId))
                : addon.messages().render(player.locale(), "blueprint-gui.editor-title",
                        Placeholder.unparsed("id", bundleId));
        Inventory inv = Bukkit.createInventory(holder, layout.size() * 9, title);

        ItemStack filler = itemFromConfig(gui.item("#"), null, Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());

        for (int r = 0; r < layout.size(); r++) {
            String row = layout.get(r);
            for (int c = 0; c < 9; c++) {
                int slot = r * 9 + c;
                char sym = row.charAt(c);
                String key = String.valueOf(sym);
                ItemStack rendered = switch (sym) {
                    case 'F' -> itemFromConfig(gui.item("F"), entry.icon(), Material.GRASS_BLOCK,
                            mm(entry.displayName()),
                            List.of(mm("<gray>Bundle ID: <yellow>" + bundleId)));
                    case 'N' -> itemFromConfig(gui.item("N"), null, Material.NAME_TAG,
                            mm("<gold>Display Name"),
                            List.of(mm("<gray>Current: " + entry.displayName()),
                                    mm("<yellow>Click to edit via text input")));
                    case 'I' -> itemFromConfig(gui.item("I"), entry.icon(), Material.ITEM_FRAME,
                            mm("<aqua>GUI Icon"),
                            List.of(mm("<gray>Current: <white>" + entry.icon()),
                                    mm("<yellow>Left-click with item: Use held/cursor item"),
                                    mm("<aqua>Right-click: Enter head:/model spec")));
                    case 'O' -> itemFromConfig(gui.item("O"), null, Material.GRASS_BLOCK,
                            mm("<green>Overworld Schematic"),
                            List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.overworld(), "-")),
                                    mm("<yellow>Left-click: Cycle .schem | Right-click: Type name")));
                    case 'H' -> itemFromConfig(gui.item("H"), null, Material.NETHERRACK,
                            mm("<red>Nether Schematic"),
                            List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.nether(), "(none)")),
                                    mm("<yellow>Left-click: Cycle .schem | Right-click: Clear")));
                    case 'E' -> itemFromConfig(gui.item("E"), null, Material.END_STONE,
                            mm("<light_purple>End Schematic"),
                            List.of(MM.deserialize("<gray>File: <white>" + nonNullOr(entry.end(), "(none)")),
                                    mm("<yellow>Left-click: Cycle .schem | Right-click: Clear")));
                    case 'C' -> itemFromConfig(gui.item("C"), null, Material.GOLD_INGOT,
                            mm("<gold>Vault Cost"),
                            List.of(mm("<gray>Current: <white>" + entry.cost()),
                                    mm("<yellow>Click to edit")));
                    case 'P' -> {
                        key = entry.requirePermission() ? "P" : "P_off";
                        yield itemFromConfig(gui.item(key), null,
                                entry.requirePermission() ? Material.REDSTONE_TORCH : Material.LEVER,
                                mm("<light_purple>Permission Gate"),
                                List.of(MM.deserialize("<gray>Required: " + boolBadge(entry.requirePermission())),
                                        MM.deserialize("<gray>Node: <white>" + nonNullOr(entry.permission(), "aethersky.blueprint.classic." + bundleId)),
                                        mm("<yellow>Left-click: Toggle | Right-click: Edit node")));
                    }
                    case 'S' -> itemFromConfig(gui.item("S"), null, Material.CHEST,
                            mm("<aqua>GUI Slot"),
                            List.of(mm("<gray>Current: <white>" + entry.slot() + " <dark_gray>(-1 = auto)"),
                                    mm("<yellow>Click to edit")));
                    case 'U' -> itemFromConfig(gui.item("U"), null, Material.REPEATER,
                            mm("<yellow>Max Uses Per Player"),
                            List.of(mm("<gray>Current: <white>" + entry.maxUses() + " <dark_gray>(0 = unlimited)"),
                                    mm("<yellow>Click to edit")));
                    case 'D' -> itemFromConfig(gui.item("D"), null, Material.PISTON,
                            mm("<aqua>Radius Overrides"),
                            List.of(mm("<gray>Initial: <white>" + entry.initialRadius() + " <gray>| Max: <white>" + entry.maxRadius()),
                                    mm("<yellow>Left-click: Initial | Right-click: Max")));
                    case 'G' -> itemFromConfig(gui.item("G"), null, Material.OAK_SAPLING,
                            mm("<green>Default Biome"),
                            List.of(MM.deserialize("<gray>Current: <white>" + nonNullOr(entry.defaultBiome(), "(inherit)")),
                                    mm("<yellow>Left-click: Edit | Right-click: Clear")));
                    case 'Y' -> itemFromConfig(gui.item("Y"), null, Material.LADDER,
                            mm("<yellow>Overworld Paste Y"),
                            List.of(MM.deserialize("<gray>Current: <white>" + (entry.overworldY() != null ? entry.overworldY() : "(inherit)")),
                                    mm("<yellow>Left-click: Edit | Right-click: Clear")));
                    case 'V' -> itemFromConfig(gui.item("V"), null, Material.SPYGLASS,
                            mm("<aqua>Preview Enabled"),
                            List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.previewEnabled())),
                                    mm("<yellow>Click to toggle")));
                    case 'A' -> itemFromConfig(gui.item("A"), null, Material.BEDROCK,
                            mm("<gray>Detect Bedrock Anchor"),
                            List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.detectBedrockAnchor())),
                                    mm("<yellow>Click to toggle")));
                    case 'W' -> itemFromConfig(gui.item("W"), null, Material.GLASS,
                            mm("<white>Ignore Air"),
                            List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.ignoreAir())),
                                    mm("<yellow>Click to toggle")));
                    case 'K' -> itemFromConfig(gui.item("K"), null, Material.ARMOR_STAND,
                            mm("<gold>Copy Entities"),
                            List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.copyEntities())),
                                    mm("<yellow>Click to toggle")));
                    case 'T' -> itemFromConfig(gui.item("T"), null, Material.MOSS_BLOCK,
                            mm("<green>Copy Biomes"),
                            List.of(MM.deserialize("<gray>Enabled: " + boolBadge(entry.copyBiomes())),
                                    mm("<yellow>Click to toggle")));
                    case 'J' -> itemFromConfig(gui.item("J"), null, Material.COMPASS,
                            mm("<aqua>Rotation"),
                            List.of(mm("<gray>Current: <white>" + entry.rotation() + "°"),
                                    mm("<yellow>Click to cycle (0/90/180/270)")));
                    case 'Q' -> itemFromConfig(gui.item("Q"), null, Material.ENDER_EYE,
                            mm("<aqua>Preview Blueprint"),
                            List.of(mm("<gray>Test client preview right now")));
                    case 'M' -> !"default".equalsIgnoreCase(bundleId)
                            ? itemFromConfig(gui.item("M"), null, Material.TNT,
                                    mm("<red>Delete Bundle"),
                                    List.of(mm("<red>Click to delete '" + bundleId + "' from blueprints.yml")))
                            : filler;
                    case 'B' -> itemFromConfig(gui.item("B"), null, Material.OAK_DOOR,
                            addon.messages().render(player.locale(), "blueprint-gui.btn-back"), List.of());
                    default -> null;
                };
                if (rendered != null && rendered != filler) {
                    actionBySlot.put(slot, key);
                    inv.setItem(slot, rendered);
                } else {
                    inv.setItem(slot, filler);
                }
            }
        }

        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof ManagerHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !player.hasPermission("aethersky.admin")) {
            return;
        }
        if (event.getClickedInventory() != event.getInventory()) {
            return;
        }
        int slot = event.getSlot();
        if (!holder.editor()) {
            handleListClick(player, holder, slot, event.getClick());
        } else if (holder.bundleId() != null) {
            handleEditorClick(player, holder, slot, event);
        }
    }

    private void handleListClick(Player player, ManagerHolder holder, int slot, ClickType click) {
        BlueprintManagerGuiConfig.GuiLayoutSection gui = addon.blueprintGuiConfig().listMenu();
        String bundleId = holder.bundleBySlot().get(slot);
        if (bundleId != null) {
            playClickSound(player, gui.item("bundle_entry"));
            if (click.isRightClick()) {
                player.closeInventory();
                addon.blueprintBundle(bundleId).ifPresent(b ->
                        api.blueprints().startPreviewDetailed(player, addon, b)
                                .thenAccept(res -> sendPreviewFeedback(player, b, res)));
            } else {
                openEditor(player, bundleId);
            }
            return;
        }
        String action = holder.actionBySlot().get(slot);
        if (action == null) {
            return;
        }
        playClickSound(player, gui.item(action));
        switch (action) {
            case "N" -> {
                player.closeInventory();
                api.ui().openTextInput(player,
                        addon.messages().render(player.locale(), "blueprint-gui.new-id-title"),
                        addon.messages().render(player.locale(), "blueprint-gui.new-id-prompt"),
                        "",
                        raw -> {
                            String id = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase(Locale.ROOT);
                            if (id.isEmpty()) {
                                openList(player, holder.page());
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
                            openEditor(player, id);
                        });
            }
            case "<" -> openList(player, Math.max(0, holder.page() - 1));
            case "R" -> addon.onReloadAsync().thenRun(() ->
                    player.getScheduler().run(api.plugin(), t -> openList(player, holder.page()), null));
            case ">" -> openList(player, holder.page() + 1);
            case "X" -> player.closeInventory();
            default -> {
            }
        }
    }

    private void handleEditorClick(Player player, ManagerHolder holder, int slot, InventoryClickEvent event) {
        String bundleId = holder.bundleId();
        String action = holder.actionBySlot().get(slot);
        if (bundleId == null || action == null) {
            return;
        }
        BlueprintManagerGuiConfig.GuiLayoutSection gui = addon.blueprintGuiConfig().editorMenu();
        playClickSound(player, gui.item(action));
        ClassicBlueprintsConfig cfg = addon.blueprintsConfig();
        ClassicBlueprintsConfig.BundleEntry cur = cfg.bundles().get(bundleId);
        if (cur == null) {
            openList(player, 0);
            return;
        }
        boolean right = event.getClick().isRightClick();
        switch (action) {
            case "N" -> promptText(player, bundleId, "Display Name", cur.displayName(),
                    val -> saveAndReopen(player, bundleId, copyWith(cur, val, cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation())));
            case "I" -> {
                ItemStack cursor = event.getCursor();
                ItemStack hand = player.getInventory().getItemInMainHand();
                if (!right && cursor != null && cursor.getType() != Material.AIR) {
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cursor.getType().name(), cur.overworld(), cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                } else if (!right && hand.getType() != Material.AIR) {
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), hand.getType().name(), cur.overworld(), cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                } else {
                    promptText(player, bundleId, "GUI Icon (Material / head:<b64> / MAT|ns:model)", cur.icon(),
                            val -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), val.trim(), cur.overworld(), cur.nether(), cur.end(),
                                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation())));
                }
            }
            case "O" -> {
                if (right) {
                    promptText(player, bundleId, "Overworld Schematic", nonNullOr(cur.overworld(), ""),
                            val -> {
                                String trimmed = val != null ? val.trim() : "";
                                if (trimmed.isEmpty()
                                        || !VALID_SCHEM_NAME.matcher(trimmed).matches()
                                        || ClassicSkyblockAddon.resolveSafeSchematic(addon.schematicsDirectory(), trimmed) == null) {
                                    addon.messages().send(player, "blueprint-gui.invalid-schematic");
                                    openEditor(player, bundleId);
                                    return;
                                }
                                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), trimmed, cur.nether(), cur.end(),
                                        cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                            });
                } else {
                    String next = cycleSchematic(cur.overworld(), false);
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), next, cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                }
            }
            case "H" -> {
                String next = right ? null : cycleSchematic(cur.nether(), true);
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), next, cur.end(),
                        cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            }
            case "E" -> {
                String next = right ? null : cycleSchematic(cur.end(), true);
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), next,
                        cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            }
            case "C" -> promptText(player, bundleId, "Vault Cost", String.valueOf(cur.cost()), val -> {
                double cost = parseDoubleOr(val, cur.cost());
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                        cur.requirePermission(), cur.permission(), Math.max(0.0, cost), cur.maxUses(), cur.slot(),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            });
            case "P", "P_off" -> {
                if (right) {
                    promptText(player, bundleId, "Permission Node", nonNullOr(cur.permission(), "aethersky.blueprint.classic." + bundleId),
                            val -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                                    cur.requirePermission(), val.isBlank() ? null : val.trim(), cur.cost(), cur.maxUses(), cur.slot(),
                                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation())));
                } else {
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                            !cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                }
            }
            case "S" -> promptText(player, bundleId, "GUI Slot (-1 for auto)", String.valueOf(cur.slot()), val -> {
                int s = parseIntOr(val, cur.slot());
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                        cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), Math.max(-1, s),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            });
            case "U" -> promptText(player, bundleId, "Max Uses (0 = unlimited)", String.valueOf(cur.maxUses()), val -> {
                int uses = Math.max(0, parseIntOr(val, cur.maxUses()));
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                        cur.requirePermission(), cur.permission(), cur.cost(), uses, cur.slot(),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            });
            case "D" -> {
                if (right) {
                    promptText(player, bundleId, "Max Radius Override (0 = inherit)", String.valueOf(cur.maxRadius()), val -> {
                        int mr = Math.max(0, parseIntOr(val, cur.maxRadius()));
                        saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                                cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                cur.initialRadius(), mr, cur.defaultBiome(), cur.overworldY(),
                                cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                    });
                } else {
                    promptText(player, bundleId, "Initial Radius Override (0 = inherit)", String.valueOf(cur.initialRadius()), val -> {
                        int ir = Math.max(0, parseIntOr(val, cur.initialRadius()));
                        saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                                cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                ir, cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                                cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                    });
                }
            }
            case "G" -> {
                if (right) {
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), null, cur.overworldY(),
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                } else {
                    promptText(player, bundleId, "Default Biome (e.g. plains)", nonNullOr(cur.defaultBiome(), "plains"),
                            val -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                    cur.initialRadius(), cur.maxRadius(), val.isBlank() ? null : val.trim(), cur.overworldY(),
                                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation())));
                }
            }
            case "Y" -> {
                if (right) {
                    saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                            cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                            cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), null,
                            cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
                } else {
                    promptText(player, bundleId, "Overworld Paste Y", cur.overworldY() != null ? String.valueOf(cur.overworldY()) : "100",
                            val -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), parseNullableInt(val),
                                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation())));
                }
            }
            case "V" -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                    !cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            case "A" -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                    cur.previewEnabled(), !cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            case "W" -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                    cur.previewEnabled(), cur.detectBedrockAnchor(), !cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            case "K" -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), !cur.copyEntities(), cur.copyBiomes(), cur.rotation()));
            case "T" -> saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                    cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                    cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                    cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), !cur.copyBiomes(), cur.rotation()));
            case "J" -> {
                int nextRot = (cur.rotation() + 90) % 360;
                saveAndReopen(player, bundleId, copyWith(cur, cur.displayName(), cur.icon(), cur.overworld(), cur.nether(), cur.end(),
                        cur.requirePermission(), cur.permission(), cur.cost(), cur.maxUses(), cur.slot(),
                        cur.initialRadius(), cur.maxRadius(), cur.defaultBiome(), cur.overworldY(),
                        cur.previewEnabled(), cur.detectBedrockAnchor(), cur.ignoreAir(), cur.copyEntities(), cur.copyBiomes(), nextRot));
            }
            case "Q" -> {
                player.closeInventory();
                addon.blueprintBundle(bundleId).ifPresent(b ->
                        api.blueprints().startPreviewDetailed(player, addon, b)
                                .thenAccept(res -> sendPreviewFeedback(player, b, res)));
            }
            case "M" -> {
                if (!"default".equalsIgnoreCase(bundleId)) {
                    api.ui().openConfirm(player,
                            addon.messages().render(player.locale(), "blueprint-gui.confirm-delete-title"),
                            addon.messages().render(player.locale(), "blueprint-gui.confirm-delete-body",
                                    Placeholder.unparsed("id", bundleId)),
                            () -> {
                                addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withoutBundle(bundleId));
                                openList(player, 0);
                            });
                }
            }
            case "B" -> openList(player, 0);
            default -> {
            }
        }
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
            java.util.function.Consumer<String> onSubmit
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

    private static ItemStack plainButton(Material mat, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(mat);
        applyMeta(stack, name, lore, null);
        return stack;
    }

    private static ItemStack iconFromSpec(@Nullable String spec, Material fallback, Component name, List<Component> lore) {
        String s = spec != null ? spec.trim() : "";
        if (s.startsWith("head:") || s.startsWith("base64:")) {
            String b64 = s.substring(s.indexOf(':') + 1).trim();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (!b64.isEmpty() && head.getItemMeta() instanceof SkullMeta sm) {
                PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(b64.getBytes(StandardCharsets.UTF_8)));
                profile.setProperty(new ProfileProperty("textures", b64));
                sm.setPlayerProfile(profile);
                head.setItemMeta(sm);
            }
            applyMeta(head, name, lore, null);
            return head;
        }
        if (s.startsWith("player:")) {
            String pName = s.substring("player:".length()).trim();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (!pName.isEmpty() && head.getItemMeta() instanceof SkullMeta sm) {
                sm.setPlayerProfile(Bukkit.createProfile(pName));
                head.setItemMeta(sm);
            }
            applyMeta(head, name, lore, null);
            return head;
        }
        int pipe = s.indexOf('|');
        if (pipe > 0) {
            Material m = Material.matchMaterial(s.substring(0, pipe).trim());
            ItemStack stack = new ItemStack(m != null && m.isItem() ? m : fallback);
            applyMeta(stack, name, lore, NamespacedKey.fromString(s.substring(pipe + 1).trim()));
            return stack;
        }
        Material mat = Material.matchMaterial(s);
        if (mat != null && mat.isItem()) {
            return plainButton(mat, name, lore);
        }
        if (s.contains(":")) {
            NamespacedKey key = NamespacedKey.fromString(s);
            if (key != null) {
                ItemStack stack = new ItemStack(Material.PAPER);
                applyMeta(stack, name, lore, key);
                return stack;
            }
        }
        return plainButton(fallback, name, lore);
    }

    private static void applyMeta(ItemStack stack, Component name, List<Component> lore, @Nullable NamespacedKey model) {
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.displayName(name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        if (!lore.isEmpty()) {
            List<Component> clean = new ArrayList<>(lore.size());
            for (Component c : lore) {
                clean.add(c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            }
            meta.lore(clean);
        }
        if (model != null) {
            meta.setItemModel(model);
        }
        meta.addItemFlags(ItemFlag.values());
        stack.setItemMeta(meta);
    }

    private static List<String> sanitizeRows(@Nullable List<String> rows, List<String> fallback) {
        if (rows != null && !rows.isEmpty() && rows.size() <= 6
                && rows.stream().allMatch(r -> r != null && r.length() == 9)) {
            return rows;
        }
        return fallback;
    }

    private static void playClickSound(Player player, @Nullable BlueprintManagerGuiConfig.GuiItemSpec spec) {
        if (spec == null || spec.clickSound() == null || spec.clickSound().isBlank()) {
            return;
        }
        try {
            Key key = Key.key(spec.clickSound().trim().toLowerCase(Locale.ROOT));
            player.playSound(Sound.sound(key, Sound.Source.PLAYER, 0.7f, 1.0f));
        } catch (Throwable ignored) {
        }
    }

    private static ItemStack itemFromConfig(
            @Nullable BlueprintManagerGuiConfig.GuiItemSpec spec,
            @Nullable String iconSpecOverride,
            Material fallback,
            Component fallbackName,
            List<Component> fallbackLore,
            TagResolver... resolvers
    ) {
        boolean hasMaterialOverride = spec != null && spec.material() != null && !spec.material().isBlank();
        boolean hasHeadOverride = spec != null && spec.head() != null && !spec.head().isBlank();
        Component name = spec != null && spec.name() != null
                ? MM.deserialize(spec.name(), resolvers)
                : fallbackName;
        List<Component> lore;
        if (spec != null && spec.lore() != null && !spec.lore().isEmpty()) {
            lore = new ArrayList<>(spec.lore().size());
            for (String line : spec.lore()) {
                lore.add(MM.deserialize(line, resolvers));
            }
        } else {
            lore = fallbackLore;
        }
        ItemStack stack;
        if (!hasMaterialOverride && !hasHeadOverride && iconSpecOverride != null && !iconSpecOverride.isBlank()) {
            stack = iconFromSpec(iconSpecOverride, fallback, name, lore);
        } else if (hasHeadOverride) {
            stack = iconFromSpec(spec.head().startsWith("head:") || spec.head().startsWith("base64:") || spec.head().startsWith("player:")
                    ? spec.head() : "head:" + spec.head(), Material.PLAYER_HEAD, name, lore);
        } else if (hasMaterialOverride) {
            stack = iconFromSpec(spec.material(), fallback, name, lore);
        } else {
            stack = plainButton(fallback, name, lore);
        }
        if (spec != null) {
            stack.setAmount(spec.amount());
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                if (spec.glow()) {
                    meta.setEnchantmentGlintOverride(true);
                }
                if (spec.hideTooltip()) {
                    meta.setHideTooltip(true);
                }
                if (spec.itemModel() != null && !spec.itemModel().isBlank()) {
                    NamespacedKey key = NamespacedKey.fromString(spec.itemModel().trim());
                    if (key != null) {
                        meta.setItemModel(key);
                    }
                }
                if (spec.customModelData() != null) {
                    CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
                    cmd.setFloats(List.of(spec.customModelData().floatValue()));
                    meta.setCustomModelDataComponent(cmd);
                }
                if (spec.color() != null && !spec.color().isBlank()) {
                    Color rgb = parseColor(spec.color());
                    if (rgb != null) {
                        if (meta instanceof LeatherArmorMeta leather) leather.setColor(rgb);
                        else if (meta instanceof PotionMeta potion) potion.setColor(rgb);
                        else if (meta instanceof MapMeta mapMeta) mapMeta.setColor(rgb);
                    }
                }
                if (spec.itemFlags() != null && !spec.itemFlags().isEmpty()) {
                    for (String flag : spec.itemFlags()) {
                        try {
                            meta.addItemFlags(ItemFlag.valueOf(flag.trim().toUpperCase(Locale.ROOT)));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
                stack.setItemMeta(meta);
            }
        }
        return stack;
    }

    private static @Nullable Color parseColor(String raw) {
        String s = raw.trim();
        try {
            if (s.startsWith("#")) {
                return Color.fromRGB(Integer.parseInt(s.substring(1), 16) & 0xFFFFFF);
            }
            if (s.contains(",")) {
                String[] parts = s.split(",");
                if (parts.length >= 3) {
                    int r = Math.max(0, Math.min(255, Integer.parseInt(parts[0].trim())));
                    int g = Math.max(0, Math.min(255, Integer.parseInt(parts[1].trim())));
                    int b = Math.max(0, Math.min(255, Integer.parseInt(parts[2].trim())));
                    return Color.fromRGB(r, g, b);
                }
            }
            return Color.fromRGB(Integer.parseInt(s) & 0xFFFFFF);
        } catch (NumberFormatException ignored) {
            return null;
        }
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
