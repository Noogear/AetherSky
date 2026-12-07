package com.aether.sky.addon.warps;

import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

final class WarpSponsorService {
    private static final String LOCK = "as_warps:sponsor_slot";
    private static final Duration LEASE = Duration.ofSeconds(5);
    private final WarpService service;
    private final AtomicBoolean acquiring = new AtomicBoolean();

    WarpSponsorService(WarpService service) { this.service = service; }

    WarpsConfig.SponsorTier tier(String id) {
        return service.config().sponsor().tiers().stream().filter(tier -> tier.id().equalsIgnoreCase(id))
                .findFirst().orElse(null);
    }

    void confirm(Player player, WarpRecord warp, String tierId, Runnable refresh) {
        confirm(player, warp, tierId, refresh, Supplier::get);
    }

    void confirm(Player player, WarpRecord warp, String tierId, Runnable refresh,
                 Function<Supplier<CompletableFuture<String>>, CompletableFuture<String>> guard) {
        WarpsConfig.SponsorTier tier = tier(tierId);
        Island island = warp == null ? null : service.island(warp.islandId());
        String denied = denial(player, island, warp, tier);
        if (denied != null) {
            service.messages().send(player, "warps." + denied);
            return;
        }
        var event = new WarpSponsorPurchaseEvent(island, player, warp, tier);
        WarpService.fire(event);
        if (event.isCancelled()) {
            service.messages().send(player, "warps.cancelled");
            return;
        }
        if (!Double.isFinite(event.cost()) || event.cost() < 0 || event.durationMinutes() < 1
                || event.durationMinutes() > 43_200) {
            service.messages().send(player, "warps.amount-invalid");
            return;
        }
        var body = service.messages().render(player.locale(), "warps.sponsor-body",
                Placeholder.unparsed("warp", warp.name()),
                Placeholder.unparsed("minutes", Integer.toString(event.durationMinutes())),
                Placeholder.unparsed("cost", service.api().economy().formatScaled(MoneyMath.toScaled(event.cost()))));
        WarpDialogs.confirm(service, player, "sponsor-title", body, refresh, () ->
                guard.apply(() -> purchase(player, warp, tier, event.durationMinutes(), event.cost())).whenComplete((status, error) ->
                        service.runOnPlayer(player, () -> {
                            if (status == null && error == null) return;
                            if (error != null) service.log("Could not purchase warp sponsorship", error);
                            String key = error != null ? "operation-failed" : status;
                            service.messages().send(player, "warps." + key);
                            if ("sponsor-full".equals(key)) {
                                long wait = service.directory().earliestSponsorWaitSeconds(Instant.now());
                                if (wait > 0) {
                                    service.messages().send(player, "warps.sponsor-wait",
                                            Placeholder.unparsed("seconds", Long.toString(wait)));
                                }
                            }
                            refresh.run();
                        }, null)));
    }

    CompletableFuture<String> purchase(Player player, WarpRecord before, WarpsConfig.SponsorTier tier, int minutes, double cost) {
        Island island = service.island(before.islandId());
        String denied = denial(player, island, before, tier);
        if (denied != null) return WarpService.result(denied);
        if (!service.current(before) || !tier.equals(tier(tier.id()))) return WarpService.result("changed");
        if (!acquiring.compareAndSet(false, true)) return WarpService.result("busy");
        var bus = service.api().syncBus();
        long started = System.nanoTime();
        return CompletableFuture.completedFuture(null).thenCompose(_ -> bus.tryAcquireLock(LOCK, LEASE))
                .thenCompose(locked -> {
                    if (!locked) return WarpService.result("busy");
                    return service.repository().activeSponsors(Instant.now())
                            .thenCompose(active -> {
                                var result = new CompletableFuture<String>();
                                service.runOnPlayer(player, () -> {
                                    try {
                                        if (service.closed() || !service.current(before)
                                                || denial(player, service.island(before.islandId()), before, tier) != null
                                                || System.nanoTime() - started >= LEASE.toNanos()) {
                                            result.complete("changed");
                                            return;
                                        }
                                        Instant now = Instant.now();
                                        var cfg = service.config().sponsor();
                                        WarpRecord live = active.stream().filter(warp -> warp.id().equals(before.id()) && warp.isSponsored(now))
                                                .findFirst().orElse(null);
                                        if (live == null && active.stream().filter(warp -> warp.isSponsored(now)).count() >= cfg.maxActiveSlots()) {
                                            result.complete("sponsor-full");
                                            return;
                                        }
                                        Instant until = (live == null ? now : live.sponsoredUntil()).plusSeconds(minutes * 60L);
                                        if (until.isAfter(now.plusSeconds(cfg.maxTotalHoursPerWarp() * 3600L))) {
                                            result.complete("sponsor-limit");
                                            return;
                                        }
                                        WarpRecord after = service.sponsored(before, until);
                                        service.chargeThen(player, island, "sponsor", cost, () ->
                                                service.repository().updateSponsor(before, after, cfg.maxActiveSlots(),
                                                        started + LEASE.toNanos())).whenComplete((status, error) -> {
                                            if (error != null) result.completeExceptionally(error);
                                            else {
                                                if ("saved".equals(status)) {
                                                    service.upserted(after);
                                                    service.customAudit(after, player.getUniqueId(), "sponsor",
                                                            "tier=" + tier.id() + ", until=" + until);
                                                }
                                                result.complete("saved".equals(status) ? "sponsor-purchased" : status);
                                            }
                                        });
                                    } catch (RuntimeException error) {
                                        result.completeExceptionally(error);
                                    }
                                }, () -> result.complete("cancelled"));
                                return result;
                            }).handle((status, error) -> {
                                if (System.nanoTime() - started < LEASE.toNanos()) {
                                    bus.releaseLock(LOCK).exceptionally(failure -> {
                                        service.log("Could not release warp sponsorship lease", failure);
                                        return null;
                                    });
                                }
                                if (error != null) throw new java.util.concurrent.CompletionException(error);
                                return status;
                            });
                }).whenComplete((_, _) -> acquiring.set(false));
    }

    private String denial(Player player, Island island, WarpRecord warp, WarpsConfig.SponsorTier tier) {
        if (warp == null) return "not-found-v2";
        if (!service.manages(player, island, WarpsPermissions.SPONSOR)) return "no-permission";
        if (tier == null || !service.config().sponsor().enabled() || !service.config().allowPublicWarps()
                || !warp.isPublic() || warp.locked() || !WarpDirectory.open(island)) return "sponsor-ineligible";
        return null;
    }
}
