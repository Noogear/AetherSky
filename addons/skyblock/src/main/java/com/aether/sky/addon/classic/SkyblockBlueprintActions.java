package com.aether.sky.addon.classic;

import com.aether.gui.menu.ActionContext;
import com.aether.gui.menu.ActionResult;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Declarative {@link MenuModule} registering all {@code AS-skyblock} blueprint manager/editor
 * typed {@code call:} actions.
 */
final class SkyblockBlueprintActions implements MenuModule {

    private static final Pattern VALID_SCHEM_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private final SkyblockBlueprintManagerGui gui;

    SkyblockBlueprintActions(SkyblockBlueprintManagerGui gui) {
        this.gui = gui;
    }

    @Override
    public void register(MenuRegistry registry) {
        registerListActions(registry);
        registerEditorActions(registry);
    }

    private void registerListActions(MenuRegistry registry) {
        registry.registerAction("edit-bundle", ctx -> {
            Player p = ctx.player();
            if (!p.hasPermission("aethersky.admin")) {
                return ActionResult.FAIL;
            }
            gui.openEditor(p, ctx.require(SkyblockBlueprintManagerGui.BUNDLE_ID));
            return ActionResult.OK;
        }, SkyblockBlueprintManagerGui.BUNDLE_ID);

        registry.registerAction("preview-bundle", ctx -> {
            Player p = ctx.player();
            if (!p.hasPermission("aethersky.admin")) {
                return ActionResult.FAIL;
            }
            String id = ctx.require(SkyblockBlueprintManagerGui.BUNDLE_ID);
            p.closeInventory();
            gui.addon.blueprintBundle(id).ifPresent(b ->
                    gui.api.blueprints().startPreviewDetailed(p, gui.addon, b)
                            .thenAccept(res -> gui.sendPreviewFeedback(p, b, res)));
            return ActionResult.OK;
        }, SkyblockBlueprintManagerGui.BUNDLE_ID);

        registry.registerAction("new-bundle", ctx -> {
            Player p = ctx.player();
            if (!p.hasPermission("aethersky.admin")) {
                return ActionResult.FAIL;
            }
            Locale loc = gui.playerLocale(p);
            p.closeInventory();
            gui.api.ui().openTextInput(p,
                    gui.addon.messages().render(loc, "blueprint-gui.new-id-title"),
                    gui.addon.messages().render(loc, "blueprint-gui.new-id-prompt"),
                    "",
                    raw -> {
                        String id = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase(Locale.ROOT);
                        if (id.isEmpty()) {
                            gui.openList(p);
                            return;
                        }
                        if (!gui.addon.blueprintsConfig().bundles().containsKey(id)) {
                            ClassicBlueprintsConfig.BundleEntry created = ClassicBlueprintsConfig.defaultsFor(gui.addon.config())
                                    .bundles().get("default");
                            String defaultDesc = gui.addon.messages().raw(loc, "blueprint-gui.default-description")
                                    .replace("<id>", id);
                            ClassicBlueprintsConfig.BundleEntry clean = new ClassicBlueprintsConfig.BundleEntry(
                                    "<aqua><bold>" + id + "</bold></aqua>",
                                    List.of(defaultDesc),
                                    "GRASS_BLOCK", -1,
                                    created != null ? created.overworld() : gui.addon.config().defaultSchematic(),
                                    null, null, false, null, 0.0, 0, true,
                                    0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                                    true, true, true, 0, List.of(), 0, 0, null, null, null
                            );
                            gui.addon.saveBlueprintsConfigAsync(gui.addon.blueprintsConfig().withBundle(id, clean));
                        }
                        gui.openEditor(p, id);
                    });
            return ActionResult.OK;
        });

        registry.registerAction("reload-bundles", ctx -> {
            Player p = ctx.player();
            if (!p.hasPermission("aethersky.admin")) {
                return ActionResult.FAIL;
            }
            gui.addon.onReloadAsync().thenRun(() ->
                    p.getScheduler().run(gui.api.plugin(), t -> gui.openList(p), null));
            return ActionResult.OK;
        });

        registry.registerAction("back-list", ctx -> {
            Player p = ctx.player();
            if (p.hasPermission("aethersky.admin")) {
                gui.openList(p);
            }
        });
    }

    private void registerEditorActions(MenuRegistry registry) {
        registerBundleAction(registry, "edit-name", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-display-name", entry.displayName(),
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, val, entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));

