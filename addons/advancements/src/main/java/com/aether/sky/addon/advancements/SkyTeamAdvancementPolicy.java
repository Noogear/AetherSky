package com.aether.sky.addon.advancements;

import com.aether.advancement.scope.TeamAdvancementPolicy;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.trigger.scope.ScopeType;
import org.bukkit.NamespacedKey;

import java.util.Objects;
import java.util.UUID;

/**
 * Shared {@link TeamAdvancementPolicy} for {@link ScopeType#ISLAND}, consumed by achievements,
 * challenges, and quests. Enforces active formal membership, owner / {@code as_bank:bank-spend-island}
 * team-reward claim authorization, join timestamps, and live online member ratios.
 */
final class SkyTeamAdvancementPolicy implements TeamAdvancementPolicy {
    static final NamespacedKey BANK_SPEND = new NamespacedKey("as_bank", "bank-spend-island");

    private final SkyIslandScopeProvider scopes;
    private final PermissionRegistry permissions;

    SkyTeamAdvancementPolicy(SkyIslandScopeProvider scopes, PermissionRegistry permissions) {
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
    }

    @Override
    public ScopeType scopeType() {
        return ScopeType.ISLAND;
    }

    @Override
    public boolean canClaimTeamReward(UUID playerId, Object scopeKey) {
        UUID islandId = SkyIslandScopeProvider.parseIslandId(scopeKey);
        if (islandId == null) return false;
        var island = scopes.memberIsland(playerId);
        if (island == null || !island.id().equals(islandId)) return false;
        return island.membership().isOwner(playerId) || permissions.getPermission(BANK_SPEND)
                .map(flag -> island.permissions().hasPermission(playerId, flag))
                .orElse(false);
    }

    @Override
    public long memberJoinedAtMs(Object scopeKey, UUID playerId) {
        UUID islandId = SkyIslandScopeProvider.parseIslandId(scopeKey);
        if (islandId == null) return 0L;
        var island = scopes.memberIsland(playerId);
        return island != null && island.id().equals(islandId)
                ? IslandMembership.joinedAtMs(island, playerId)
                : 0L;
    }

    @Override
    public boolean canContribute(UUID playerId, Object scopeKey) {
        UUID islandId = SkyIslandScopeProvider.parseIslandId(scopeKey);
        if (islandId == null) return false;
        var island = scopes.memberIsland(playerId);
        return island != null && island.id().equals(islandId);
    }

    @Override
    public double onlineRatio(Object scopeKey) {
        var island = scopes.activeIsland(scopeKey);
        if (island == null) return 0.0;
        int total = SkyIslandScopeProvider.formalMemberCount(island);
        if (total <= 0) return 0.0;
        int onlineCount = scopes.onlineMemberCount(island);
        return Math.min(1.0, (double) onlineCount / total);
    }
}
