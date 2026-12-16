package com.aether.sky.addon.advancements;

import com.aether.advancement.AdvancementService;
import com.aether.advancement.config.DeclarativeAdvancementLoader;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Isolated {@code AS-Advancements} addon bridging AetherSky islands to {@code AetherLib}'s
 * shared trigger/advancement engines and optional {@code AetherQuests} challenge/quest runtime
 * with full per-addon cleanup on unload.
 */
public final class AdvancementsAddon extends AetherAddon {

    private static final String DEFAULT_TAB = "achievements/tabs/island_journey.yml";

    private AddonContext context;
    private MessageBundle messages;
    private AdvancementService engine;
    private IslandAdvancementBridge bridge;
    private String addonId;
    private boolean packTracked;
    private AutoCloseable challengePack;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.addonId = ctx.description().id();
        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        var hostPlugin = ctx.api().plugin();
        this.engine = AdvancementService.find(hostPlugin);
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_advancements", messages));

        var scopes = new SkyIslandScopeProvider(
                ctx.api().spatial(),
                id -> Bukkit.getServer() != null && Bukkit.getPlayer(id) != null,
                ownerId -> ctx.api().players() != null ? ctx.api().players().resolveName(ownerId) : null
        );
        var teamPolicy = new SkyTeamAdvancementPolicy(scopes, ctx.api().permissions());
        this.bridge = new IslandAdvancementBridge(ctx.api(), engine, scopes, teamPolicy);
        bridge.bind(ctx, hostPlugin);
        ctx.registerListener(bridge);
        if (ctx.api().addons().getAddon("as_biomes").isPresent()) {
            BiomeSignalBridge.register(ctx, hostPlugin, bridge);
        }
        var boundBridge = bridge;
        ctx.trackTask(new AetherScheduler(hostPlugin).runGlobalTimer(_ -> boundBridge.sampleLevels(), 10L, 10L));

        boolean questsEnabled = isQuestsEnabled(hostPlugin);
        if (engine != null || questsEnabled) {
            ctx.onCleanup(QuestAddonSupport.registerScanPolicy(ctx, scopes));
        }
        if (questsEnabled) {
            var chlPlaceholders = QuestAddonSupport.bindPlaceholders(ctx, addonId);
            if (chlPlaceholders != null) {
                ctx.onCleanup(chlPlaceholders);
            }
            ctx.onCleanup(this::unloadChallenges);
            reloadChallenges();
        }

        if (engine != null) {
            ctx.onCleanup(engine.messages().mountNamespace("as_advancements", messages));
            ctx.onCleanup(engine.bindPlaceholders(addonId, ctx.placeholders("adv")));
            packTracked = false;
            reloadPack();
        }

        if (engine == null && !questsEnabled) {
            return;
        }
        AdvancementsCommands.register(ctx, addonId, messages);
        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            AdvancementsUiIntegration.register(ctx, addonId, messages);
        }
    }

    @Override
    public void onReload() {
        if (messages != null) {
            messages.reload();
        }
        if (context == null) return;
        boolean hasAdvancements = engine != null;
        boolean hasQuests = isQuestsEnabled(context.api().plugin());
        if (hasAdvancements || hasQuests) {
            new AetherScheduler(context.api().plugin()).runGlobal(() -> {
                if (hasAdvancements) reloadPack();
                if (hasQuests) reloadChallenges();
            });
        }
    }

    @Override
    public void onDisable() {
        packTracked = false;
        bridge = null;
        engine = null;
    }

    static boolean isQuestsEnabled(Plugin hostPlugin) {
        var server = hostPlugin == null ? null : hostPlugin.getServer();
        return server != null && server.getPluginManager().isPluginEnabled("AetherQuests");
    }

    private void reloadChallenges() {
        try {
            var replacement = QuestAddonSupport.loadChallenges(context);
            unloadChallenges();
            challengePack = replacement;
        } catch (Exception error) {
            context.logger().warn("Failed loading AS-Advancements challenges", error);
        }
    }

    private void unloadChallenges() {
        if (challengePack == null) return;
        try {
            challengePack.close();
        } catch (Exception error) {
            context.logger().warn("Failed unloading AS-Advancements challenges", error);
        } finally {
            challengePack = null;
        }
    }

    void reloadPack() {
        if (engine == null || context == null) return;
        Path root = context.dataFolder();
        Path defaultTab = root.resolve(DEFAULT_TAB);
        try {
            if (Files.notExists(defaultTab)) {
                Files.createDirectories(defaultTab.getParent());
                try (var input = context.resources().open(DEFAULT_TAB)) {
                    if (input == null) throw new IOException("Missing bundled resource: " + DEFAULT_TAB);
                    Files.copy(input, defaultTab);
                }
            }
            var loader = new DeclarativeAdvancementLoader(engine.triggers().actions().registry());
            var settings = engine.settings();
            var pack = loader.directory(root.resolve("achievements"), addonId, settings);
            var handle = engine.registerPack(context.api().plugin(), addonId, pack, settings);
            if (!packTracked) {
                context.onCleanup(handle);
                packTracked = true;
            }
        } catch (Exception error) {
            context.logger().warn("Failed loading AS-Advancements pack from {}", root, error);
        }
    }
}
