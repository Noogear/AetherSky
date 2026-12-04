package com.aether.sky.core.world;

import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.IslandWarpTeleportEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandWarp;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.storage.HikariStorageEngine;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Paper/Folia-native async teleport service with hazard-aware two-stage safe landing search,
 * persisted global server spawn support, warmup countdown, and fall-teleport prevention.
 */
public final class TeleportServiceImpl implements TeleportService, Listener {

    private static final String SYSTEM_SPAWN_KEY = "server_spawn";

    private static final Set<Material> HAZARDOUS_FLOOR_MATERIALS = EnumSet.of(
            Material.LAVA,
            Material.MAGMA_BLOCK,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE,
            Material.CACTUS,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.SWEET_BERRY_BUSH,
            Material.WITHER_ROSE,
            Material.POWDER_SNOW,
            Material.POINTED_DRIPSTONE,
            Material.NETHER_PORTAL,
            Material.END_PORTAL,
            Material.END_GATEWAY,
            Material.COBWEB,
            Material.SCULK_SHRIEKER,
            Material.TNT
    );

    private static final Set<Material> HAZARDOUS_BODY_MATERIALS = EnumSet.of(
            Material.LAVA,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.CACTUS,
            Material.SWEET_BERRY_BUSH,
            Material.WITHER_ROSE,
            Material.POWDER_SNOW,
            Material.NETHER_PORTAL,
            Material.END_PORTAL,
            Material.END_GATEWAY,
            Material.COBWEB,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE
    );

    private final Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    private final @Nullable HikariStorageEngine storage;
    private final Map<UUID, WarmupSession> activeWarmups = new ConcurrentHashMap<>();
    private volatile @Nullable IslandPoint configuredServerSpawn;
    private volatile @Nullable MessageBundle messages;
    private volatile @Nullable WorldManager worlds;
    private volatile Supplier<CoreConfig.FeedbackSection> feedbackConfig = () -> CoreConfig.FeedbackSection.DEFAULTS;

    private record WarmupSession(
            String worldName,
            int blockX,
            int blockY,
            int blockZ,
            ScheduledTask task,
            CompletableFuture<Boolean> future
    ) {
    }

    public TeleportServiceImpl(Plugin plugin) {
        this(plugin, () -> 8);
    }

    public TeleportServiceImpl(Plugin plugin, IntSupplier safeSearchRadiusY) {
        this(plugin, () -> new CoreConfig.PlayerLifecycleSection(
                CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE,
                CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE,
                false, true, safeSearchRadiusY.getAsInt(), true, 4, false,
                0, true, false, 0, "ACTION_BAR", java.util.List.of(), java.util.List.of(),
                200, 1800, 400, java.util.List.of(), java.util.List.of(), "COBBLESTONE",
                true, true, 2.5f, "", ""
        ), null);
    }

    public TeleportServiceImpl(
            Plugin plugin,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig,
            @Nullable HikariStorageEngine storage
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.lifecycleConfig = lifecycleConfig;
        this.storage = storage;
    }

    public void setWarmupDependencies(@Nullable MessageBundle messages, @Nullable WorldManager worlds) {
        this.messages = messages;
        this.worlds = worlds;
    }

    public void setFeedbackConfig(@Nullable Supplier<CoreConfig.FeedbackSection> feedbackConfig) {
        this.feedbackConfig = feedbackConfig != null ? feedbackConfig : () -> CoreConfig.FeedbackSection.DEFAULTS;
    }

    public void loadServerSpawn(Map<String, String> systemMeta) {
        if (systemMeta == null) {
            return;
        }
        String raw = systemMeta.get(SYSTEM_SPAWN_KEY);
        if (raw != null && !raw.isBlank()) {
            this.configuredServerSpawn = decodePoint(raw);
        }
    }

    @Override
    public Optional<IslandPoint> serverSpawn() {
        IslandPoint sp = configuredServerSpawn;
        if (sp != null) {
            return Optional.of(sp);
        }
        if (Bukkit.getServer() == null) {
            return Optional.empty();
        }
        var worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(IslandPoint.of(worlds.getFirst().getSpawnLocation()));
    }

    @Override
    public CompletableFuture<Void> setServerSpawn(@Nullable IslandPoint point) {
        this.configuredServerSpawn = point;
        if (storage == null) {
            return CompletableFuture.completedFuture(null);
        }
        return storage.setSystemMeta(SYSTEM_SPAWN_KEY, point != null ? encodePoint(point) : null);
    }

