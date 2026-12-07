package com.aether.sky.addon.classic;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Classload-isolated optional {@code AS-UI} integration mounting {@code AS-Skyblock}'s
 * declarative {@code blueprint-manager} and {@code blueprint-editor} menus directly into
 * {@code AS-UI}'s shared {@link UiMountService} host (no second {@code DeclarativeMenuHost}).
 */
final class SkyblockBlueprintUiIntegration {

    static final String ATTR_BUNDLE_ID = "bundleId";
    private static final Pattern VALID_SCHEM_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final AddonContext ctx;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;
    private final UiMountService ui;

    private SkyblockBlueprintUiIntegration(AddonContext ctx, ClassicSkyblockAddon addon, UiMountService ui) {
        this.ctx = ctx;
        this.addon = addon;
        this.api = ctx.api();
        this.ui = ui;
    }

    static @Nullable SkyblockBlueprintUiIntegration tryRegister(AddonContext ctx, ClassicSkyblockAddon addon) {
        var uiOpt = ctx.api().services().find(UiMountService.class);
        if (uiOpt.isEmpty()) {
            return null;
        }
        SkyblockBlueprintUiIntegration integration = new SkyblockBlueprintUiIntegration(ctx, addon, uiOpt.get());
        integration.mountAll();
        return integration;
    }

    private void mountAll() {
        ctx.onCleanup(ui.registerDataSource("skyblock:bundles", (viewer, session) -> {
            List<Map.Entry<String, ClassicBlueprintsConfig.BundleEntry>> sorted =
                    new ArrayList<>(addon.blueprintsConfig().bundles().entrySet());
            sorted.sort(Comparator.comparingInt((Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> e) ->
                            e.getValue().slot() >= 0 ? e.getValue().slot() : Integer.MAX_VALUE)
                    .thenComparing(Map.Entry::getKey));

            Locale loc = playerLocale(viewer);
            String noneLbl = addon.messages().raw(loc, "blueprint-editor.val-none");
            List<UiEntry> entries = new ArrayList<>(sorted.size());
            for (Map.Entry<String, ClassicBlueprintsConfig.BundleEntry> mapEntry : sorted) {
                String id = mapEntry.getKey();
                ClassicBlueprintsConfig.BundleEntry entry = mapEntry.getValue();
                IconParts icon = splitIconSpec(entry.icon(), "GRASS_BLOCK");
                String permDisplay = entry.requirePermission()
                        ? nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id)
                        : noneLbl;
                entries.add(UiEntry.builder()
                        .attr(ATTR_BUNDLE_ID, id)
                        .var("id", id)
                        .var("bundle.icon_material", icon.material())
                        .var("bundle.icon_head", icon.head())
                        .componentVar("bundle.display_name", MM.deserialize(nonNullOr(entry.displayName(), id)))
                        .var("overworld", nonNullOr(entry.overworld(), "-"))
                        .var("nether", nonNullOr(entry.nether(), "-"))
                        .var("end", nonNullOr(entry.end(), "-"))
                        .var("cost", entry.cost())
                        .var("slot", entry.slot())
                        .var("perm", permDisplay)
                        .build());
            }
            return entries;
        }));

