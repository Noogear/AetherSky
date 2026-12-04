package com.aether.sky.addon.visuals;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.hook.DeferredPluginHook;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcService;
import com.aether.sky.api.visual.VisualService;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

/**
 * {@code AS-Visuals} modular addon providing PacketEvents holograms, NPCs, packet borders,
 * Display block/text overlays, and persisted island visual entities.
 */
public final class VisualsAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<VisualsConfig> configHandle;
    private MessageBundle messages;
    private AddonVisualService visualService;
    private IslandVisualManager visualManager;
    private volatile @Nullable PacketEventsVisualBridge.PacketVisualServices packetServices;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(VisualsConfig.class, ctx.dataFolder().resolve("config.yml"));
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
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_visuals", messages));

        BorderService fallbackBorders = ctx.api().services().find(BorderService.class).orElse(null);
        this.visualService = new AddonVisualService(this::effectiveConfig, fallbackBorders);
        this.visualManager = new IslandVisualManager(
                ctx.api().plugin(),
                ctx.api().spatial(),
                visualService,
                this::effectiveConfig,
                messages,
                () -> ctx.api().ui()
        );
        this.visualManager.setContextResolver(ctx.api().contextResolver());
        this.visualService.bindManager(visualManager);

        ctx.registerService(VisualService.class, visualService, ServicePriority.HIGH);
        ctx.registerListener(visualManager);

        if (Bukkit.getServer() != null && ctx.api().plugin() != null) {
            if (!Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
                ctx.logger().info("PacketEvents not enabled yet; AS-Visuals will hook it once enabled.");
            }
            AutoCloseable hook = DeferredPluginHook.whenEnabled(
                    ctx.api().plugin(),
                    "packetevents",
                    () -> hookPacketEvents(ctx),
                    this::shutdownPacketServices
            );
            ctx.onCleanup(hook);
        }

        ctx.onCleanup(this::shutdownPacketServices);

        VisualCommands.registerAll(
                ctx.description().id(),
                ctx.api(),
                messages,
                visualService,
                visualManager,
                this::effectiveConfig
        );
    }

    @Override
    public void onReady() {
        if (visualManager != null && packetServices != null) {
            visualManager.hydrateAll();
        }
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        var current = this.packetServices;
        if (current != null) {
            VisualsConfig cfg = effectiveConfig();
            current.holograms().setViewDistance(cfg.hologramViewDistance());
            current.holograms().setPlaceholderRefreshTicks(cfg.hologramPlaceholderRefreshTicks());
            current.holograms().setDisplayOptions(cfg.toHologramDisplayOptions());
            current.npcs().setViewDistance(cfg.npcViewDistance());
            current.npcs().setDefaultEntityType(cfg.npcDefaultEntityType());
        }
    }

    @Override
    public void onDisable() {
        shutdownPacketServices();
    }

    public VisualsConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : VisualsConfig.DEFAULTS;
    }

    private void hookPacketEvents(AddonContext ctx) {
        if (ctx.api().plugin() == null || this.packetServices != null) {
            return;
        }
        var installed = PacketEventsVisualBridge.install(
                ctx.api().plugin(),
                this::effectiveConfig,
                () -> ctx.api().messages().externalPlaceholderBackend(),
                islandId -> ctx.api().spatial().getIslandById(islandId)
                        .map(isl -> {
                            org.bukkit.entity.Player online = Bukkit.getPlayer(isl.owner());
                            return online != null ? (org.bukkit.OfflinePlayer) online : Bukkit.getOfflinePlayer(isl.owner());
                        })
                        .orElse(null)
        );
        if (installed == null) {
            return;
        }
        this.packetServices = installed;
        this.visualService.installPacketServices(installed);
        ctx.registerService(HologramService.class, installed.holograms(), ServicePriority.HIGH);
        ctx.registerService(NpcService.class, installed.npcs(), ServicePriority.HIGH);
        ctx.registerService(BorderService.class, installed.borders(), ServicePriority.HIGH);
        ctx.registerService(DisplayOverlayService.class, installed.overlays(), ServicePriority.HIGH);
        if (visualManager != null) {
            visualManager.hydrateAll();
        }
        ctx.logger().info("AS-Visuals hooked PacketEvents for holograms, NPCs, packet borders, and display overlays.");
    }

    private void shutdownPacketServices() {
        var installed = this.packetServices;
        this.packetServices = null;
        if (visualService != null) {
            visualService.installPacketServices(null);
        }
        if (installed != null) {
            installed.close();
        }
    }
}
