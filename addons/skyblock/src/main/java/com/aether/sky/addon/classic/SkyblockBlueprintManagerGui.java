package com.aether.sky.addon.classic;

import com.aether.gui.menu.ContextKey;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSession;
import com.aether.item.GuiItems;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Declarative blueprint bundle manager facade &amp; data source module for {@code AS-skyblock}.
 */
final class SkyblockBlueprintManagerGui implements MenuModule {

    static final ContextKey<String> BUNDLE_ID = ContextKey.of("bundleId", String.class);

    final ClassicSkyblockAddon addon;
    final AetherSkyProvider api;

    SkyblockBlueprintManagerGui(AddonContext ctx, ClassicSkyblockAddon addon) {
        this.addon = addon;
        this.api = ctx.api();
        addon.menuRegistry().install(this, new SkyblockBlueprintActions(this));
    }

    @Override
    public void register(MenuRegistry registry) {
        registry.registerDataSource("skyblock:bundles", MenuDataSource.ofList(
                (viewer, session) -> {
                    List<Map.Entry<String, ClassicBlueprintsConfig.BundleEntry>> sorted =
                            new ArrayList<>(addon.blueprintsConfig().bundles().entrySet());
                    sorted.sort(Comparator.comparingInt((Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> e) ->
                                    e.getValue().slot() >= 0 ? e.getValue().slot() : Integer.MAX_VALUE)
                            .thenComparing(Map.Entry::getKey));
                    return sorted;
                },
                (viewer, session, mapEntry) -> {
                    String id = mapEntry.getKey();
                    ClassicBlueprintsConfig.BundleEntry entry = mapEntry.getValue();
                    Locale loc = playerLocale(viewer);
                    String noneLbl = addon.messages().raw(loc, "blueprint-editor.val-none");
                    MenuIconSpec.IconParts iconParts = MenuIconSpec.splitIconSpec(entry.icon(), "GRASS_BLOCK");
                    String permDisplay = entry.requirePermission()
                            ? nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id)
                            : noneLbl;
                    return EntryData.builder(session)
                            .attr(BUNDLE_ID, id)
                            .var("id", id)
                            .var("bundle.icon_material", iconParts.material())
                            .var("bundle.icon_head", iconParts.head())
                            .componentVar("bundle.display_name", GuiItems.mm(entry.displayName()))
                            .var("overworld", nonNullOr(entry.overworld(), "-"))
                            .var("nether", nonNullOr(entry.nether(), "-"))
                            .var("end", nonNullOr(entry.end(), "-"))
                            .var("cost", entry.cost())
                            .var("slot", entry.slot())
                            .var("perm", permDisplay)
                            .build();
                }
        ));
    }

    void openList(Player player) {
        if (!player.hasPermission("aethersky.admin")) {
            return;
        }
        addon.menuRegistry().open("blueprint-manager", player, MenuSession.builder().contextTag("blueprint-manager").build());
    }

    void openEditor(Player player, String bundleId) {
        if (!player.hasPermission("aethersky.admin")) {
            return;
        }
        ClassicBlueprintsConfig.BundleEntry entry = addon.blueprintsConfig().bundles().get(bundleId);
        if (entry == null) {
            openList(player);
            return;
        }
        Locale loc = playerLocale(player);
        String noneLbl = addon.messages().raw(loc, "blueprint-editor.val-none");
        String inheritLbl = addon.messages().raw(loc, "blueprint-editor.val-inherit");
        String defaultLbl = addon.messages().raw(loc, "blueprint-editor.val-default");
        MenuIconSpec.IconParts iconParts = MenuIconSpec.splitIconSpec(entry.icon(), "GRASS_BLOCK");

        MenuSession session = MenuSession.builder()
                .contextTag("blueprint-editor")
                .attr(BUNDLE_ID, bundleId)
                .var("id", bundleId)
                .var("bundle.is_default", "default".equalsIgnoreCase(bundleId))
                .var("bundle.icon_material", iconParts.material())
                .var("bundle.icon_head", iconParts.head())
                .var("bundle.icon", nonNullOr(entry.icon(), "GRASS_BLOCK"))
                .componentVar("bundle.display_name", GuiItems.mm(entry.displayName()))
                .var("bundle.overworld", nonNullOr(entry.overworld(), "-"))
                .var("bundle.nether", nonNullOr(entry.nether(), noneLbl))
                .var("bundle.end", nonNullOr(entry.end(), noneLbl))
                .var("bundle.cost", entry.cost())
                .var("bundle.require_perm", entry.requirePermission())
                .componentVar("bundle.require_perm_badge", boolBadge(loc, entry.requirePermission()))
                .var("bundle.perm_node", nonNullOr(entry.permission(), "aethersky.blueprint.classic." + bundleId))
                .var("bundle.slot", entry.slot())
                .var("bundle.max_uses", entry.maxUses())
                .var("bundle.initial_radius", entry.initialRadius())
                .var("bundle.max_radius", entry.maxRadius())
                .var("bundle.default_biome", nonNullOr(entry.defaultBiome(), inheritLbl))
                .var("bundle.paste_y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : defaultLbl)
                .componentVar("bundle.preview_badge", boolBadge(loc, entry.previewEnabled()))
                .componentVar("bundle.anchor_badge", boolBadge(loc, entry.detectBedrockAnchor()))
                .componentVar("bundle.ignore_air_badge", boolBadge(loc, entry.ignoreAir()))
                .componentVar("bundle.copy_entities_badge", boolBadge(loc, entry.copyEntities()))
                .componentVar("bundle.copy_biomes_badge", boolBadge(loc, entry.copyBiomes()))
                .var("bundle.rotation", entry.rotation())
                .build();
        addon.menuRegistry().open("blueprint-editor", player, session);
    }

    private Component boolBadge(Locale loc, boolean val) {
        return addon.messages().render(loc, val ? "blueprint-editor.badge-true" : "blueprint-editor.badge-false");
    }

    Locale playerLocale(Player player) {
        String custom = api.players().getOrDefault(player.getUniqueId()).preferredLocale();
        if (custom != null && !custom.isBlank()) {
            Locale parsed = Locale.forLanguageTag(custom.replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return player.locale();
    }

    void sendPreviewFeedback(Player player, BlueprintBundle bundle, PreviewResult res) {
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

    void saveAndReopen(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry updated) {
        addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withBundle(bundleId, updated));
        openEditor(player, bundleId);
    }

    void promptText(
            Player player,
            String bundleId,
            String fieldLangKey,
            String initial,
            Consumer<String> onSubmit
    ) {
        Locale loc = playerLocale(player);
        String fieldTitle = addon.messages().raw(loc, fieldLangKey);
        player.closeInventory();
        api.ui().openTextInput(player,
                addon.messages().render(loc, "blueprint-editor.prompt-title", Placeholder.unparsed("field", fieldTitle)),
                addon.messages().render(loc, "blueprint-editor.prompt-body", Placeholder.unparsed("bundle", bundleId), Placeholder.unparsed("field", fieldTitle)),
                initial,
                onSubmit);
    }

    @Nullable String cycleSchematic(@Nullable String current, boolean allowEmpty) {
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

    static ClassicBlueprintsConfig.BundleEntry copyWith(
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

    static String nonNullOr(@Nullable String val, String fallback) {
        return val != null && !val.isBlank() ? val : fallback;
    }

    static int parseIntOr(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static @Nullable Integer parseNullableInt(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static double parseDoubleOr(String raw, double fallback) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
