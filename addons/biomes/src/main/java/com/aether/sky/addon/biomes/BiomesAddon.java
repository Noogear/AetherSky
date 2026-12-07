package com.aether.sky.addon.biomes;

import com.aether.text.placeholder.registry.CachePolicy;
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


/**
 * {@code AS-Biomes} modular addon providing region-safe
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

        var keys = ctx.api().placeholders().contextKeys();
        ctx.placeholders("biomes")
                .global("backend", CachePolicy.none(), c -> biomeService.activeBackendId())
                .player("player_cooldown", CachePolicy.none(), c -> {
                    Player online = c.onlinePlayer();
                    return online == null ? "0" : String.valueOf(biomeService.remainingCooldownSeconds(online));
                })
                .player("current_biome", CachePolicy.none(), c -> {
                    Player online = c.onlinePlayer();
                    if (!com.aether.text.placeholder.registry.PlaceholderContext.ownsRegion(online)) return "";
                    Location loc = online.getLocation();
                    return BiomeCatalog.formatKey(loc.getWorld().getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()).getKey());
                })
                .player("island_current", CachePolicy.none(), c -> {
                    Player online = c.onlinePlayer();
                    var env = com.aether.text.placeholder.registry.PlaceholderContext.ownsRegion(online)
                            ? online.getWorld().getEnvironment() : World.Environment.NORMAL;
                    return recordedBiome(c.get(keys.ISLAND), env);
                })
                .scoped("island_normal", keys.ISLAND_ID, CachePolicy.group(3_000),
                        c -> recordedBiome(c.get(keys.ISLAND), World.Environment.NORMAL))
                .scoped("island_nether", keys.ISLAND_ID, CachePolicy.group(3_000),
                        c -> recordedBiome(c.get(keys.ISLAND), World.Environment.NETHER))
                .scoped("island_end", keys.ISLAND_ID, CachePolicy.group(3_000),
                        c -> recordedBiome(c.get(keys.ISLAND), World.Environment.THE_END))
                .register();

        ensureUiMounted(ctx);
        ctx.logger().info("AS-Biomes enabled (active backend: {}, catalog entries: {}).",
                biomeService.activeBackendId(), biomeService.catalog().allEntries().size());
    }

    private String recordedBiome(com.aether.sky.api.island.Island island, World.Environment environment) {
        if (island == null) return "";
        NamespacedKey key = BiomeCatalog.parseKey(biomeService.recordedIslandBiome(island, environment).orElse(null));
        return key == null ? "" : BiomeCatalog.formatKey(key);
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
