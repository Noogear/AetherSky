package com.aether.sky.addon.limits;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.hook.stacker.RoseStackerBridge;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.event.IslandLimitReachedEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.SkyErrorCodes;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Hopper;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Event listener enforcing island block/entity limits (RoseStacker-aware),
 * offline redstone/crop growth guards with zero-hook native inactivity tracking,
 * and player island reset quotas.
 */
public final class LimitsListener implements Listener {

    public static final String SOURCE_ID = "as_limits";

    private final AetherSkyProvider api;
    private final MessageBundle messages;
    private final Supplier<LimitsConfig> configSupplier;
    private final @Nullable LimitsQuotaResolver quotaResolver;

    private record TeamActivity(boolean active, long expiresAt) {}
    private final ConcurrentHashMap<UUID, TeamActivity> redstoneActivity = new ConcurrentHashMap<>();

    public LimitsListener(
            AetherSkyProvider api,
            MessageBundle messages,
            Supplier<LimitsConfig> configSupplier
    ) {
        this(api, messages, configSupplier, null);
    }

    public LimitsListener(
            AetherSkyProvider api,
            MessageBundle messages,
            Supplier<LimitsConfig> configSupplier,
            @Nullable LimitsQuotaResolver quotaResolver
    ) {
        this.api = api;
        this.messages = messages;
        this.configSupplier = configSupplier;
        this.quotaResolver = quotaResolver;
    }

    private static IslandMetaKey<Integer> blockLimitMetaKey(Material type) {
        return IslandMetaKey.ofInt(new NamespacedKey("as_limits", "limit_block_" + type.name().toLowerCase(Locale.ROOT)));
    }

