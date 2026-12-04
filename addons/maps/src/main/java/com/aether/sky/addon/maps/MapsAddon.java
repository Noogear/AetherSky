package com.aether.sky.addon.maps;

import com.aether.config.core.ConfigHandle;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import org.jetbrains.annotations.Nullable;

/**
 * {@code AS-Maps} modular addon rendering island protection rectangles onto BlueMap.
 */
public final class MapsAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<MapsConfig> configHandle;
    private @Nullable BlueMapHook blueMapHook;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(MapsConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());
    }

    @Override
    public void onEnable(AddonContext ctx) {
        reconcileBlueMap(ctx);
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (context != null) {
            reconcileBlueMap(context);
        }
    }

    @Override
    public void onDisable() {
        if (blueMapHook != null) {
            blueMapHook.close();
            blueMapHook = null;
        }
    }

    private void reconcileBlueMap(AddonContext ctx) {
        MapsConfig cfg = effectiveConfig();
        if (cfg.blueMapEnabled() && isBlueMapPresent()) {
            if (blueMapHook == null) {
                try {
                    BlueMapHook hook = new BlueMapHook(ctx.api(), this::effectiveConfig);
                    hook.install();
                    ctx.registerListener(hook);
                    ctx.onCleanup(hook);
                    this.blueMapHook = hook;
                    ctx.logger().info("AS-Maps enabled BlueMap island boundary markers ({}).",
                            cfg.effectiveBlueMapMarkerSetLabel());
                } catch (Throwable ex) {
                    ctx.logger().warn("BlueMap hook skipped: {}", ex.getMessage());
                }
            } else {
                blueMapHook.refreshAll();
            }
        } else if (blueMapHook != null) {
            blueMapHook.close();
            blueMapHook = null;
        }
    }

    public MapsConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : MapsConfig.DEFAULTS;
    }

    private static boolean isBlueMapPresent() {
        try {
            Class.forName("de.bluecolored.bluemap.api.BlueMapAPI", false, MapsAddon.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
