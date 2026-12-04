package com.aether.sky.addon.perks;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;

import java.util.Locale;

/**
 * {@code AS-Perks} modular addon providing island flight toggles, client time/weather locks,
 * optional {@code AS-UI} main panel integration, and {@code %aethersky_perks_*%} placeholders.
 */
public final class PerksAddon extends AetherAddon {

    private ConfigHandle<PerksConfig> configHandle;
    private MessageBundle messages;
    private PerksListener listener;

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(PerksConfig.class, ctx.dataFolder().resolve("config.yml"));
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
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_perks", messages));

        ctx.registerPermission(PerksFlags.ISLAND_FLY);
        ctx.registerSetting(PerksFlags.TIME_LOCK_DAY);
        ctx.registerSetting(PerksFlags.TIME_LOCK_NIGHT);
        ctx.registerSetting(PerksFlags.WEATHER_LOCK_CLEAR);
        ctx.registerSetting(PerksFlags.WEATHER_LOCK_RAIN);

        this.listener = new PerksListener(ctx.api(), messages, this::effectiveConfig);
        ctx.registerListener(listener);
        ctx.onCleanup(listener::shutdown);

        PerksCommands.registerAll(ctx.description().id(), ctx.api(), messages, listener);

        ctx.registerPlaceholder("perks", (player, island, subKey) -> {
            if (player == null) {
                return "";
            }
            if ("fly".equalsIgnoreCase(subKey) || "fly_enabled".equalsIgnoreCase(subKey)) {
                boolean enabled = ctx.api().players().meta(player.getUniqueId())
                        .getOrDefault(PerksFlags.FLY_ENABLED, false);
                return String.valueOf(enabled);
            }
            return null;
        });

        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            PerksUiIntegration.register(ctx, messages, listener);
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
        if (listener != null) {
            listener.refreshAllOnlinePlayers();
        }
    }

    @Override
    public void onDisable() {
        if (listener != null) {
            listener.shutdown();
        }
    }

    public PerksConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : PerksConfig.DEFAULTS;
    }
}