        registerBundleAction(registry, "edit-icon-item", this::handleEditIconFromHand);
        registerBundleAction(registry, "edit-icon-text", this::handleEditIconPrompt);
        registerBundleClickAction(registry, "edit-icon", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                handleEditIconPrompt(p, id, entry);
            } else if (ct == ClickType.LEFT) {
                handleEditIconFromHand(p, id, entry);
            }
        });

        registerBundleAction(registry, "cycle-overworld", (p, id, entry) -> {
            String next = gui.cycleSchematic(entry.overworld(), false);
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), next, entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        registerBundleAction(registry, "input-overworld", this::handleOverworldPrompt);
        registerBundleClickAction(registry, "edit-overworld", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                handleOverworldPrompt(p, id, entry);
            } else if (ct == ClickType.LEFT) {
                String next = gui.cycleSchematic(entry.overworld(), false);
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), next, entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            }
        });

        registerBundleAction(registry, "cycle-nether", (p, id, entry) -> {
            String next = gui.cycleSchematic(entry.nether(), true);
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), next, entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        registerBundleAction(registry, "clear-nether", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), null, entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleClickAction(registry, "edit-nether", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct != ClickType.LEFT && ct != ClickType.RIGHT) return;
            String next = ct == ClickType.RIGHT ? null : gui.cycleSchematic(entry.nether(), true);
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), next, entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });

        registerBundleAction(registry, "cycle-end", (p, id, entry) -> {
            String next = gui.cycleSchematic(entry.end(), true);
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), next,
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
        registerBundleAction(registry, "clear-end", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), null,
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleClickAction(registry, "edit-end", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct != ClickType.LEFT && ct != ClickType.RIGHT) return;
            String next = ct == ClickType.RIGHT ? null : gui.cycleSchematic(entry.end(), true);
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), next,
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });

        registerBundleAction(registry, "edit-cost", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-vault-cost", String.valueOf(entry.cost()), val -> {
                    double cost = SkyblockBlueprintManagerGui.parseDoubleOr(val, entry.cost());
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), Math.max(0.0, cost), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        registerBundleAction(registry, "toggle-permission", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        !entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "input-permission", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-permission-node", SkyblockBlueprintManagerGui.nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id),
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), val.isBlank() ? null : val.trim(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registerBundleClickAction(registry, "edit-permission", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                gui.promptText(p, id, "blueprint-editor.field-permission-node", SkyblockBlueprintManagerGui.nonNullOr(entry.permission(), "aethersky.blueprint.classic." + id),
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), val.isBlank() ? null : val.trim(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            } else if (ct == ClickType.LEFT) {
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        !entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            }
        });

        registerBundleAction(registry, "edit-slot", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-gui-slot", String.valueOf(entry.slot()), val -> {
                    int s = SkyblockBlueprintManagerGui.parseIntOr(val, entry.slot());
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), Math.max(-1, s),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        registerBundleAction(registry, "edit-max-uses", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-max-uses", String.valueOf(entry.maxUses()), val -> {
                    int uses = Math.max(0, SkyblockBlueprintManagerGui.parseIntOr(val, entry.maxUses()));
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), uses, entry.slot(),
                            entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));

        registerBundleAction(registry, "edit-initial-radius", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-initial-radius", String.valueOf(entry.initialRadius()), val -> {
                    int ir = Math.max(0, SkyblockBlueprintManagerGui.parseIntOr(val, entry.initialRadius()));
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            ir, entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));
        registerBundleAction(registry, "edit-max-radius", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-max-radius", String.valueOf(entry.maxRadius()), val -> {
                    int mr = Math.max(0, SkyblockBlueprintManagerGui.parseIntOr(val, entry.maxRadius()));
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), mr, entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                }));
        registerBundleClickAction(registry, "edit-radius", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                gui.promptText(p, id, "blueprint-editor.field-max-radius", String.valueOf(entry.maxRadius()), val -> {
                    int mr = Math.max(0, SkyblockBlueprintManagerGui.parseIntOr(val, entry.maxRadius()));
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            entry.initialRadius(), mr, entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                });
            } else if (ct == ClickType.LEFT) {
                gui.promptText(p, id, "blueprint-editor.field-initial-radius", String.valueOf(entry.initialRadius()), val -> {
                    int ir = Math.max(0, SkyblockBlueprintManagerGui.parseIntOr(val, entry.initialRadius()));
                    gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                            entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                            ir, entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                            entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
                });
            }
        });

        registerBundleAction(registry, "input-biome", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-default-biome", SkyblockBlueprintManagerGui.nonNullOr(entry.defaultBiome(), "plains"),
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), val.isBlank() ? null : val.trim(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registerBundleAction(registry, "clear-biome", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), null, entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleClickAction(registry, "edit-biome", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), null, entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else if (ct == ClickType.LEFT) {
                gui.promptText(p, id, "blueprint-editor.field-default-biome", SkyblockBlueprintManagerGui.nonNullOr(entry.defaultBiome(), "plains"),
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), val.isBlank() ? null : val.trim(), entry.overworldY(),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            }
        });

        registerBundleAction(registry, "input-paste-y", (p, id, entry) ->
                gui.promptText(p, id, "blueprint-editor.field-paste-y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : "100",
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), SkyblockBlueprintManagerGui.parseNullableInt(val),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()))));
        registerBundleAction(registry, "clear-paste-y", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), null,
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleClickAction(registry, "edit-paste-y", (ctx, p, id, entry) -> {
            ClickType ct = ctx.click() != null ? ctx.click().clickType() : null;
            if (ct == ClickType.RIGHT) {
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), null,
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
            } else if (ct == ClickType.LEFT) {
                gui.promptText(p, id, "blueprint-editor.field-paste-y", entry.overworldY() != null ? String.valueOf(entry.overworldY()) : "100",
                        val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                                entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                                entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), SkyblockBlueprintManagerGui.parseNullableInt(val),
                                entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
            }
        });

        registerBundleAction(registry, "toggle-preview", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        !entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "toggle-bedrock-anchor", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), !entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "toggle-ignore-air", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), !entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "toggle-copy-entities", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), !entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "toggle-copy-biomes", (p, id, entry) ->
                gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), !entry.copyBiomes(), entry.rotation())));
        registerBundleAction(registry, "cycle-rotation", (p, id, entry) -> {
            int nextRot = (entry.rotation() + 90) % 360;
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), nextRot));
        });

        registerBundleAction(registry, "delete-bundle", (p, id, entry) -> {
            if (!"default".equalsIgnoreCase(id)) {
                Locale loc = gui.playerLocale(p);
                gui.api.ui().openConfirm(p,
                        gui.addon.messages().render(loc, "blueprint-gui.confirm-delete-title"),
                        gui.addon.messages().render(loc, "blueprint-gui.confirm-delete-body", Placeholder.unparsed("id", id)),
                        () -> {
                            gui.addon.saveBlueprintsConfigAsync(gui.addon.blueprintsConfig().withoutBundle(id));
                            gui.openList(p);
                        });
            }
        });
    }

    @FunctionalInterface
    private interface BundleAction {
        void accept(Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry entry);
    }

    @FunctionalInterface
    private interface BundleClickAction {
        void accept(ActionContext ctx, Player player, String bundleId, ClassicBlueprintsConfig.BundleEntry entry);
    }

    private void registerBundleAction(MenuRegistry registry, String id, BundleAction action) {
        registry.registerAction(id, ctx -> {
            return withBundle(ctx, action);
        }, SkyblockBlueprintManagerGui.BUNDLE_ID);
    }

    private void registerBundleClickAction(MenuRegistry registry, String id, BundleClickAction action) {
        registry.registerAction(id, ctx -> {
            return withBundle(ctx, (p, bid, entry) -> action.accept(ctx, p, bid, entry));
        }, SkyblockBlueprintManagerGui.BUNDLE_ID);
    }

    private ActionResult withBundle(ActionContext ctx, BundleAction action) {
        Player player = ctx.player();
        if (!player.hasPermission("aethersky.admin")) {
            return ActionResult.FAIL;
        }
        String id = ctx.require(SkyblockBlueprintManagerGui.BUNDLE_ID);
        ClassicBlueprintsConfig.BundleEntry entry = gui.addon.blueprintsConfig().bundles().get(id);
        if (entry == null) {
            gui.openList(player);
            return ActionResult.FAIL;
        }
        action.accept(player, id, entry);
        return ActionResult.OK;
    }

    private void handleEditIconFromHand(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        ItemStack cursor = p.getItemOnCursor();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (cursor.getType() != Material.AIR) {
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), cursor.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        } else if (hand.getType() != Material.AIR) {
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), hand.getType().name(), entry.overworld(), entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        } else {
            handleEditIconPrompt(p, id, entry);
        }
    }

    private void handleEditIconPrompt(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        gui.promptText(p, id, "blueprint-editor.field-gui-icon", entry.icon(),
                val -> gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), val.trim(), entry.overworld(), entry.nether(), entry.end(),
                        entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                        entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                        entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation())));
    }

    private void handleOverworldPrompt(Player p, String id, ClassicBlueprintsConfig.BundleEntry entry) {
        gui.promptText(p, id, "blueprint-editor.field-overworld-schem", SkyblockBlueprintManagerGui.nonNullOr(entry.overworld(), ""), val -> {
            String trimmed = val != null ? val.trim() : "";
            if (trimmed.isEmpty()
                    || !VALID_SCHEM_NAME.matcher(trimmed).matches()
                    || ClassicSkyblockAddon.resolveSafeSchematic(gui.addon.schematicsDirectory(), trimmed) == null) {
                gui.addon.messages().send(p, "blueprint-gui.invalid-schematic");
                gui.openEditor(p, id);
                return;
            }
            gui.saveAndReopen(p, id, SkyblockBlueprintManagerGui.copyWith(entry, entry.displayName(), entry.icon(), trimmed, entry.nether(), entry.end(),
                    entry.requirePermission(), entry.permission(), entry.cost(), entry.maxUses(), entry.slot(),
                    entry.initialRadius(), entry.maxRadius(), entry.defaultBiome(), entry.overworldY(),
                    entry.previewEnabled(), entry.detectBedrockAnchor(), entry.ignoreAir(), entry.copyEntities(), entry.copyBiomes(), entry.rotation()));
        });
    }
}
