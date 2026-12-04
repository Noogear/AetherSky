package com.aether.sky.addon.biomes;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * {@code AS-Biomes} modular addon providing fast async FAWE (and Folia-native fallback)
 * island, chunk, and range biome replacement, seamless client biome packet refresh,
 * declarative {@code AS-UI} integration, per-biome pricing &amp; permissions, and
 * {@code %aethersky_biomes_*%} placeholders.
 */
public final class BiomesAddon extends AetherAddon {

    private ConfigHandle<BiomesConfig> configHandle;
    private MessageBundle messages;
    private BiomeService biomeService;
    private volatile boolean uiMounted;

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(BiomesConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());

        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_biomes", messages));
        ctx.registerPermission(BiomesFlags.CHANGE_BIOME);

        this.biomeService = new BiomeService(ctx.api(), this::effectiveConfig);
        ctx.registerService(BiomeService.class, biomeService, ServicePriority.NORMAL);
        ctx.registerListener(biomeService);

        BiomesCommands.registerAll(ctx.description().id(), ctx.api(), messages, biomeService, this::onReload);

        ctx.registerPlaceholder("biomes", (offlinePlayer, island, subKey) -> {
            String key = subKey != null ? subKey.trim().toLowerCase(Locale.ROOT) : "";
            Player online = offlinePlayer != null ? offlinePlayer.getPlayer() : null;
            return switch (key) {
                case "backend" -> biomeService.activeBackendId();
                case "cooldown" -> online != null ? String.valueOf(biomeService.remainingCooldownSeconds(online)) : "0";
                case "here" -> {
                    if (online == null || online.getWorld() == null) {
                        yield "";
                    }
                    try {
                        if (Bukkit.getServer() != null && !Bukkit.isOwnedByCurrentRegion(online)) {
                            yield "";
                        }
                    } catch (Throwable ignored) {
                    }
                    Location l = online.getLocation();
                    yield BiomeCatalog.formatKey(online.getWorld().getBiome(l.getBlockX(), l.getBlockY(), l.getBlockZ()).getKey());
                }
                case "current", "normal", "nether", "end" -> {
                    if (island == null) {
                        yield "";
                    }
                    World.Environment env = switch (key) {
                        case "nether" -> World.Environment.NETHER;
                        case "end" -> World.Environment.THE_END;
                        case "normal" -> World.Environment.NORMAL;
                        default -> (online != null && online.getWorld() != null)
                                ? online.getWorld().getEnvironment()
                                : World.Environment.NORMAL;
                    };
                    String raw = biomeService.recordedIslandBiome(island, env).orElse(null);
                    NamespacedKey ns = BiomeCatalog.parseKey(raw);
                    yield ns != null ? BiomeCatalog.formatKey(ns) : "";
                }
                default -> null;
            };
        });

        ensureUiMounted(ctx);
        ctx.logger().info("AS-Biomes enabled (active backend: {}, catalog entries: {}).",
                biomeService.activeBackendId(), biomeService.catalog().allEntries().size());
    }

    @Override
    public void onReady() {
        ensureUiMounted(context());
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (biomeService != null) {
            biomeService.reloadCatalog();
        }
    }

    @Override
    public void onDisable() {
        this.uiMounted = false;
    }

    private void ensureUiMounted(AddonContext ctx) {
        if (ctx == null || uiMounted) {
            return;
        }
        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            this.uiMounted = BiomesUiIntegration.register(ctx, messages, biomeService);
        }
    }

    public BiomesConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : BiomesConfig.DEFAULTS;
    }
}
