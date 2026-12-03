package com.aether.sky.dist;

import com.aether.common.format.NumberFormatConfig;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.AetherSkyCore;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.hook.compat.CompatHooksBridge;
import com.aether.hook.DeferredPluginHook;
import com.aether.sky.hook.packetevents.PacketEventsVisualBridge;
import com.aether.sky.ui.SparrowUiService;
import com.aether.sky.world.fawe.FaweWorldEditEngine;
import com.aether.sky.world.nativeengine.NativeFoliaWorldEngine;
import org.bukkit.Bukkit;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Paper/Folia plugin entrypoint wiring {@link AetherSkyCore}, dual world-edit engines,
 * Sparrow-UI + Paper Dialog UI service, and optional PacketEvents / compat bridges.
 */
public final class AetherSkyPlugin extends JavaPlugin {

    private final VoidChunkGenerator voidGenerator = new VoidChunkGenerator();
    private @Nullable AetherSkyCore core;

    @Override
    public void onEnable() {
        try {
            this.core = new AetherSkyCore(this, this::selectWorldEngine);
            getComponentLogger().info("Runtime={} | Selected WorldEditEngine={}",
                    core.isFolia() ? "Folia" : "Paper", core.worldEdit().engineId());

            core.startup();

            SparrowUiService uiService = SparrowUiService.initialize(
                    this, core, core.configManager(),
                    () -> core.config().effectiveBlueprints(),
                    () -> core.config().economy().enabled() ? core.config().economy().changeBiomeCost() : 0.0,
                    () -> core.config().effectiveUi(),
                    () -> core.config().coop());
            core.installUiService(uiService);
            getComponentLogger().info("Initialized Sparrow-UI (PaperDialogSupported={}).", uiService.isDialogSupported());

            if (Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
                hookPacketEvents();
            } else {
                // PacketEvents is a legacy plugin; Paper does not order our optional dependency
                // before it, so the check above commonly runs too early. Stay dormant and hook the
                // moment it enables instead of silently running without holograms/NPCs/overlays.
                getComponentLogger().info("PacketEvents not enabled yet; will hook it when it enables.");
                DeferredPluginHook.whenEnabled(this, "packetevents", this::hookPacketEvents);
            }

            Supplier<CoreConfig.HooksSection> hooksSupplier = () -> core.config().effectiveHooks();
            Supplier<CoreConfig.UiSection> uiSupplier = () -> core.config().effectiveUi();
            Supplier<NumberFormatConfig> numberFormatSupplier = () -> core.config().effectiveUi().effectiveNumberFormat();
            BooleanSupplier vaultEnabledSupplier = () -> core.config().effectiveHooks().vaultEconomyEnabled();

            CompatHooksBridge.registerAll(
                    this,
                    getPluginMeta().getVersion(),
                    hooksSupplier,
                    checker -> core.environmentAndFly().setAfkChecker(checker),
                    uiSupplier
            );
            Supplier<String> currencySymbol = () -> core.config().effectiveEconomy().currencySymbol();
            core.setEconomyRediscoverer(() -> CompatHooksBridge.discoverEconomy(
                    currencySymbol, numberFormatSupplier, vaultEnabledSupplier));
            CompatHooksBridge.registerEconomyListener(
                    this, core::installEconomyService, currencySymbol, numberFormatSupplier, vaultEnabledSupplier);
            core.setHooksRefresher(() -> CompatHooksBridge.refreshHotReload(
                    hooksSupplier, checker -> core.environmentAndFly().setAfkChecker(checker)));
            core.rediscoverEconomy();
        } catch (Throwable ex) {
            getComponentLogger().error("Failed to enable AetherSky", ex);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        DeferredPluginHook.detachAll(this);
        CompatHooksBridge.unregisterAll();
        if (core != null) {
            core.shutdown();
            core = null;
        }
    }

    /**
     * Installs the PacketEvents-backed visual services. Called either during {@code onEnable} when
     * PacketEvents is already up, or later from {@link DeferredPluginHook} once it enables.
     */
    private void hookPacketEvents() {
        if (core == null) {
            return;
        }
        try {
            var visCfg = core.config().effectiveVisuals();
            var packetVisuals = PacketEventsVisualBridge.install(
                    this,
                    visCfg.hologramViewDistance(),
                    visCfg.npcViewDistance(),
                    visCfg.toHologramDisplayOptions(),
                    visCfg.npcDefaultEntityType(),
                    () -> core.config().protection());
            if (packetVisuals == null) {
                return;
            }
            core.mutableVisuals().installHologramService(packetVisuals.holograms());
            core.mutableVisuals().installNpcService(packetVisuals.npcs());
            core.mutableVisuals().installBorderService(packetVisuals.borders());
            core.mutableVisuals().installOverlayService(packetVisuals.overlays());
            getComponentLogger().info("Hooked PacketEvents for packet holograms, NPCs, borders, and Display overlays.");
        } catch (Throwable error) {
            getComponentLogger().warn("PacketEvents hook failed: {}", String.valueOf(error.getMessage()));
        }
    }

    @Override
    public @Nullable ChunkGenerator getDefaultWorldGenerator(String worldName, @Nullable String id) {
        return voidGenerator;
    }

    private WorldEditEngine selectWorldEngine(AetherSkyCore core) {
        CoreConfig.WorldEngineSection cfg = core.config().worldEngine();
        boolean fawePresent = Bukkit.getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
        boolean folia = PaperRuntime.isFolia();

        return switch (cfg.mode()) {
            case NATIVE_FOLIA -> new NativeFoliaWorldEngine(
                    this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
            case FAWE_ONLY -> {
                if (!fawePresent) {
                    throw new IllegalStateException("world-engine.mode is FAWE_ONLY, but FastAsyncWorldEdit is not enabled.");
                }
                yield new FaweWorldEditEngine(
                        core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this);
            }
            case AUTO -> {
                if (fawePresent && (!folia || cfg.allowFaweOnFolia())) {
                    yield new FaweWorldEditEngine(
                            core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this);
                }
                if (fawePresent && folia) {
                    getComponentLogger().warn("FAWE detected on Folia, falling back to NativeFoliaWorldEngine "
                            + "(set world-engine.allow-fawe-on-folia: true only if using a Folia-patched FAWE fork).");
                }
                yield new NativeFoliaWorldEngine(
                        this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
            }
        };
    }
}
