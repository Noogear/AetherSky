package com.aether.sky.addon.economy;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.CancellableOperationEvent;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.event.IslandPreBiomeChangeEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.event.IslandPreRadiusChangeEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandPreVoidRescueEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.SkyErrorCodes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Event-driven economy charge &amp; automatic rollback listener for {@code AS-Economy}.
 */
public final class EconomyBridgeListener implements Listener {

    public static final String SOURCE_ID = "as_economy";
    public static final String ATTR_RECEIPT = "as_economy:receipt";

    public record ChargeReceipt(UUID payerId, double amount) {}

    private final Supplier<EconomyConfig> config;
    private final Supplier<EconomyService> economySupplier;
    private final @Nullable MessageBundle messages;

    public EconomyBridgeListener(
            Supplier<EconomyConfig> config,
            Supplier<EconomyService> economySupplier,
            @Nullable MessageBundle messages
    ) {
        this.config = config;
        this.economySupplier = economySupplier;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreCreate(IslandPreCreateEvent event) {
        if (event.adminBypass()) {
            return;
        }
        double bundleCost = event.attribute(IslandLifecycleService.ATTR_BUNDLE_COST, Double.class).orElse(0.0);
        double total = Math.max(0.0, config.get().createIslandCost()) + Math.max(0.0, bundleCost);
        chargeOrCancel(event, event.ownerId(), total, null);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreReset(IslandPreResetEvent event) {
        if (event.adminBypass()) {
            return;
        }
        double bundleCost = event.attribute(IslandLifecycleService.ATTR_BUNDLE_COST, Double.class).orElse(0.0);
        double total = Math.max(0.0, config.get().resetIslandCost()) + Math.max(0.0, bundleCost);
        UUID payer = resolvePayer(event.island(), event.actor() != null ? event.actor().getUniqueId() : null);
        chargeOrCancel(event, payer, total, null);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreRadiusChange(IslandPreRadiusChangeEvent event) {
        int delta = event.newRadius() - event.oldRadius();
        if (delta <= 0) {
            return;
        }
        double total = delta * Math.max(0.0, config.get().expandRadiusCostPerBlock());
        UUID payer = resolvePayer(event.island(), event.actorId());
        chargeOrCancel(event, payer, total, null);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreHomeSet(IslandPreHomeSetEvent event) {
        boolean isNewNamed = !"default".equalsIgnoreCase(event.homeName())
                && event.island().geometry().home(event.homeName()).isEmpty();
        if (!isNewNamed) {
            return;
        }
        UUID payer = resolvePayer(event.island(), event.actorId());
        chargeOrCancel(event, payer, Math.max(0.0, config.get().createHomeCost()), null);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreBiomeChange(IslandPreBiomeChangeEvent event) {
        UUID payer = resolvePayer(event.island(), event.actorId());
        chargeOrCancel(event, payer, Math.max(0.0, config.get().changeBiomeCost()), null);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPreVoidRescue(IslandPreVoidRescueEvent event) {
        double cost = Math.max(0.0, config.get().voidRescueCost());
        if (cost <= 0.0) {
            return;
        }
        EconomyService eco = economySupplier.get();
        if (!config.get().enabled() || eco == null || !eco.isAvailable()) {
            return;
        }
        Component reason = messages != null
                ? messages.render(event.player().locale(), "economy.void-rescue-insufficient-funds",
                Placeholder.unparsed("cost", eco.format(cost)))
                : null;
        chargeOrCancel(event, event.player().getUniqueId(), cost, reason);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOperationFailed(IslandOperationFailedEvent event) {
        event.attribute(ATTR_RECEIPT, ChargeReceipt.class).ifPresent(receipt -> {
            if (receipt.amount() > 0.0) {
                EconomyService eco = economySupplier.get();
                if (eco != null && eco.isAvailable()) {
                    eco.deposit(receipt.payerId(), receipt.amount());
                }
            }
        });
    }

    private UUID resolvePayer(Island island, @Nullable UUID actorId) {
        if (config.get().effectiveChargeTarget() == EconomyConfig.ChargeTarget.ACTOR && actorId != null) {
            return actorId;
        }
        return island.owner();
    }

    private void chargeOrCancel(
            CancellableOperationEvent event,
            UUID payerId,
            double amount,
            @Nullable Component cancelReason
    ) {
        if (amount <= 0.0) {
            return;
        }
        EconomyConfig cfg = config.get();
        EconomyService eco = economySupplier.get();
        if (!cfg.enabled() || eco == null || !eco.isAvailable()) {
            return;
        }
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(payerId) : null;
        if (online != null && online.hasPermission(cfg.effectiveBypassPermission())) {
            return;
        }
        if (!eco.has(payerId, amount) || !eco.withdraw(payerId, amount)) {
            String formatted = eco.format(amount);
            event.cancel(SOURCE_ID, SkyErrorCodes.INSUFFICIENT_FUNDS,
                    Map.of("detail", formatted, "cost", formatted), cancelReason);
            return;
        }
        event.putAttribute(ATTR_RECEIPT, new ChargeReceipt(payerId, amount));
    }
}