    // ==================== Native Player Activity Tracking ====================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        if (quotaResolver != null) {
            quotaResolver.invalidatePlayer(pid);
        }
    }

    // ==================== Reset Limits ====================

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPreReset(IslandPreResetEvent event) {
        if (event.adminBypass() || event.actor() == null) {
            return;
        }
        Player actor = event.actor();
        int baseMax = configSupplier.get().maxResets();
        if (baseMax <= 0 || actor.hasPermission(SkyPermissions.BYPASS_LIMITS)) {
            return;
        }
        int maxResets = api.quotas().resolveQuota(actor, event.island(), "resets", baseMax);
        if (maxResets <= 0) {
            return;
        }
        int used = api.players().meta(actor.getUniqueId()).getOrDefault(LimitsFlags.RESET_COUNT, 0);
        if (used >= maxResets) {
            event.cancel(SOURCE_ID, SkyErrorCodes.MAX_RESETS_EXCEEDED,
                    Map.of("detail", String.valueOf(maxResets), "max", String.valueOf(maxResets)), null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPostReset(IslandPostResetEvent event) {
        UUID actorId = event.actorId();
        if (actorId == null) {
            return;
        }
        var meta = api.players().meta(actorId);
        int cur = meta.getOrDefault(LimitsFlags.RESET_COUNT, 0);
        meta.set(LimitsFlags.RESET_COUNT, cur + 1);
    }

    // ==================== Offline Redstone & Growth ====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onRedstone(BlockRedstoneEvent event) {
        if (event.getNewCurrent() <= 0 || event.getOldCurrent() > 0) {
            return;
        }
        var block = event.getBlock();
        String world = block.getWorld().getName();
        if (!api.worlds().isIslandWorld(world)) {
            return;
        }
        Optional<Island> island = api.spatial().getIslandAt(world, block.getX(), block.getZ());
        if (island.isPresent()
                && !island.get().permissions().getSetting(LimitsFlags.OFFLINE_REDSTONE)
                && !isRedstoneTeamActive(island.get())) {
            event.setNewCurrent(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockGrow(BlockGrowEvent event) {
        Location loc = event.getBlock().getLocation();
        if (loc.getWorld() == null || !api.worlds().isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = api.spatial().getIslandAt(loc);
        if (island.isPresent()
                && !island.get().permissions().getSetting(LimitsFlags.OFFLINE_GROWTH)
                && !isTeamActiveOnline(island.get())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        Location loc = event.getLocation();
        if (loc.getWorld() == null || !api.worlds().isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> island = api.spatial().getIslandAt(loc);
        if (island.isPresent()
                && !island.get().permissions().getSetting(LimitsFlags.OFFLINE_GROWTH)
                && !isTeamActiveOnline(island.get())) {
            event.setCancelled(true);
        }
    }

    // ==================== Entity & Block Limits ====================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        Location loc = event.getLocation();
        if (loc.getWorld() == null || !api.worlds().isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        LimitsConfig cfg = configSupplier.get();
        int maxTotal = cfg.maxEntitiesPerIsland();
        boolean hasTypedLimits = !cfg.effectiveEntityLimits().isEmpty();
        if (maxTotal <= 0 && !hasTypedLimits) {
            return;
        }
        Optional<Island> islandOpt = api.spatial().getIslandAt(loc);
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        EntityType entityType = event.getEntityType();
        int typeLimit = hasTypedLimits ? api.quotas().resolveEntityLimit(island, null, entityType) : 0;
        if (maxTotal <= 0 && typeLimit <= 0) {
            return;
        }
        var counts = countLoadedEntities(loc.getWorld(), island, entityType, cfg.countStackedEntities());
        if (maxTotal > 0 && counts.total() >= maxTotal
                && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.ENTITY, "ALL", counts.total(), maxTotal, null)) {
            event.setCancelled(true);
        } else if (typeLimit > 0 && counts.typed() >= typeLimit
                && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.ENTITY, entityType.name(),
                        counts.typed(), typeLimit, null)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockLimitPlace(BlockPlaceEvent event) {
        Location loc = event.getBlockPlaced().getLocation();
        if (loc.getWorld() == null || !api.worlds().isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        Optional<Island> islandOpt = api.spatial().getIslandAt(loc);
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        Material type = event.getBlockPlaced().getType();
        Player actor = event.getPlayer();
        int effectiveLimit = api.quotas().resolveBlockLimit(island, actor, type);
        if (effectiveLimit <= 0) {
            return;
        }
        if (type == Material.HOPPER) {
            int count = countTileEntities(loc.getWorld(), island, Hopper.class);
            if (count >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), count, effectiveLimit, actor)) {
                event.setCancelled(true);
                messages.send(actor, "limits.reached");
            }
            return;
        }
        if (type == Material.SPAWNER) {
            int count = countTileEntities(loc.getWorld(), island, CreatureSpawner.class);
            if (count >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), count, effectiveLimit, actor)) {
                event.setCancelled(true);
                messages.send(actor, "limits.reached");
            }
            return;
        }
        IslandMetaKey<Integer> key = blockLimitMetaKey(type);
        int cur = island.meta().get(key).orElse(0);
        if (cur >= effectiveLimit && fireLimitReached(island, IslandLimitReachedEvent.LimitKind.BLOCK, type.name(), cur, effectiveLimit, actor)) {
            event.setCancelled(true);
            messages.send(actor, "limits.reached");
            return;
        }
        island.meta().set(key, cur + 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Material type = event.getBlock().getType();
        if (type == Material.HOPPER || type == Material.SPAWNER) {
            return;
        }
        Location loc = event.getBlock().getLocation();
        if (loc.getWorld() == null || !api.worlds().isIslandWorld(loc.getWorld().getName())) {
            return;
        }
        api.spatial().getIslandAt(loc).ifPresent(isl -> {
            IslandMetaKey<Integer> key = blockLimitMetaKey(type);
            int cur = isl.meta().get(key).orElse(0);
            if (cur > 0) {
                isl.meta().set(key, cur - 1);
            }
        });
    }

    private boolean isRedstoneTeamActive(Island island) {
        long now = System.currentTimeMillis();
        TeamActivity cached = redstoneActivity.get(island.id());
        if (cached != null && cached.expiresAt() > now) {
            return cached.active();
        }
        if (redstoneActivity.size() >= 4096) {
            redstoneActivity.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
        }
        boolean active = isTeamActiveOnline(island);
        if (redstoneActivity.size() < 4096 || cached != null) {
            redstoneActivity.put(island.id(), new TeamActivity(active, now + 1000L));
        }
        return active;
    }

    private boolean isTeamActiveOnline(Island island) {
        if (isOnlineNonAfk(island.owner())) {
            return true;
        }
        for (IslandMember member : island.membership().members()) {
            if (isOnlineNonAfk(member.playerId())) {
                return true;
            }
        }
        return false;
    }

    boolean isOnlineNonAfk(UUID playerId) {
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(playerId) : null;
        if (online == null || !online.isOnline()) {
            return false;
        }
        int idleSeconds = configSupplier.get().afkIdleSeconds();
        if (idleSeconds <= 0) {
            return true;
        }
        var idle = online.getIdleDuration();
        return idle == null || idle.toSeconds() < idleSeconds;
    }

    private boolean fireLimitReached(
            Island island,
            IslandLimitReachedEvent.LimitKind kind,
            String key,
            int cur,
            int limit,
            @Nullable Player actor
    ) {
        try {
            if (Bukkit.getServer() != null) {
                IslandLimitReachedEvent ev = new IslandLimitReachedEvent(
                        island, kind, key, cur, limit, actor, !Bukkit.isPrimaryThread());
                Bukkit.getPluginManager().callEvent(ev);
                if (ev.isCancelled()) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private record EntityCounts(int total, int typed) {}

    private static EntityCounts countLoadedEntities(
            World world,
            Island island,
            EntityType entityType,
            boolean countStacked
    ) {
        int minCx = island.geometry().minChunkX();
        int maxCx = island.geometry().maxChunkX();
        int minCz = island.geometry().minChunkZ();
        int maxCz = island.geometry().maxChunkZ();
        int total = 0;
        int typed = 0;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!world.isChunkLoaded(cx, cz) || !Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(cx, cz);
                for (var entity : chunk.getEntities()) {
                    if (entity instanceof Player) {
                        continue;
                    }
                    int count = countStacked && entity instanceof LivingEntity living
                            ? Math.max(1, RoseStackerBridge.getEntityStackSize(living)) : 1;
                    total += count;
                    if (entity.getType() == entityType) {
                        typed += count;
                    }
                }
            }
        }
        return new EntityCounts(total, typed);
    }

    private static int countTileEntities(World world, Island island, Class<? extends BlockState> type) {
        int minCx = island.geometry().minChunkX();
        int maxCx = island.geometry().maxChunkX();
        int minCz = island.geometry().minChunkZ();
        int maxCz = island.geometry().maxChunkZ();
        int count = 0;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!world.isChunkLoaded(cx, cz) || !Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(cx, cz);
                for (BlockState state : chunk.getTileEntities(false)) {
                    if (type.isInstance(state)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
