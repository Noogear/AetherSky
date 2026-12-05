package com.aether.sky.core.economy;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.EconomyService.ChargeReceipt;
import com.aether.sky.api.economy.EconomyService.ChargeRequest;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.CancellableOperationEvent;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.event.IslandPreRadiusChangeEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandPreVoidRescueEvent;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.hint.ActionHintRegistry.ActionHint;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class CoreEconomyChargeListener implements Listener {
    public static final String ATTR_RECEIPT = "aethersky:charge-receipt";
    public static final String ATTR_PRICED_RADIUS = "aethersky:priced-radius";

    private record CapturedCharge(EconomyService economy, ChargeReceipt receipt, AtomicBoolean refunded) {}

    private final Supplier<CoreConfig.EconomySection> config;
    private final Supplier<EconomyService> economy;
    private final MessageBundle messages;

    public CoreEconomyChargeListener(Supplier<CoreConfig.EconomySection> config,
                                     Supplier<EconomyService> economy, MessageBundle messages) {
        this.config = config;
        this.economy = economy;
        this.messages = messages;
    }

    private CoreConfig.EconomySection.Costs costs() {
        var costs = config.get().costs();
        return costs == null ? CoreConfig.EconomySection.Costs.ZERO : costs;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreCreate(IslandPreCreateEvent event) {
        charge(event, "core:create", null, event.ownerId(), event.adminBypass(),
                MoneyMath.addClamped(scaled(costs().createIsland()), bundleCost(event)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreReset(IslandPreResetEvent event) {
        charge(event, "core:reset", event.island(), event.actor() == null ? null : event.actor().getUniqueId(), event.adminBypass(),
                MoneyMath.addClamped(scaled(costs().resetIsland()), bundleCost(event)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreRadiusChange(IslandPreRadiusChangeEvent event) {
        event.putAttribute(ATTR_PRICED_RADIUS, event.newRadius());
        charge(event, "core:expand", event.island(), event.actorId(), event.adminBypass(),
                scaled(Math.max(0, (long) event.newRadius() - event.oldRadius()) * costs().expandRadiusPerBlock()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreHomeSet(IslandPreHomeSetEvent event) {
        if (!"default".equalsIgnoreCase(event.homeName()) && event.island().geometry().home(event.homeName()).isEmpty()) {
            charge(event, "core:home", event.island(), event.actorId(), event.adminBypass(), scaled(costs().createHome()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreVoidRescue(IslandPreVoidRescueEvent event) {
        charge(event, "core:void_rescue", event.island(), event.player().getUniqueId(), false, scaled(costs().voidRescue()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOperationFailed(IslandOperationFailedEvent event) {
        refund(event.attributes(), event.operationType().name());
    }

    private static void refund(Map<String, Object> attributes, String reason) {
        if (attributes.get(ATTR_RECEIPT) instanceof CapturedCharge charge
                && charge.refunded().compareAndSet(false, true)) {
            charge.economy().refund(charge.receipt(), reason);
        }
    }

    private void charge(CancellableOperationEvent event, String reason, @Nullable Island island,
                        @Nullable UUID actor, boolean bypass, long amount) {
        var service = economy.get();
        var result = service.charge(new ChargeRequest(reason, island, actor, actor, amount, null, bypass, true, null));
        if (result.isOk()) {
            if (result.receipt() != null) {
                event.putAttribute(ATTR_RECEIPT, new CapturedCharge(service, result.receipt(), new AtomicBoolean()));
            }
            return;
        }
        var viewer = actor != null && Bukkit.getServer() != null ? Bukkit.getPlayer(actor) : null;
        var locale = viewer == null ? messages.defaultLocale() : messages.resolveLocale(viewer);
        String key = "error." + result.errorCode().asString().split(":", 2)[1].replace('_', '-');
        Component message = messages.render(locale, key, Placeholder.unparsed("cost", result.formattedRequired()));
        event.cancel("core", result.errorCode(), Map.of("cost", result.formattedRequired()), message);
    }

    public void registerHints(ActionHintRegistry registry) {
        registry.register(ActionHintRegistry.CREATE_ISLAND, "core", ac -> hint(ac, "core:create",
                MoneyMath.addClamped(scaled(costs().createIsland()), scaled(number(ac, "cost")))));
        registry.register(ActionHintRegistry.RESET_ISLAND, "core", ac -> hint(ac, "core:reset",
                MoneyMath.addClamped(scaled(costs().resetIsland()), scaled(number(ac, "cost")))));
        registry.register(ActionHintRegistry.EXPAND_RADIUS, "core", ac -> {
            double delta = number(ac, "delta");
            if (delta <= 0) delta = number(ac, "targetRadius") - number(ac, "currentRadius");
            return hint(ac, "core:expand", scaled(Math.max(0, delta) * costs().expandRadiusPerBlock()));
        });
        registry.register(ActionHintRegistry.SET_HOME, "core", ac -> hint(ac, "core:home", scaled(costs().createHome())));
        registry.register(ActionHintRegistry.VOID_RESCUE, "core", ac -> hint(ac, "core:void_rescue", scaled(costs().voidRescue())));
    }

    private @Nullable ActionHint hint(ActionHintRegistry.ActionContext ac, String reason, long amount) {
        var result = economy.get().preview(new ChargeRequest(reason, ac.island(), ac.player().getUniqueId(),
                ac.player().getUniqueId(), amount, null, false, true, null));
        if (result.status() == EconomyService.ChargeStatus.FREE) return null;
        Component status = null;
        if (!result.isOk()) {
            String key = "error." + result.errorCode().asString().split(":", 2)[1].replace('_', '-');
            status = messages.render(messages.resolveLocale(ac.player()), key,
                    Placeholder.unparsed("cost", result.formattedRequired()));
        } else if (result.receipt() != null && result.receipt().bankChargedScaled() > 0) {
            status = messages.render(messages.resolveLocale(ac.player()), "economy.bank-charge");
        }
        return new ActionHint("core", MoneyMath.fromScaled(amount), result.formattedRequired(), null, status, !result.isOk());
    }

    private static double number(ActionHintRegistry.ActionContext ac, String key) {
        return ac.params().get(key) instanceof Number number ? number.doubleValue() : 0;
    }

    private static long bundleCost(CancellableOperationEvent event) {
        return scaled(event.attribute(IslandLifecycleService.ATTR_BUNDLE_COST, Double.class).orElse(0.0));
    }

    private static long scaled(double amount) {
        return Double.isNaN(amount) || amount <= 0 ? 0 : MoneyMath.toScaled(amount);
    }
}