        registerListActions();
        registerEditorActions();
        ctx.onCleanup(ui.mountMenus(
                ctx.description().id(),
                ctx.dataFolder().resolve("menus"),
                ctx.configManager(),
                ctx.resources(),
                List.of("menus/blueprint-manager.yml", "menus/blueprint-editor.yml"),
                addon.messages()
        ));
    }

    boolean openList(Player player) {
        if (player == null || !player.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
            return false;
        }
        return ui.openMenu("blueprint-manager", player, Map.of(), Map.of());
    }

    void openEditor(Player player, String bundleId) {
        if (player == null || !player.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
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
        IconParts icon = splitIconSpec(entry.icon(), "GRASS_BLOCK");

        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("id", bundleId);
        vars.put("bundle.is_default", "default".equalsIgnoreCase(bundleId));
        vars.put("bundle.icon_material", icon.material());
        vars.put("bundle.icon_head", icon.head());
        vars.put("bundle.icon", nonNullOr(entry.icon(), "GRASS_BLOCK"));
        vars.put("bundle.display_name", MM.deserialize(nonNullOr(entry.displayName(), bundleId)));
        vars.put("bundle.overworld", nonNullOr(entry.overworld(), "-"));
        vars.put("bundle.nether", nonNullOr(entry.nether(), noneLbl));
        vars.put("bundle.end", nonNullOr(entry.end(), noneLbl));
        vars.put("bundle.cost", entry.cost());
        vars.put("bundle.require_perm", entry.requirePermission());
        vars.put("bundle.require_perm_badge", boolBadge(loc, entry.requirePermission()));
        vars.put("bundle.perm_node", nonNullOr(entry.permission(), "aethersky.blueprint.classic." + bundleId));
        vars.put("bundle.slot", entry.slot());
        vars.put("bundle.max_uses", entry.maxUses());
        vars.put("bundle.initial_size_chunks", entry.initialSizeChunks());
        vars.put("bundle.max_size_chunks", entry.maxSizeChunks());
        vars.put("bundle.default_biome", nonNullOr(entry.defaultBiome(), inheritLbl));
        vars.put("bundle.paste_y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : defaultLbl);
        vars.put("bundle.preview_badge", boolBadge(loc, entry.previewEnabled()));
        vars.put("bundle.anchor_badge", boolBadge(loc, entry.detectBedrockAnchor()));
        vars.put("bundle.ignore_air_badge", boolBadge(loc, entry.ignoreAir()));
        vars.put("bundle.copy_entities_badge", boolBadge(loc, entry.copyEntities()));
        vars.put("bundle.copy_biomes_badge", boolBadge(loc, entry.copyBiomes()));
        vars.put("bundle.rotation", entry.rotation());

        ui.openMenu("blueprint-editor", player, Map.of(ATTR_BUNDLE_ID, bundleId), vars);
    }

    private void registerListActions() {
        reg("skyblock:edit-bundle", ac -> {
            Player p = ac.viewer();
            String id = ac.attr(ATTR_BUNDLE_ID, String.class);
            if (p != null && id != null && p.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                openEditor(p, id);
            }
        });

        reg("skyblock:preview-bundle", ac -> {
            Player p = ac.viewer();
            String id = ac.attr(ATTR_BUNDLE_ID, String.class);
            if (p == null || id == null || !p.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                return;
            }
            ac.close();
            addon.blueprintBundle(id).ifPresent(b ->
                    api.blueprints().startPreviewDetailed(p, addon, b)
                            .thenAccept(res -> sendPreviewFeedback(p, b, res)));
        });

        reg("skyblock:new-bundle", ac -> {
            Player p = ac.viewer();
            if (p == null || !p.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                return;
            }
            Locale loc = playerLocale(p);
            ac.close();
            ui.openTextInput(
                    p,
                    addon.messages().render(loc, "blueprint-gui.new-id-title"),
                    addon.messages().render(loc, "blueprint-gui.new-id-prompt"),
                    "",
                    raw -> {
                        String id = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase(Locale.ROOT);
                        if (id.isEmpty()) {
                            openList(p);
                            return;
                        }
                        if (!addon.blueprintsConfig().bundles().containsKey(id)) {
                            ClassicBlueprintsConfig.BundleEntry base = ClassicBlueprintsConfig.defaultsFor(addon.config())
                                    .bundles().get("default");
                            String defaultDesc = addon.messages().raw(loc, "blueprint-gui.default-description")
                                    .replace("<id>", id);
                            ClassicBlueprintsConfig.BundleEntry created = new ClassicBlueprintsConfig.BundleEntry(
                                    "<aqua><bold>" + id + "</bold></aqua>",
                                    List.of(defaultDesc),
                                    "GRASS_BLOCK", -1,
                                    base != null ? base.overworld() : addon.config().defaultSchematic(),
                                    null, null, false, null, 0.0, 0, true,
                                    0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                                    true, true, true, 0, List.of(), 0, 0, null, null, null
                            );
                            addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withBundle(id, created));
                        }
                        openEditor(p, id);
                    }
            );
        });

        reg("skyblock:reload-bundles", ac -> {
            Player p = ac.viewer();
            if (p == null || !p.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                return;
            }
            addon.onReloadAsync().thenRun(() -> ac.runOnViewer(() -> openList(p)));
        });

        reg("skyblock:back-list", ac -> {
            Player p = ac.viewer();
            if (p != null && p.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                openList(p);
            }
        });
    }

    private void registerEditorActions() {
        regBundle("skyblock:edit-name", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-display-name", entry.displayName(),
                        val -> saveAndReopen(p, id, copyWith(entry, val, entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));

        regBundle("skyblock:edit-icon-item", this::handleEditIconFromHand);
        regBundle("skyblock:edit-icon-text", this::handleEditIconPrompt);

        regBundle("skyblock:cycle-overworld", (p, id, entry) -> {
            String next = cycleSchematic(entry.overworld(), false);
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), next, entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        regBundle("skyblock:input-overworld", this::handleOverworldPrompt);

        regBundle("skyblock:cycle-nether", (p, id, entry) -> {
            String next = cycleSchematic(entry.nether(), true);
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), next, entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        regBundle("skyblock:clear-nether", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), null, entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));

        regBundle("skyblock:cycle-end", (p, id, entry) -> {
            String next = cycleSchematic(entry.end(), true);
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), next,
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        regBundle("skyblock:clear-end", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), null,
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));

        regBundle("skyblock:edit-cost", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-vault-cost", String.valueOf(entry.cost()), val -> {
                    double cost = parseDoubleOr(val, entry.cost());
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), Math.max(0.0, cost), entry.maxUses(), entry.slot(),
                            entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        regBundle("skyblock:toggle-permission", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        !entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:input-permission", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-permission-node", nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id),
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), val.isBlank() ? null : val.trim(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));

        regBundle("skyblock:edit-slot", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-gui-slot", String.valueOf(entry.slot()), val -> {
                    int s = parseIntOr(val, entry.slot());
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), Math.max(-1, s),
                            entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        regBundle("skyblock:edit-max-uses", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-max-uses", String.valueOf(entry.maxUses()), val -> {
                    int uses = Math.max(0, parseIntOr(val, entry.maxUses()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), uses, entry.slot(),
                            entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        regBundle("skyblock:edit-initial-size", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-initial-size", String.valueOf(entry.initialSizeChunks()), val -> {
                    int ir = Math.max(0, parseIntOr(val, entry.initialSizeChunks()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            ir, entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));
        regBundle("skyblock:edit-max-size", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-max-size", String.valueOf(entry.maxSizeChunks()), val -> {
                    int mr = Math.max(0, parseIntOr(val, entry.maxSizeChunks()));
                    saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            entry.initialSizeChunks(), mr, entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        regBundle("skyblock:input-biome", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-default-biome", nonNullOr(entry.defaultBiome(), "plains"),
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialSizeChunks(), entry.maxSizeChunks(), val.isBlank() ? null : val.trim(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        regBundle("skyblock:clear-biome", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), null, entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));

        regBundle("skyblock:input-paste-y", (p, id, entry) ->
                promptText(p, id, "blueprint-editor.field-paste-y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : "100",
                        val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), parseNullableInt(val),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        regBundle("skyblock:clear-paste-y", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), null,
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));

        regBundle("skyblock:toggle-preview", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        !entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:toggle-bedrock-anchor", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), !entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:toggle-ignore-air", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), !entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:toggle-copy-entities", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), !entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:toggle-copy-biomes", (p, id, entry) ->
                saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), !entry.copyBiomes(), entry.rotation())));
        regBundle("skyblock:cycle-rotation", (p, id, entry) -> {
            int nextRot = (entry.rotation() + 90) % 360;
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), nextRot));
        });

        reg("skyblock:delete-bundle", action -> {
            Player player = action.viewer();
            String id = action.attr(ATTR_BUNDLE_ID, String.class);
            if (player == null || !player.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)
                    || id == null || "default".equalsIgnoreCase(id)) return;
            Locale locale = playerLocale(player);
            action.openConfirm("skyblock:delete-bundle-confirmed",
                    addon.messages().render(locale, "blueprint-gui.confirm-delete-title"),
                    addon.messages().render(locale, "blueprint-gui.confirm-delete-body", Placeholder.unparsed("id", id)),
                    true);
        });
        regBundle("skyblock:delete-bundle-confirmed", (player, id, entry) -> {
            if ("default".equalsIgnoreCase(id)) return;
            addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withoutBundle(id));
            openList(player);
        });
    }

    @FunctionalInterface
    private interface BundleAction {
        void accept(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry entry);
    }

    private void reg(String actionId, Consumer<UiActionContext> handler) {
        ctx.onCleanup(ui.registerAction(actionId, handler));
    }

    private void regBundle(String actionId, BundleAction action) {
        ctx.onCleanup(ui.registerAction(actionId, ac -> {
            Player player = ac.viewer();
            if (player == null || !player.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)) {
                return;
            }
            String id = ac.attr(ATTR_BUNDLE_ID, String.class);
            if (id == null) {
                openList(player);
                return;
            }
            ClassicBlueprintsConfig.BundleEntry entry = addon.blueprintsConfig().bundles().get(id);
            if (entry == null) {
                openList(player);
                return;
            }
            action.accept(player, id, entry);
        }));
    }

    private void handleEditIconFromHand(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        ItemStack cursor = p.getItemOnCursor();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (cursor.getType() != Material.AIR) {
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), cursor.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        } else if (hand.getType() != Material.AIR) {
            saveAndReopen(p, id, copyWith(entry, entry.displayName(), hand.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        } else {
            handleEditIconPrompt(p, id, entry);
        }
    }

    private void handleEditIconPrompt(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        promptText(p, id, "blueprint-editor.field-gui-icon", entry.icon(),
                val -> saveAndReopen(p, id, copyWith(entry, entry.displayName(), val.trim(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
    }

    private void handleOverworldPrompt(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        promptText(p, id, "blueprint-editor.field-overworld-schem", nonNullOr(entry.overworld(), ""), val -> {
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
                    entry.initialSizeChunks(), entry.maxSizeChunks(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
    }

    private void saveAndReopen(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry updated) {
        addon.saveBlueprintsConfigAsync(addon.blueprintsConfig().withBundle(bundleId, updated));
        openEditor(player, bundleId);
    }

    private void promptText(Player player, String bundleId, String fieldLangKey, String initial, Consumer<String> onSubmit) {
        Locale loc = playerLocale(player);
        String fieldTitle = addon.messages().raw(loc, fieldLangKey);
        player.closeInventory();
        ui.openTextInput(
                player,
                addon.messages().render(loc, "blueprint-editor.prompt-title", Placeholder.unparsed("field", fieldTitle)),
                addon.messages().render(loc, "blueprint-editor.prompt-body", Placeholder.unparsed("bundle", bundleId), Placeholder.unparsed("field", fieldTitle)),
                initial,
                onSubmit
        );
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

    private @Nullable String cycleSchematic(@Nullable String current, boolean allowEmpty) {
        List<Path> files = api.blueprints().listSchematicFiles(addon.gameModeId());
        if (files.isEmpty()) {
            return current;
        }
        List<String> names = new ArrayList<>(files.size());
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

    private Component boolBadge(Locale loc, boolean val) {
        return addon.messages().render(loc, val ? "blueprint-editor.badge-true" : "blueprint-editor.badge-false");
    }

    private Locale playerLocale(@Nullable Player player) {
        if (player == null) {
            return addon.messages().defaultLocale();
        }
        String custom = api.players().getOrDefault(player.getUniqueId()).preferredLocale();
        if (custom != null && !custom.isBlank()) {
            Locale parsed = Locale.forLanguageTag(custom.replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return player.locale();
    }

    private record IconParts(String material, String head) {
    }

    private static IconParts splitIconSpec(@Nullable String raw, String defaultMaterial) {
        if (raw == null || raw.isBlank()) {
            return new IconParts(defaultMaterial, "");
        }
        String trimmed = raw.trim();
        if (trimmed.regionMatches(true, 0, "head:", 0, 5)) {
            return new IconParts("PLAYER_HEAD", trimmed.substring(5).trim());
        }
        return new IconParts(trimmed, "");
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
            int initialSizeChunks,
            int maxSizeChunks,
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
                initialSizeChunks,
                maxSizeChunks,
                overworldY,
                cur.netherY(),
                cur.endY()
        );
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
