package com.aether.sky.addon.warps;

import com.aether.common.cooldown.CooldownManager;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.IslandPreTeleportEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class WarpTeleportCoordinator {
    @FunctionalInterface
    interface FeeConfirmation {
        void show(Component body, Runnable confirm);
    }

    private static final Duration PASSWORD_SESSION = Duration.ofMinutes(30);
    private final WarpService service;
    private final CooldownManager visitCooldowns = new CooldownManager(131_072);
    private final CooldownManager passwordSessions = new CooldownManager();
    private final CooldownManager passwordAttempts = new CooldownManager();
    private final Map<UUID, Trip> travelling = new ConcurrentHashMap<>();

    WarpTeleportCoordinator(WarpService service) { this.service = service; }

    // The hash in the key invalidates sessions when another server changes the password.
    private static String passwordKey(WarpRecord warp) { return "pw:" + warp.id() + ":" + warp.passwordHash(); }

    void quit(UUID player) {
        passwordSessions.clearSubject(player);
        passwordAttempts.clearSubject(player);
        Trip trip = travelling.get(player);
        if (trip != null) trip.cancelWarmup();
    }

    void close() {
        passwordSessions.clearAll();
        travelling.values().forEach(Trip::cancelWarmup);
    }

    private static final class Trip {
        private final CompletableFuture<Boolean> cancelled = new CompletableFuture<>();
        private boolean landing;

        synchronized boolean beginLanding() {
            if (cancelled.isDone()) return false;
            landing = true;
            return true;
        }

        synchronized void cancelWarmup() {
            if (!landing) cancelled.complete(false);
        }
    }

    public void requestTeleport(Player player, UUID warp, String suppliedPassword, TeleportSource source) {
        requestTeleport(player, warp, suppliedPassword, source,
                (body, accept) -> WarpDialogs.confirm(service, player, "fee-title", body, null, accept));
    }

    void requestTeleport(Player player, UUID warp, String suppliedPassword, TeleportSource source, FeeConfirmation prompt) {
        advance(player, warp, suppliedPassword, source, null, prompt);
    }

    private record TicketTerms(UUID warpId, java.time.Instant revision, UUID owner, WarpsConfig.VisitFee config, boolean exempt) {}
    private record Quote(TicketTerms terms, long fee) {}

    private void advance(Player player, UUID id, String supplied, TeleportSource source, Quote approved, FeeConfirmation prompt) {
        if (service.closed()) return;
        UUID visitor = player.getUniqueId();
        if (travelling.containsKey(visitor)) { send(player, "busy"); return; }
        WarpRecord warp = service.get(id);
        Island island = warp == null ? null : service.island(warp.islandId());
        if (island == null) { send(player, "not-found-v2"); return; }
        String denied = denial(player, island, warp, source);
        if (denied != null) { send(player, denied); return; }

        if (!passwordAccepted(player, island, warp)) {
            if (supplied == null) {
                WarpDialogs.input(service, player, "password-prompt", "", 32, null,
                        input -> advance(player, id, input, source, null, prompt));
            } else if (passwordAttempts.tryAcquire(visitor, "attempt", Duration.ofSeconds(1))) {
                CompletableFuture.supplyAsync(() -> WarpPasswordCodec.matches(supplied, warp.passwordHash()),
                        service.api().executors().compute()).whenComplete((valid, error) -> service.runOnPlayer(player, () -> {
                            if (error != null) { service.log("Warp password verification failed", error); send(player, "operation-failed"); }
                            else if (!valid) send(player, "password-wrong");
                            else {
                                WarpRecord latest = service.get(id);
                                if (latest == null || !java.util.Objects.equals(latest.passwordHash(), warp.passwordHash())) {
                                    send(player, "changed");
                                    return;
                                }
                                passwordSessions.set(visitor, passwordKey(warp), PASSWORD_SESSION);
                                advance(player, id, null, source, approved, prompt);
                            }
                        }, null));
            } else {
                send(player, "busy");
            }
            return;
        }

        TicketTerms terms = terms(player, island, warp);
        boolean confirmed = approved != null && approved.terms().equals(terms);
        long fee;
        if (confirmed) fee = approved.fee();
        else {
            var pre = new WarpPreTeleportEvent(island, player, warp, terms.exempt() ? 0 : warp.visitCostScaled(), source);
            WarpService.fire(pre);
            if (pre.isCancelled()) { send(player, "cancelled"); return; }
            fee = terms.exempt() ? 0 : pre.visitCostScaled();
            if (fee > MoneyMath.toScaled(terms.config().maxCost()) || source == TeleportSource.RANDOM && fee > 0) {
                send(player, "amount-invalid");
                return;
            }
        }
        var economy = service.api().economy();
        if (fee > 0) {
            try {
                if (!economy.hasScaled(visitor, fee)) { send(player, "funds"); return; }
            } catch (RuntimeException error) {
                service.log("Warp ticket balance lookup failed for " + visitor, error);
                send(player, "operation-failed");
                return;
            }
        }
        if (fee > 0 && !confirmed) {
            Quote quote = new Quote(terms, fee);
            var body = service.messages().render(player.locale(), "warps.fee-body",
                    Placeholder.unparsed("warp", warp.name()),
                    Placeholder.unparsed("owner", service.directory().row(warp).owner()),
                    Placeholder.unparsed("cost", economy.formatScaled(fee)));
            var used = new java.util.concurrent.atomic.AtomicBoolean();
            prompt.show(body, () -> {
                if (used.compareAndSet(false, true)) advance(player, id, null, source, quote, prompt);
            });
            return;
        }

        IslandPoint destination = warp.point();
        if (Bukkit.getServer() != null) {
            Location location = destination.toLocation();
            if (location == null) { send(player, "teleport-failed"); return; }
            var core = new IslandPreTeleportEvent(UUID.randomUUID(), island, player, location,
                    IslandPreTeleportEvent.Reason.WARP, false);
            WarpService.fire(core);
            if (core.isCancelled()) {
                if (core.cancelReason() != null) player.sendMessage(core.cancelReason());
                else send(player, "cancelled");
                return;
            }
            if (core.destination().getWorld() == null || !core.destination().isFinite()) {
                send(player, "teleport-failed");
                return;
            }
            destination = IslandPoint.of(core.destination());
        }
        Trip trip = new Trip();
        if (travelling.putIfAbsent(visitor, trip) != null) { send(player, "busy"); return; }
        try {
            if (fee > 0 && !economy.withdrawScaled(visitor, fee)) {
                travelling.remove(visitor, trip);
                send(player, "funds");
                return;
            }
        } catch (RuntimeException error) {
            travelling.remove(visitor, trip);
            service.log("Warp ticket withdrawal failed for " + visitor, error);
            send(player, "operation-failed");
            return;
        }
        IslandPoint landing = destination;
        boolean exemptVisit = privileged(player, island);
        var travel = CompletableFuture.completedFuture(null).thenCompose(_ ->
                service.api().teleports().teleportWithWarmup(player, () -> {
                    Island live = service.island(warp.islandId());
                    if (service.closed() || live == null || !service.current(warp)
                            || denial(player, live, warp, source) != null || !passwordAccepted(player, live, warp)
                            || !terms.equals(terms(player, live, warp))) return CompletableFuture.completedFuture(false);
                    return trip.beginLanding() ? service.api().teleports().teleportSafe(player, landing)
                            : CompletableFuture.completedFuture(false);
                })).applyToEither(trip.cancelled, success -> success);
        if (service.closed()) trip.cancelWarmup();
        travel.handle((success, error) -> {
            if (error != null) service.log("Warp teleport failed", error);
            if (!Boolean.TRUE.equals(success)) {
                boolean refunded = creditWallet(visitor, fee, "ticket refund");
                return CompletableFuture.completedFuture(refunded ? fee > 0 ? "fee-refunded" : "teleport-failed" : "refund-failed");
            }
            boolean visit = !exemptVisit && !island.membership().isTrusted(visitor) && visitCooldowns.tryAcquire(visitor, id.toString(),
                    Duration.ofMinutes(service.config().directory().visitCooldownMinutes())) && service.repository().visit(id);
            if (visit) service.invalidate(warp.islandId(), null);
            service.runOnPlayer(player, () -> WarpService.fire(new WarpPostTeleportEvent(island, player, warp, visit, fee)), null);
            return settle(island, visitor, warp, fee, terms.config());
        }).thenCompose(result -> result).whenComplete((status, error) -> {
            travelling.remove(visitor, trip);
            if (error != null) service.log("Warp ticket settlement failed", error);
            service.runOnPlayer(player, () -> {
                if ("teleported-paid".equals(status)) {
                    service.messages().send(player, "warps.teleported-paid", Placeholder.unparsed("cost", economy.formatScaled(fee)));
                } else send(player, error == null ? status : "settlement-failed");
            }, null);
        });
    }

    private TicketTerms terms(Player player, Island island, WarpRecord warp) {
        var config = service.config().economy().visitFee();
        return new TicketTerms(warp.id(), warp.updatedAt(), island.owner(), config,
                privileged(player, island) || player.hasPermission(WarpsPermissions.BYPASS_COST) || !config.enabled());
    }

    private boolean passwordAccepted(Player player, Island island, WarpRecord warp) {
        return !warp.hasPassword() || privileged(player, island) || player.hasPermission(WarpsPermissions.BYPASS_ACCESS)
                || passwordSessions.isOnCooldown(player.getUniqueId(), passwordKey(warp));
    }

    private boolean privileged(Player player, Island island) {
        return island.membership().isTrusted(player.getUniqueId()) || service.api().isBypassing(player);
    }

    String denial(Player player, Island island, WarpRecord warp, TeleportSource source) {
        String permission = switch (source) {
            case SIGN -> WarpsPermissions.SIGN_USE;
            case RANDOM -> WarpsPermissions.RANDOM;
            default -> WarpsPermissions.USE;
        };
        if (!player.hasPermission(permission)) return "no-permission";
        UUID id = player.getUniqueId();
        boolean bypass = service.api().isBypassing(player);
        boolean trusted = island.membership().isTrusted(id);
        if (source == TeleportSource.RANDOM && (trusted || !warp.isFree() || warp.isRestrictedAccess() || warp.locked()
                || !service.directory().visible(id, warp))) return "no-random";
        if (trusted || bypass) return null;
        if (island.membership().isBanned(id)) return "banned";
        if (!WarpDirectory.open(island)) return "island-closed";
        if (!service.config().allowPublicWarps() || !warp.isPublic()) return "private-warp";
        if (player.hasPermission(WarpsPermissions.BYPASS_ACCESS)) return null;
        if (warp.locked()) return "locked";
        if (warp.whitelistEnabled() && !service.repository().whitelist(warp.id()).contains(id)) return "whitelist-denied";
        return null;
    }

    CompletableFuture<String> settle(Island island, UUID visitor, WarpRecord warp, long fee, WarpsConfig.VisitFee config) {
        if (fee == 0) return WarpService.result("teleported-v2");
        long net = fee - MoneyMath.multiplyRate(fee, config.taxRate());
        if (net == 0) return WarpService.result("teleported-paid");
        var bank = service.api().bank();
        if (!config.depositToIslandBank() || !bank.isAvailable()) {
            return WarpService.result(creditWallet(island.owner(), net, "ticket payout") ? "teleported-paid" : "settlement-failed");
        }
        return bank.depositAsync(island.id(), visitor, net, TxSource.ISLAND_ADDON_ACTION, "as_warps", "warp-fee:" + warp.name())
                .thenApply(result -> {
                    long overflow = result.success() ? result.overflowScaled() : net;
                    Island live = service.island(island.id());
                    UUID owner = live == null ? island.owner() : live.owner();
                    return creditWallet(owner, overflow, "ticket payout") ? "teleported-paid" : "settlement-failed";
                });
    }

    boolean creditWallet(UUID player, long amount, String reason) {
        if (amount == 0) return true;
        try {
            if (service.api().economy().depositScaled(player, amount)) return true;
        } catch (RuntimeException error) {
            service.log("Warp " + reason + " raised an exception for " + player + ", amountScaled=" + amount, error);
            return false;
        }
        service.log("Warp " + reason + " rejected for " + player + ", amountScaled=" + amount,
                new IllegalStateException("Economy deposit rejected"));
        return false;
    }

    private void send(Player player, String key) { service.messages().send(player, "warps." + key); }
}