    @Override
    public CompletableFuture<Boolean> teleportToSpawn(Player player) {
        Optional<IslandPoint> spawn = serverSpawn();
        if (spawn.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        return teleportSafe(player, spawn.get());
    }

    @Override
    public CompletableFuture<Optional<IslandPoint>> findSafeLocation(IslandPoint origin) {
        Location target = origin.toLocation();
        if (target == null || target.getWorld() == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        World world = target.getWorld();
        int bx = target.getBlockX();
        int by = target.getBlockY();
        int bz = target.getBlockZ();
        int radiusY = Math.max(1, Math.min(32, lifecycleConfig.get().safeTeleportSearchRadiusY()));
        int radiusXZ = Math.max(0, Math.min(16, lifecycleConfig.get().safeTeleportSearchRadiusXZ()));
        boolean fallbackPlatform = lifecycleConfig.get().createFallbackPlatformOnUnsafe();
        CoreConfig.PlayerLifecycleSection cfg = lifecycleConfig.get();

        CompletableFuture<Optional<IslandPoint>> result = new CompletableFuture<>();
        world.getChunkAtAsync(bx >> 4, bz >> 4, true).whenComplete((chunk, err) -> {
            if (err != null || chunk == null) {
                result.complete(Optional.empty());
                return;
            }
            scheduler.runAtLocation(target, () -> {
                Location direct = scanVerticalColumn(world, bx, by, bz, radiusY, target.getYaw(), target.getPitch(), cfg);
                if (direct != null) {
                    result.complete(Optional.of(IslandPoint.of(direct)));
                    return;
                }
                if (radiusXZ <= 0) {
                    completeWithFallbackOrEmpty(world, bx, by, bz, target.getYaw(), target.getPitch(), fallbackPlatform, cfg, result);
                    return;
                }
                scanHorizontalSpiralAsync(world, bx, by, bz, radiusXZ, radiusY, target.getYaw(), target.getPitch(), fallbackPlatform, cfg, result);
            });
        });
        return result;
    }

    private void scanHorizontalSpiralAsync(
            World world,
            int bx,
            int by,
            int bz,
            int radiusXZ,
            int radiusY,
            float yaw,
            float pitch,
            boolean fallbackPlatform,
            CoreConfig.PlayerLifecycleSection cfg,
            CompletableFuture<Optional<IslandPoint>> result
    ) {
        List<int[]> offsets = buildSpiralOffsets(radiusXZ);
        Map<Long, List<int[]>> byChunk = new LinkedHashMap<>();
        for (int[] off : offsets) {
            int wx = bx + off[0];
            int wz = bz + off[1];
            long ck = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
            byChunk.computeIfAbsent(ck, k -> new ArrayList<>()).add(new int[]{wx, wz});
        }

        List<CompletableFuture<Chunk>> chunkFutures = new ArrayList<>(byChunk.size());
        List<Long> chunkOrder = new ArrayList<>(byChunk.keySet());
        for (long ck : chunkOrder) {
            int cx = com.aether.runtime.spatial.BlockPos.unpackChunkX(ck);
            int cz = com.aether.runtime.spatial.BlockPos.unpackChunkZ(ck);
            chunkFutures.add(world.getChunkAtAsync(cx, cz, true));
        }

        CompletableFuture.allOf(chunkFutures.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            if (err != null) {
                result.complete(Optional.empty());
                return;
            }
            checkChunkColumnsSequentially(world, bx, by, bz, yaw, pitch, radiusY, fallbackPlatform, cfg, chunkOrder, byChunk, 0, result);
        });
    }

    private void checkChunkColumnsSequentially(
            World world,
            int bx,
            int by,
            int bz,
            float yaw,
            float pitch,
            int radiusY,
            boolean fallbackPlatform,
            CoreConfig.PlayerLifecycleSection cfg,
            List<Long> chunkOrder,
            Map<Long, List<int[]>> byChunk,
            int index,
            CompletableFuture<Optional<IslandPoint>> result
    ) {
        if (index >= chunkOrder.size()) {
            Location center = new Location(world, bx + 0.5, by, bz + 0.5, yaw, pitch);
            scheduler.runAtLocation(center, () ->
                    completeWithFallbackOrEmpty(world, bx, by, bz, yaw, pitch, fallbackPlatform, cfg, result));
            return;
        }
        long ck = chunkOrder.get(index);
        List<int[]> coords = byChunk.get(ck);
        int cx = (int) (ck >> 32);
        int cz = (int) ck;
        Location anchor = new Location(world, (cx << 4) + 8, by, (cz << 4) + 8);
        scheduler.runAtLocation(anchor, () -> {
            for (int[] xz : coords) {
                Location found = scanVerticalColumn(world, xz[0], by, xz[1], radiusY, yaw, pitch, cfg);
                if (found != null) {
                    result.complete(Optional.of(IslandPoint.of(found)));
                    return;
                }
            }
            checkChunkColumnsSequentially(world, bx, by, bz, yaw, pitch, radiusY, fallbackPlatform, cfg,
                    chunkOrder, byChunk, index + 1, result);
        });
    }

    private static void completeWithFallbackOrEmpty(
            World world,
            int bx,
            int by,
            int bz,
            float yaw,
            float pitch,
            boolean fallbackPlatform,
            CoreConfig.PlayerLifecycleSection cfg,
            CompletableFuture<Optional<IslandPoint>> result
    ) {
        if (!fallbackPlatform) {
            result.complete(Optional.empty());
            return;
        }
        int clampedY = Math.max(world.getMinHeight() + 2, Math.min(world.getMaxHeight() - 3, by));
        Material defaultMat = switch (world.getEnvironment()) {
            case NETHER -> Material.NETHERRACK;
            case THE_END -> Material.END_STONE;
            default -> Material.COBBLESTONE;
        };
        Material platform = resolveMaterial(cfg.fallbackPlatformMaterial(), defaultMat);
        world.getBlockAt(bx, clampedY - 1, bz).setType(platform, false);
        world.getBlockAt(bx, clampedY, bz).setType(Material.AIR, false);
        world.getBlockAt(bx, clampedY + 1, bz).setType(Material.AIR, false);
        result.complete(Optional.of(new IslandPoint(world.getName(), bx + 0.5, clampedY, bz + 0.5, yaw, pitch)));
    }

    @Override
    public CompletableFuture<Boolean> teleportSafe(Entity entity, IslandPoint point) {
        return findSafeLocation(point).thenCompose(safeOpt -> {
            if (safeOpt.isEmpty()) {
                return CompletableFuture.completedFuture(false);
            }
            Location safe = safeOpt.get().toLocation();
            if (safe == null || safe.getWorld() == null) {
                return CompletableFuture.completedFuture(false);
            }
            CompletableFuture<Boolean> tpDone = new CompletableFuture<>();
            scheduler.runForEntity(entity, () ->
                            entity.teleportAsync(safe, PlayerTeleportEvent.TeleportCause.PLUGIN)
                                    .whenComplete((ok, tpErr) -> {
                                        boolean success = tpErr == null && Boolean.TRUE.equals(ok);
                                        if (success && entity instanceof Player p) {
                                            CoreConfig.FeedbackSection fb = feedbackConfig.get();
                                            fb.teleportSuccessSound().playAt(p, safe);
                                            fb.teleportParticle().spawn(safe.clone().add(0.0, 1.0, 0.0));
                                        }
                                        tpDone.complete(success);
                                    }),
                    () -> tpDone.complete(false));
            return tpDone;
        });
    }

    @Override
    public CompletableFuture<Boolean> teleportToIsland(Player player, Island island, @Nullable String homeName) {
        String key = homeName != null && !homeName.isBlank() ? homeName : "default";
        IslandPoint point = island.geometry().home(key)
                .orElseGet(() -> island.geometry().home("default")
                        .orElseGet(() -> IslandPoint.of(
                                island.geometry().primaryWorld(),
                                island.geometry().centerX() + 0.5,
                                island.geometry().centerY() + 1.0,
                                island.geometry().centerZ() + 0.5
                        )));
        return teleportSafe(player, point);
    }

    @Override
    public CompletableFuture<Boolean> teleportWithWarmup(
            Player player,
            Supplier<CompletableFuture<Boolean>> action
    ) {
        CoreConfig.PlayerLifecycleSection cfg = lifecycleConfig.get();
        boolean bypass = player.hasPermission("aethersky.admin.bypass") || player.hasPermission("aethersky.bypass.warmup");
        if (cfg.preventTeleportWhenFalling() && !bypass && worlds != null
                && worlds.isIslandWorld(player.getWorld().getName())
                && player.getFallDistance() > cfg.fallingThreshold() && !player.isFlying() && !player.isGliding()) {
            if (messages != null) {
                messages.send(player, "teleport.blocked-falling");
            }
            return CompletableFuture.completedFuture(false);
        }
        int warmupSec = Math.max(0, cfg.teleportWarmupSeconds());
        if (warmupSec == 0 || bypass) {
            return action.get();
        }
        UUID pid = player.getUniqueId();
        WarmupSession prev = activeWarmups.remove(pid);
        if (prev != null) {
            prev.task().cancel();
            prev.future().complete(false);
        }
        if (messages != null) {
            messages.send(player, "teleport.warmup-start", Placeholder.unparsed("seconds", String.valueOf(warmupSec)));
        }
        feedbackConfig.get().teleportWarmupSound().play(player);
        Location origin = player.getLocation();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        ScheduledTask task = scheduler.runForEntityLater(player, () -> {
            activeWarmups.remove(pid);
            if (!player.isOnline()) {
                result.complete(false);
                return;
            }
            action.get().whenComplete((ok, err) -> {
                if (err != null) {
                    result.completeExceptionally(err);
                } else {
                    result.complete(Boolean.TRUE.equals(ok));
                }
            });
        }, () -> {
            activeWarmups.remove(pid);
            result.complete(false);
        }, warmupSec * 20L);
        if (task == null) {
            result.complete(false);
            return result;
        }
        activeWarmups.put(pid, new WarmupSession(
                origin.getWorld().getName(), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), task, result));
        return result;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMoveCancelWarmup(PlayerMoveEvent event) {
        if (!lifecycleConfig.get().cancelWarmupOnMove()) {
            return;
        }
        UUID pid = event.getPlayer().getUniqueId();
        WarmupSession session = activeWarmups.get(pid);
        if (session == null) {
            return;
        }
        Location to = event.getTo();
        if (to.getWorld() == null || !to.getWorld().getName().equals(session.worldName())
                || to.getBlockX() != session.blockX()
                || to.getBlockY() != session.blockY()
                || to.getBlockZ() != session.blockZ()) {
            cancelWarmup(event.getPlayer(), true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageCancelWarmup(EntityDamageEvent event) {
        if (!lifecycleConfig.get().cancelWarmupOnDamage()) {
            return;
        }
        if (event.getEntity() instanceof Player player && activeWarmups.containsKey(player.getUniqueId())) {
            cancelWarmup(player, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuitCancelWarmup(PlayerQuitEvent event) {
        cancelWarmup(event.getPlayer(), false);
    }

    private void cancelWarmup(Player player, boolean notify) {
        WarmupSession session = activeWarmups.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.task().cancel();
        session.future().complete(false);
        if (notify && messages != null && player.isOnline()) {
            messages.send(player, "teleport.warmup-cancelled");
            feedbackConfig.get().teleportCancelSound().play(player);
        }
    }

    private static @Nullable Location scanVerticalColumn(
            World w,
            int bx,
            int by,
            int bz,
            int radiusY,
            float yaw,
            float pitch,
            CoreConfig.PlayerLifecycleSection cfg
    ) {
        if (isStandable(w, bx, by, bz, cfg)) {
            return new Location(w, bx + 0.5, by, bz + 0.5, yaw, pitch);
        }
        for (int dy = 1; dy <= radiusY; dy++) {
            if (isStandable(w, bx, by + dy, bz, cfg)) {
                return new Location(w, bx + 0.5, by + dy, bz + 0.5, yaw, pitch);
            }
            if (isStandable(w, bx, by - dy, bz, cfg)) {
                return new Location(w, bx + 0.5, by - dy, bz + 0.5, yaw, pitch);
            }
        }
        return null;
    }

    private static boolean isStandable(World w, int x, int y, int z, CoreConfig.PlayerLifecycleSection cfg) {
        if (y <= w.getMinHeight() + 1 || y >= w.getMaxHeight() - 2) {
            return false;
        }
        Block below = w.getBlockAt(x, y - 1, z);
        Block feet = w.getBlockAt(x, y, z);
        Block head = w.getBlockAt(x, y + 1, z);
        Set<Material> hazardFloors = resolveHazardSet(cfg.safeTeleportHazardFloors(), HAZARDOUS_FLOOR_MATERIALS);
        Set<Material> hazardBody = resolveHazardSet(cfg.safeTeleportHazardBody(), HAZARDOUS_BODY_MATERIALS);
        Material bType = below.getType();
        Material fType = feet.getType();
        Material hType = head.getType();
        if (!bType.isSolid() || hazardFloors.contains(bType)) {
            return false;
        }
        if (fType.isSolid() || hazardBody.contains(fType)) {
            return false;
        }
        if (hType.isSolid() || hazardBody.contains(hType)) {
            return false;
        }
        return true;
    }

    private static Set<Material> resolveHazardSet(@Nullable List<String> rawList, Set<Material> defaults) {
        if (rawList == null || rawList.isEmpty()) {
            return defaults;
        }
        EnumSet<Material> parsed = EnumSet.noneOf(Material.class);
        for (String name : rawList) {
            if (name != null && !name.isBlank()) {
                Material m = Material.matchMaterial(name.trim().toUpperCase(java.util.Locale.ROOT));
                if (m != null) {
                    parsed.add(m);
                }
            }
        }
        return parsed.isEmpty() ? defaults : parsed;
    }

    private static Material resolveMaterial(@Nullable String raw, Material fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        Material m = Material.matchMaterial(raw.trim().toUpperCase(java.util.Locale.ROOT));
        return (m != null && (org.bukkit.Bukkit.getServer() == null || m.isBlock())) ? m : fallback;
    }

    public static boolean isSafeBlockTriplet(Material below, Material feet, Material head) {
        return isSafeBlockTriplet(below, below.isSolid(), feet, feet.isSolid(), head, head.isSolid());
    }

    public static boolean isSafeBlockTriplet(
            Material below, boolean belowSolid,
            Material feet, boolean feetSolid,
            Material head, boolean headSolid
    ) {
        if (!belowSolid || HAZARDOUS_FLOOR_MATERIALS.contains(below)) {
            return false;
        }
        if (feetSolid || HAZARDOUS_BODY_MATERIALS.contains(feet)) {
            return false;
        }
        if (headSolid || HAZARDOUS_BODY_MATERIALS.contains(head)) {
            return false;
        }
        return true;
    }

    private static List<int[]> buildSpiralOffsets(int maxRadius) {
        List<int[]> offsets = new ArrayList<>();
        for (int r = 1; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                offsets.add(new int[]{dx, -r});
                offsets.add(new int[]{dx, r});
            }
            for (int dz = -r + 1; dz <= r - 1; dz++) {
                offsets.add(new int[]{-r, dz});
                offsets.add(new int[]{r, dz});
            }
        }
        return offsets;
    }

    private static String encodePoint(IslandPoint p) {
        return p.worldName() + ";" + p.x() + ";" + p.y() + ";" + p.z() + ";" + p.yaw() + ";" + p.pitch();
    }

    private static @Nullable IslandPoint decodePoint(String raw) {
        String[] parts = raw.split(";");
        if (parts.length < 4) {
            return null;
        }
        try {
            String world = parts[0];
            double x = Double.parseDouble(parts[1]);
            double y = Double.parseDouble(parts[2]);
            double z = Double.parseDouble(parts[3]);
            float yaw = parts.length >= 5 ? Float.parseFloat(parts[4]) : 0.0f;
            float pitch = parts.length >= 6 ? Float.parseFloat(parts[5]) : 0.0f;
            return new IslandPoint(world, x, y, z, yaw, pitch);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @Override
    public CompletableFuture<Boolean> teleportToWarp(Player player, Island island, IslandWarp warp) {
        try {
            if (Bukkit.getServer() != null) {
                IslandWarpTeleportEvent event = new IslandWarpTeleportEvent(island, player, warp, com.aether.runtime.PaperRuntime.isCurrentThreadAsync());
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    return CompletableFuture.completedFuture(false);
                }
            }
        } catch (Throwable ignored) {
        }
        return teleportSafe(player, warp.location());
    }

    @Override
    public CompletableFuture<Boolean> transferToServer(Player player, String targetServer, IslandPoint destination) {
        if (targetServer == null || targetServer.isBlank() || storage == null) {
            return CompletableFuture.completedFuture(false);
        }
        return storage.saveCrossServerTeleport(player.getUniqueId(), destination).thenCompose(v -> {
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            scheduler.runForEntity(player, () -> {
                if (!player.isOnline()) {
                    result.complete(false);
                    return;
                }
                try {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    try (DataOutputStream out = new DataOutputStream(baos)) {
                        out.writeUTF("Connect");
                        out.writeUTF(targetServer.trim());
                    }
                    player.sendPluginMessage(plugin, "BungeeCord", baos.toByteArray());
                    result.complete(true);
                } catch (Throwable ex) {
                    result.completeExceptionally(ex);
                }
            }, () -> result.complete(false));
            return result;
        });
    }
}
