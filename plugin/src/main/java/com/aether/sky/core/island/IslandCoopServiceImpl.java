package com.aether.sky.core.island;

import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.event.IslandCoopChangeEvent;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCoopPolicy;
import com.aether.sky.api.island.IslandCoopService;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * SQL-persisted {@link IslandCoopService} backed by the normalized {@code island_coops} table.
 */
public final class IslandCoopServiceImpl implements IslandCoopService {

    private final IslandCoreState state;

    public IslandCoopServiceImpl(IslandCoreState state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    @Override
    public IslandCoopPolicy getEffectiveCoopPolicy(Island island) {
        CoreConfig.CoopSection cfg = state.coopConfig.get();
        String tpl = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE)
                .filter(s -> !s.isBlank())
                .orElse(IslandCoreState.nonBlankOr(cfg.defaultTemplate(), "roles/coop"));
        int mins = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES)
                .map(m -> Math.max(0, m))
                .orElse(Math.max(0, cfg.defaultDurationMinutes()));
        boolean ownerOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE)
                .orElse(cfg.revokeOnOwnerOffline());
        boolean teamOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE)
                .orElse(cfg.revokeOnAllMembersOffline());
        boolean coopOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE)
                .orElse(cfg.revokeOnCoopOffline());
        return new IslandCoopPolicy(tpl, mins, ownerOff, teamOff, coopOff);
    }

    @Override
    public CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (patch == null) {
            return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
        }
        CoreConfig.CoopSection cfg = state.coopConfig.get();
        if (patch.defaultTemplateKey() != null) {
            String trimmed = patch.defaultTemplateKey().trim();
            if (trimmed.isEmpty() || state.templateService.findTemplate(trimmed, impl.owner()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_TEMPLATE:" + patch.defaultTemplateKey()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE, trimmed);
        }
        if (patch.defaultDurationMinutes() != null) {
            int mins = patch.defaultDurationMinutes();
            if (mins < 0) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            }
            if (mins > 0 && cfg.maxDurationMinutes() > 0 && mins > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES, mins);
        }
        if (patch.revokeOnOwnerOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE, patch.revokeOnOwnerOffline());
        }
        if (patch.revokeOnAllMembersOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE, patch.revokeOnAllMembersOffline());
        }
        if (patch.revokeOnCoopOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE, patch.revokeOnCoopOffline());
        }
        state.syncBus.publishIslandUpdate(impl.id());
        return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
    }

    @Override
    public CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (impl.membership().isMember(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_ALREADY_MEMBER"));
        }
        if (impl.membership().isBanned(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_BANNED"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = state.coopConfig.get();
        IslandCoopPolicy policy = getEffectiveCoopPolicy(impl);

        UUID templateId = opts.templateId();
        if (templateId != null) {
            if (state.templateService.getTemplate(templateId).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + templateId));
            }
        } else {
            String tplKey = IslandCoreState.nonBlankOr(policy.defaultTemplateKey(), "roles/coop");
            templateId = state.templateService.findTemplate(tplKey, impl.owner())
                    .map(t -> t.id())
                    .orElse(null);
            if (templateId == null) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown default coop template: " + tplKey));
            }
        }

        Duration effectiveDuration = opts.duration();
        if (effectiveDuration == null) {
            int defaultMins = policy.defaultDurationMinutes() != null ? policy.defaultDurationMinutes() : 0;
            effectiveDuration = defaultMins > 0 ? Duration.ofMinutes(defaultMins) : null;
        } else if (effectiveDuration.isNegative()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
        } else if (effectiveDuration.isZero()) {
            effectiveDuration = null;
        } else if (cfg.maxDurationMinutes() > 0 && effectiveDuration.toMinutes() > cfg.maxDurationMinutes()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
        }

        Instant now = Instant.now();
        Instant expiresAt = effectiveDuration != null ? now.plus(effectiveDuration) : null;
        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : Boolean.TRUE.equals(policy.revokeOnOwnerOffline());
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : Boolean.TRUE.equals(policy.revokeOnAllMembersOffline());
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : Boolean.TRUE.equals(policy.revokeOnCoopOffline());

        IslandCoop coop = new IslandCoop(
                targetId, grantedBy, templateId, now, expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(coop);
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.ADD, targetId, coop, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), AuditAction.COOP_GRANT, grantedBy, targetId, "coop_granted");
        return state.storage.upsertCoop(impl.id(), coop).thenApply(v -> coop);
    }

    @Override
    public CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        Instant now = Instant.now();
        IslandCoop existing = impl.membership().coop(targetId).orElse(null);
        if (existing == null || existing.isExpired(now)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_NOT_COOP"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = state.coopConfig.get();

        UUID templateId = existing.templateId();
        if (opts.templateId() != null) {
            if (state.templateService.getTemplate(opts.templateId()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + opts.templateId()));
            }
            templateId = opts.templateId();
        }

        Instant expiresAt = existing.expiresAt();
        if (opts.duration() != null) {
            Duration dur = opts.duration();
            if (dur.isNegative()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            } else if (dur.isZero()) {
                expiresAt = null;
            } else if (cfg.maxDurationMinutes() > 0 && dur.toMinutes() > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            } else {
                expiresAt = now.plus(dur);
            }
        }

        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : existing.revokeOnOwnerOffline();
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : existing.revokeOnAllMembersOffline();
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : existing.revokeOnCoopOffline();

        IslandCoop updated = new IslandCoop(
                targetId, existing.grantedBy(), templateId, existing.grantedAt(), expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(updated);
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.UPDATE, targetId, updated, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.upsertCoop(impl.id(), updated).thenApply(v -> updated);
    }

    @Override
    public CompletableFuture<Boolean> removeCoop(Island island, UUID targetId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        IslandCoop removed = impl.membership().removeCoop(targetId);
        if (removed == null) {
            return CompletableFuture.completedFuture(false);
        }
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.REMOVE, targetId, removed, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), AuditAction.COOP_REVOKE, impl.owner(), targetId, "coop_revoked");
        if (Bukkit.getServer() != null && !impl.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)) {
            state.evacuateOrQueuePlayer(impl, targetId);
        }
        return state.storage.deleteCoop(impl.id(), targetId).thenApply(v -> true);
    }

    @Override
    public int sweepExpiredCoops() {
        Instant now = Instant.now();
        int expiredCount = 0;
        boolean notify = state.coopConfig.get().notifyOnExpire();
        for (Island active : state.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedList = new ArrayList<>();
            for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                if (coop.isExpired(now) && impl.membership().removeCoop(coop.playerId()) != null) {
                    removedList.add(coop);
                    state.storage.deleteCoop(impl.id(), coop.playerId());
                }
            }
            if (removedList.isEmpty()) {
                continue;
            }
            expiredCount += removedList.size();
            state.templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(state.templateService::getInternal);
            state.syncBus.publishPermissionChange(impl.id());
            for (IslandCoop coop : removedList) {
                PaperRuntime.callEvent(new IslandCoopChangeEvent(
                        impl, IslandCoopChangeEvent.Action.EXPIRE, coop.playerId(), coop, PaperRuntime.isCurrentThreadAsync()));
            }
            if (notify && state.messages != null && Bukkit.getServer() != null) {
                for (IslandCoop coop : removedList) {
                    notifyPlayerIfOnline(coop.playerId(), "coop.expired", state.resolveName(impl.owner()));
                    notifyPlayerIfOnline(impl.owner(), "coop.expired-owner", state.resolveName(coop.playerId()));
                }
            }
        }
        return expiredCount;
    }

    @Override
    public int handlePlayerQuitForCoops(UUID playerId) {
        int removedCount = 0;
        boolean notify = state.coopConfig.get().notifyOnExpire();
        for (Island active : state.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedByOwnerQuit = new ArrayList<>();
            List<IslandCoop> removedByTeamQuit = new ArrayList<>();
            boolean changed = false;

            if (impl.owner().equals(playerId)) {
                for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                    if (coop.revokeOnOwnerOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                        removedByOwnerQuit.add(coop);
                        state.storage.deleteCoop(impl.id(), coop.playerId());
                        changed = true;
                    }
                }
            }

            if (impl.membership().isMember(playerId) && !impl.membership().coops().isEmpty()) {
                boolean anyOtherTeamOnline = (!impl.owner().equals(playerId) && state.onlineChecker.test(impl.owner()));
                if (!anyOtherTeamOnline) {
                    for (IslandMember member : impl.membership().members()) {
                        if (!member.playerId().equals(playerId) && state.onlineChecker.test(member.playerId())) {
                            anyOtherTeamOnline = true;
                            break;
                        }
                    }
                }
                if (!anyOtherTeamOnline) {
                    for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                        if (coop.revokeOnAllMembersOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                            removedByTeamQuit.add(coop);
                            state.storage.deleteCoop(impl.id(), coop.playerId());
                            changed = true;
                        }
                    }
                }
            }

            if (!impl.membership().isMember(playerId)) {
                IslandCoop coop = impl.membership().coop(playerId).orElse(null);
                if (coop != null && coop.revokeOnCoopOffline() && impl.membership().removeCoop(playerId) != null) {
                    state.storage.deleteCoop(impl.id(), playerId);
                    removedCount++;
                    changed = true;
                }
            }

            if (changed) {
                removedCount += removedByOwnerQuit.size() + removedByTeamQuit.size();
                state.templateService.rebuildReverseLinks(impl);
                impl.recompilePermissions(state.templateService::getInternal);
                state.syncBus.publishPermissionChange(impl.id());
                if (notify && state.messages != null && Bukkit.getServer() != null) {
                    String ownerName = state.resolveName(impl.owner());
                    for (IslandCoop coop : removedByOwnerQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-owner-offline", ownerName);
                    }
                    for (IslandCoop coop : removedByTeamQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-team-offline", ownerName);
                    }
                }
            }
        }
        return removedCount;
    }

    private void notifyPlayerIfOnline(UUID targetId, String messageKey, String partnerName) {
        Player p = Bukkit.getPlayer(targetId);
        if (p != null && p.isOnline() && state.messages != null) {
            state.scheduler.runForEntity(p, () -> {
                if (p.isOnline()) {
                    state.messages.send(p, messageKey, Placeholder.unparsed("player", partnerName));
                }
            }, null);
        }
    }
}
