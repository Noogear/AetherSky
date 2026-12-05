package com.aether.sky.addon.limits;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.hook.stacker.RoseStackerBridge;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.limit.QuotaResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;

/**
 * {@code AS-Limits} modular addon providing per-island block/entity limits, offline redstone/growth guards,
 * AFK team-activity checks, reset quotas, and {@code %aethersky_limits_*%} placeholders.
 */
public final class LimitsAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<LimitsConfig> configHandle;
    private MessageBundle messages;
    private LimitsQuotaResolver quotaResolver;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(LimitsConfig.class, ctx.dataFolder().resolve("config.yml"));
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
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_limits", messages));

        ctx.registerSetting(LimitsFlags.OFFLINE_REDSTONE);
        ctx.registerSetting(LimitsFlags.OFFLINE_GROWTH);

        this.quotaResolver = new LimitsQuotaResolver(this::effectiveConfig, () -> ctx.api().modifiers());
        ctx.registerService(QuotaResolver.class, quotaResolver, ServicePriority.HIGH);
        ctx.registerListener(new LimitsListener(ctx.api(), messages, this::effectiveConfig, quotaResolver));

        registerActionHints(ctx);
        registerAdminCommand(ctx);
        registerPlaceholders(ctx);
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (quotaResolver != null) {
            quotaResolver.clearCache();
        }
        RoseStackerBridge.invalidateCache();
    }

    @Override
    public void onDisable() {
    }

    public LimitsConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : LimitsConfig.DEFAULTS;
    }

    private void registerActionHints(AddonContext ctx) {
        ctx.registerActionHint(ActionHintRegistry.RESET_ISLAND, ac -> {
            int baseMax = effectiveConfig().maxResets();
            Player p = ac.player();
            if (baseMax <= 0 || p == null || p.hasPermission(SkyPermissions.BYPASS_LIMITS)) {
                return null;
            }
            int maxResets = ctx.api().quotas().resolveQuota(p, ac.island(), "resets", baseMax);
            if (maxResets <= 0) {
                return null;
            }
            int used = ctx.api().players().meta(p.getUniqueId()).getOrDefault(LimitsFlags.RESET_COUNT, 0);
            boolean exhausted = used >= maxResets;
            Component line = messages.render(p.locale(),
                    exhausted ? "limits.hint-resets-exhausted" : "limits.hint-resets-remaining",
                    Placeholder.unparsed("used", String.valueOf(used)),
                    Placeholder.unparsed("max", String.valueOf(maxResets)));
            return new ActionHintRegistry.ActionHint(ctx.description().id(), null, null, null, line, exhausted);
        });
    }

    private void registerAdminCommand(AddonContext ctx) {
        ctx.commandRegistry().attachAdmin(ctx.description().id(), new AdminLimitsHandler(ctx));
    }

    public final class AdminLimitsHandler {
        private final AddonContext ctx;

        AdminLimitsHandler(AddonContext ctx) {
            this.ctx = ctx;
        }

        @Sub(value = "setresets", desc = "as_limits:limits.admin-setresets-desc", category = "limits")
        @Perm(SkyPermissions.ADMIN_PLAYER)
        public void setResets(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                @Arg(min = 0, max = 10000) int count
        ) {
            handleSetResets(ctx, sender, player, count);
        }
    }

    private int handleSetResets(AddonContext ctx, CommandSender sender, String playerName, int count) {
        Locale loc = sender instanceof Player p ? p.locale() : Locale.SIMPLIFIED_CHINESE;
        UUID pid = resolvePlayerUuid(ctx, sender, loc, playerName);
        if (pid == null) {
            return 1;
        }
        int clamped = Math.max(0, count);
        ctx.api().players().meta(pid).set(LimitsFlags.RESET_COUNT, clamped);
        messages.send(sender, loc, "limits.setresets-done",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(clamped)));
        return 1;
    }

    private UUID resolvePlayerUuid(AddonContext ctx, CommandSender sender, Locale loc, String name) {
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayerExact(name) : null;
        if (online != null) {
            return online.getUniqueId();
        }
        UUID fromCache = ctx.api().players().resolveUuid(name).orElse(null);
        if (fromCache != null) {
            return fromCache;
        }
        if (Bukkit.getServer() != null) {
            OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
            if (off != null) {
                return off.getUniqueId();
            }
        }
        messages.send(sender, loc, "limits.admin-player-not-found", Placeholder.unparsed("player", name));
        return null;
    }

    private void registerPlaceholders(AddonContext ctx) {
        ctx.registerPlaceholder("limits", (player, island, subKey) -> {
            if (player == null) {
                return "";
            }
            int used = ctx.api().players().meta(player.getUniqueId()).getOrDefault(LimitsFlags.RESET_COUNT, 0);
            int baseMax = effectiveConfig().maxResets();
            Player online = player.getPlayer();
            int max = baseMax <= 0 ? 0 : ctx.api().quotas().resolveQuota(online, island, "resets", baseMax);
            return switch (subKey.toLowerCase(Locale.ROOT)) {
                case "resets" -> String.valueOf(used);
                case "max_resets" -> String.valueOf(max);
                case "resets_remaining" -> max <= 0 ? "∞" : String.valueOf(Math.max(0, max - used));
                default -> null;
            };
        });
    }
}
