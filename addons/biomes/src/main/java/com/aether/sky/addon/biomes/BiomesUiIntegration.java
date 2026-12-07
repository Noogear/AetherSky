package com.aether.sky.addon.biomes;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Classload-isolated optional {@code AS-UI} integration mounting the pinned {@code @ext:as_biomes:main}
 * button onto the main island control panel and declarative {@code biomes} menu supporting live scope
 * switching ({@link BiomeScope#ISLAND}, {@link BiomeScope#CHUNK}, {@link BiomeScope#RANGE}) and
 * custom range radius input.
 */
final class BiomesUiIntegration {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String ATTR_BIOME_KEY = "biomeKey";

    private BiomesUiIntegration() {
    }

    static boolean register(AddonContext ctx, MessageBundle messages, BiomeService service) {
        var uiOpt = ctx.api().services().find(UiMountService.class);
        if (uiOpt.isEmpty()) {
            return false;
        }
        UiMountService ui = uiOpt.get();

        ctx.api().services().find(MenuExtensionRegistry.class).ifPresent(ext ->
                ctx.onCleanup(ext.registerButton("main", PanelButton.of(
                        "as_biomes:main",
                        ctx.description().id(),
                        110,
                        session -> {
                            Player viewer = session.viewer();
                            Island isl = session.island();
                            Locale loc = viewer != null ? viewer.locale() : messages.defaultLocale();
                            World.Environment env = resolveEnv(viewer);
                            Component currentComp = resolveRecordedComponent(messages, loc, service, isl, env);
                            return PanelIcon.builder(Material.GRASS_BLOCK)
                                    .name(messages.render(loc, "biomes.ui-main-btn"))
                                    .addLore(messages.render(loc, "biomes.ui-main-lore-current",
                                            Placeholder.component("biome", currentComp)))
                                    .addLore(messages.render(loc, "biomes.ui-main-lore-open"))
                                    .build();
                        },
                        ac -> {
                            Player viewer = ac.viewer();
                            Island isl = ac.island();
                            if (viewer == null || isl == null) {
                                return;
                            }
                            openMenu(ctx.api(), viewer, isl, ac.gameMode(), service);
                        }
                )))
        );

        ctx.onCleanup(ui.registerDataSource("biomes:catalog", (viewer, session) -> {
            Island isl = session.island();
            if (viewer == null || isl == null) {
                return List.of();
            }
            Locale loc = viewer.locale();
            World.Environment env = resolveEnv(viewer);
            BiomeScope scope = selectedScope(ctx.api(), viewer, service.config());
            boolean canEdit = service.canChangeBiome(viewer, isl) && service.canUseScope(viewer, scope);
            String recorded = service.recordedIslandBiome(isl, env).orElse(null);
            NamespacedKey recordedKey = BiomeCatalog.parseKey(recorded);

            List<BiomeCatalog.CatalogEntry> list = service.catalog().entriesForEnvironment(env);
            List<UiEntry> entries = new ArrayList<>(list.size());
            for (BiomeCatalog.CatalogEntry entry : list) {
                boolean hasPerm = entry.hasPermission(viewer);
                boolean isCurrent = scope == BiomeScope.ISLAND && entry.key().equals(recordedKey);
                var preview = service.previewCost(viewer, isl, entry, scope);
                Component costLine = switch (preview.status()) {
                    case FREE -> messages.render(loc, "biomes.ui-item-free");
                    case ECONOMY_UNAVAILABLE -> ctx.api().messages().render(loc, "error.economy-unavailable");
                    case BANK_NO_PERMISSION -> ctx.api().messages().render(loc, "error.bank-no-permission");
                    default -> messages.render(loc, "biomes.ui-item-cost",
                            Placeholder.unparsed("cost", preview.formattedRequired()));
                };

                List<String> extraLore = new ArrayList<>();
                for (String descLine : entry.description()) {
                    if (descLine != null && !descLine.isBlank()) {
                        extraLore.add(descLine);
                    }
                }
                extraLore.add(MM.serialize(costLine));
                if (isCurrent) {
                    extraLore.add(MM.serialize(messages.render(loc, "biomes.ui-item-current")));
                }
                if (!hasPerm) {
                    extraLore.add(MM.serialize(messages.render(loc, "biomes.ui-item-locked")));
                } else if (!canEdit) {
                    extraLore.add(MM.serialize(messages.render(loc, "biomes.ui-item-readonly")));
                } else {
                    extraLore.add(MM.serialize(messages.render(loc, "biomes.ui-item-click")));
                }

                entries.add(UiEntry.builder()
                        .attr(ATTR_BIOME_KEY, entry.key().asString())
                        .var("biome.key", entry.shortOrFullKey())
                        .var("biome.material", entry.icon().name())
                        .var("biome.is_current", isCurrent)
                        .var("biome.locked", !hasPerm)
                        .componentVar("biome.name", entry.displayComponent())
                        .loreVar("biome.lore", extraLore)
                        .build());
            }
            return entries;
        }));

        ctx.onCleanup(ui.registerAction("biomes:mode-island", ac -> switchScope(ctx.api(), ac, service, BiomeScope.ISLAND)));
        ctx.onCleanup(ui.registerAction("biomes:mode-chunk", ac -> switchScope(ctx.api(), ac, service, BiomeScope.CHUNK)));
        ctx.onCleanup(ui.registerAction("biomes:mode-range", ac -> switchScope(ctx.api(), ac, service, BiomeScope.RANGE)));

        ctx.onCleanup(ui.registerAction("biomes:range-input", ac -> {
            Player p = ac.viewer();
            Island isl = ac.island();
            if (p == null || isl == null) {
                return;
            }
            BiomesConfig cfg = service.config();
            Locale loc = p.locale();
            int current = selectedRadius(ctx.api(), p, cfg);
            GameModeAddon gm = ac.gameMode();
            ui.openTextInput(
                    p,
                    messages.render(loc, "biomes.ui-range-input-title"),
                    messages.render(loc, "biomes.ui-range-input-prompt",
                            Placeholder.unparsed("min", "1"),
                            Placeholder.unparsed("max", String.valueOf(cfg.maxRangeRadius()))),
                    String.valueOf(current),
                    raw -> {
                        try {
                            int parsed = Integer.parseInt(raw.trim());
                            if (parsed < 1 || parsed > cfg.maxRangeRadius()) {
                                messages.send(p, "biomes.invalid-radius",
                                        Placeholder.unparsed("range", "1-" + cfg.maxRangeRadius()));
                            } else {
                                var meta = ctx.api().players().meta(p.getUniqueId());
                                meta.set(BiomesFlags.UI_SELECTED_RADIUS, parsed);
                                meta.set(BiomesFlags.UI_SELECTED_SCOPE, BiomeScope.RANGE.name());
                            }
                        } catch (NumberFormatException ex) {
                            messages.send(p, "biomes.invalid-radius",
                                    Placeholder.unparsed("range", "1-" + cfg.maxRangeRadius()));
                        }
                        openMenu(ctx.api(), p, isl, gm, service);
                    }
            );
        }));

        ctx.onCleanup(ui.registerAction("biomes:apply", ac -> {
            Player p = ac.viewer();
            Island isl = ac.island();
            String rawKey = ac.attr(ATTR_BIOME_KEY, String.class);
            if (p == null || isl == null || rawKey == null) {
                return;
            }
            NamespacedKey key = BiomeCatalog.parseKey(rawKey);
            if (key == null) {
                return;
            }
            BiomesConfig cfg = service.config();
            BiomeScope scope = selectedScope(ctx.api(), p, cfg);
            int radius = selectedRadius(ctx.api(), p, cfg);
            ac.close();
            service.changeBiomeAsPlayer(p, isl, key, scope, radius)
                    .thenAccept(res -> ac.runOnViewer(() -> BiomesCommands.sendResultFeedback(messages, p, res)));
        }));

        ctx.onCleanup(ui.registerAction("biomes:back-main", UiActionContext::reopenMainPanel));
        ctx.onCleanup(ui.mountMenus(
                ctx.description().id(),
                ctx.dataFolder().resolve("menus"),
                ctx.configManager(),
                ctx.resources(),
                List.of("menus/biomes.yml"),
                messages
        ));
        return true;
    }

    static boolean openMenu(
            AetherSkyProvider api,
            Player player,
            Island island,
            @Nullable GameModeAddon gm,
            BiomeService service
    ) {
        return api.services().find(UiMountService.class)
                .map(ui -> {
                    BiomesConfig cfg = service.config();
                    BiomeScope scope = selectedScope(api, player, cfg);
                    int radius = selectedRadius(api, player, cfg);
                    int diameter = radius * 2 + 1;
                    int islandDiameter = island.geometry().sizeBlocks();
                    Location loc = player.getLocation();
                    World world = loc.getWorld();
                    World.Environment env = world != null ? world.getEnvironment() : World.Environment.NORMAL;
                    Component hereComp = Component.text("-");
                    if (world != null) {
                        Biome b = world.getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
                        hereComp = BiomeCatalog.localizedName(b, b.getKey());
                    }
                    String recordedRaw = service.recordedIslandBiome(island, env).orElse(null);
                    NamespacedKey recordedKey = BiomeCatalog.parseKey(recordedRaw);
                    Component recordedComp = recordedKey != null
                            ? BiomeCatalog.localizedName(BiomeCatalog.resolveBiome(recordedKey), recordedKey)
                            : Component.text("-");

                    Map<String, Object> attrs = new LinkedHashMap<>();
                    attrs.put("island", island);
                    if (gm != null) {
                        attrs.put("gameMode", gm);
                    }
                    Map<String, Object> vars = new LinkedHashMap<>();
                    vars.put("scope.island", scope == BiomeScope.ISLAND);
                    vars.put("scope.chunk", scope == BiomeScope.CHUNK);
                    vars.put("scope.range", scope == BiomeScope.RANGE);
                    vars.put("range.radius", radius);
                    vars.put("range.diameter", diameter);
                    vars.put("range.max", cfg.maxRangeRadius());
                    vars.put("island.diameter", islandDiameter);
                    vars.put("island.size_chunks", island.geometry().sizeChunks());
                    vars.put("chunk.x", loc.getBlockX() >> 4);
                    vars.put("chunk.z", loc.getBlockZ() >> 4);
                    vars.put("biome.dimension", env.name());
                    vars.put("biome.here", hereComp);
                    vars.put("biome.recorded", recordedComp);
                    vars.put("biome.backend", service.activeBackendId());
                    vars.put("biome.cooldown", service.remainingCooldownSeconds(player));
                    return ui.openMenu("biomes", player, attrs, vars);
                })
                .orElse(false);
    }

    private static void switchScope(AetherSkyProvider api, UiActionContext ac, BiomeService service, BiomeScope next) {
        Player p = ac.viewer();
        Island isl = ac.island();
        if (p == null || isl == null) {
            return;
        }
        api.players().meta(p.getUniqueId()).set(BiomesFlags.UI_SELECTED_SCOPE, next.name());
        openMenu(api, p, isl, ac.gameMode(), service);
    }

    private static BiomeScope selectedScope(AetherSkyProvider api, Player player, BiomesConfig cfg) {
        String raw = api.players().meta(player.getUniqueId()).get(BiomesFlags.UI_SELECTED_SCOPE).orElse(null);
        return BiomeScope.parseOrDefault(raw, cfg.effectiveDefaultScope());
    }

    private static int selectedRadius(AetherSkyProvider api, Player player, BiomesConfig cfg) {
        int raw = api.players().meta(player.getUniqueId())
                .getOrDefault(BiomesFlags.UI_SELECTED_RADIUS, cfg.defaultRangeRadius());
        return cfg.clampRangeRadius(raw);
    }

    private static World.Environment resolveEnv(@Nullable Player player) {
        if (player != null && player.getWorld() != null) {
            return player.getWorld().getEnvironment();
        }
        return World.Environment.NORMAL;
    }

    private static Component resolveRecordedComponent(
            MessageBundle messages,
            Locale loc,
            BiomeService service,
            @Nullable Island island,
            World.Environment env
    ) {
        if (island == null) {
            return messages.render(loc, "biomes.unknown-recorded");
        }
        String raw = service.recordedIslandBiome(island, env).orElse(null);
        NamespacedKey key = BiomeCatalog.parseKey(raw);
        if (key == null) {
            return messages.render(loc, "biomes.unknown-recorded");
        }
        return BiomeCatalog.localizedName(BiomeCatalog.resolveBiome(key), key);
    }
}
