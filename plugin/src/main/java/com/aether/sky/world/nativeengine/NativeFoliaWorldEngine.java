package com.aether.sky.world.nativeengine;

import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Rotation;
import org.bukkit.World;
import org.bukkit.block.Banner;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Sign;
import org.bukkit.block.Skull;
import org.bukkit.block.TrialSpawner;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.block.spawner.SpawnRule;
import org.bukkit.block.spawner.SpawnerEntry;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntitySnapshot;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootTable;
import org.bukkit.material.Colorable;
import org.bukkit.plugin.Plugin;
import org.bukkit.spawner.TrialSpawnerConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Folia-native {@link WorldEditEngine}:
 * <ul>
 *   <li>Reads Sponge {@code .schem} (v2/v3) files including air voxels, biomes, rich block entities
 *       (containers with 1.21 components, signs with placeholders, spawners, trial spawners, banners, textured skulls),
 *       and entities via Paper {@link EntitySnapshot} / SNBT conversion.</li>
 *   <li>Rotates both coordinates and {@link BlockData} orientations, clips to optional island bounds,
 *       pre-computes block counts, and executes two-phase chunk-bucketed pasting with time-budget yielding.</li>
 *   <li>Dispatches each chunk via {@code world.getChunkAtAsync} so cross-region schematics execute safely
 *       on each chunk's owning Folia region thread.</li>
 * </ul>
 */
public final class NativeFoliaWorldEngine implements WorldEditEngine {

    private record CachedSchematic(
            FileTime lastModified,
            SpongeSchematicReader.ParsedSchematic parsed,
            Map<String, Integer> blockCounts
    ) {
    }

    private record PlacedVoxel(int worldX, int worldY, int worldZ, BlockData blockData) {
    }

    private record PlacedBlockEntity(int worldX, int worldY, int worldZ, String id, Map<String, Object> nbt) {
    }

    private record PlacedEntity(double worldX, double worldY, double worldZ, String id, Map<String, Object> nbt) {
    }

    private record PlacedBiome(int worldX, int worldY, int worldZ, Biome biome) {
    }

    private record ChunkBucket(
            List<PlacedVoxel> solidVoxels,
            List<PlacedVoxel> attachedVoxels,
            List<PlacedBlockEntity> blockEntities,
            List<PlacedEntity> entities,
            List<PlacedBiome> biomes
    ) {
        ChunkBucket() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        boolean hasPhase2Work() {
            return !attachedVoxels.isEmpty() || !blockEntities.isEmpty() || !entities.isEmpty();
        }
    }

    private final Plugin plugin;
    private final AetherExecutors executors;
    private final int chunksPerTick;
    private final int pasteTimeBudgetMs;
    private final Map<Path, CachedSchematic> cache;

    public NativeFoliaWorldEngine(Plugin plugin, AetherExecutors executors, int chunksPerTick, int cacheCapacity) {
        this(plugin, executors, chunksPerTick, cacheCapacity, 8);
    }

    public NativeFoliaWorldEngine(
            Plugin plugin,
            AetherExecutors executors,
            int chunksPerTick,
            int cacheCapacity,
            int pasteTimeBudgetMs
    ) {
        this.plugin = plugin;
        this.executors = executors;
        this.chunksPerTick = Math.max(1, chunksPerTick);
        this.pasteTimeBudgetMs = Math.max(0, pasteTimeBudgetMs);
        int cap = Math.max(4, cacheCapacity);
        this.cache = new LinkedHashMap<>(cap, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Path, CachedSchematic> eldest) {
                return size() > cap;
            }
        };
    }

    @Override
    public String engineId() {
        return "native-folia";
    }

    @Override
    public boolean isFoliaSafe() {
        return true;
    }

    @Override
    public CompletableFuture<PasteResult> paste(
            Path schematicFile,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    ) {
        long startNano = System.nanoTime();
        SchematicPasteOptions opts = options != null ? options : SchematicPasteOptions.DEFAULT;
        StructureRotation structRot = toStructureRotation(opts.rotationDegrees());
        SchematicPasteOptions.ClipBounds bounds = opts.bounds();

        return CompletableFuture.supplyAsync(() -> {
            CachedSchematic cached = loadCachedSchematic(schematicFile);
            SpongeSchematicReader.ParsedSchematic parsed = cached.parsed();
            Map<String, BlockData> blockDataCache = new HashMap<>();
            Map<Long, ChunkBucket> byChunk = new LinkedHashMap<>();
            int[] bedrockAnchor = null;
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

            for (SpongeSchematicReader.Voxel voxel : parsed.nonAirVoxels()) {
                int[] rot = rotate(voxel.dx(), voxel.dz(), opts.rotationDegrees());
                int wx = originX + rot[0];
                int wy = originY + voxel.dy();
                int wz = originZ + rot[1];
                if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                    continue;
                }
                if (bounds != null && !bounds.contains(wx, wy, wz)) {
                    continue;
                }
                if (bedrockAnchor == null && "minecraft:bedrock".equals(voxel.blockDataString())) {
                    bedrockAnchor = new int[]{rot[0], voxel.dy(), rot[1]};
                }
                BlockData bd = blockDataCache.computeIfAbsent(voxel.blockDataString(), s -> {
                    try {
                        BlockData created = Bukkit.createBlockData(s);
                        if (structRot != StructureRotation.NONE) {
                            created = created.clone();
                            created.rotate(structRot);
                        }
                        return created;
                    } catch (IllegalArgumentException ex) {
                        return null;
                    }
                });
                if (bd == null) {
                    continue;
                }
                minX = Math.min(minX, wx);
                minY = Math.min(minY, wy);
                minZ = Math.min(minZ, wz);
                maxX = Math.max(maxX, wx);
                maxY = Math.max(maxY, wy);
                maxZ = Math.max(maxZ, wz);
                long chunkKey = packChunk(wx >> 4, wz >> 4);
                ChunkBucket bucket = byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket());
                if (!bd.getMaterial().isSolid() && bd.getMaterial() != Material.AIR) {
                    bucket.attachedVoxels().add(new PlacedVoxel(wx, wy, wz, bd));
                } else {
                    bucket.solidVoxels().add(new PlacedVoxel(wx, wy, wz, bd));
                }
            }

            if (!opts.ignoreAir() && !parsed.airVoxels().isEmpty()) {
                BlockData airData = Material.AIR.createBlockData();
                for (SpongeSchematicReader.Voxel air : parsed.airVoxels()) {
                    int[] rot = rotate(air.dx(), air.dz(), opts.rotationDegrees());
                    int wx = originX + rot[0];
                    int wy = originY + air.dy();
                    int wz = originZ + rot[1];
                    if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                        continue;
                    }
                    if (bounds != null && !bounds.contains(wx, wy, wz)) {
                        continue;
                    }
                    minX = Math.min(minX, wx);
                    minY = Math.min(minY, wy);
                    minZ = Math.min(minZ, wz);
                    maxX = Math.max(maxX, wx);
                    maxY = Math.max(maxY, wy);
                    maxZ = Math.max(maxZ, wz);
                    long chunkKey = packChunk(wx >> 4, wz >> 4);
                    byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                            .solidVoxels().add(new PlacedVoxel(wx, wy, wz, airData));
                }
            }

            for (SpongeSchematicReader.ParsedBlockEntity be : parsed.blockEntities()) {
                int[] rot = rotate(be.dx(), be.dz(), opts.rotationDegrees());
                int wx = originX + rot[0];
                int wy = originY + be.dy();
                int wz = originZ + rot[1];
                if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                    continue;
                }
                if (bounds != null && !bounds.contains(wx, wy, wz)) {
                    continue;
                }
                long chunkKey = packChunk(wx >> 4, wz >> 4);
                byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                        .blockEntities().add(new PlacedBlockEntity(wx, wy, wz, be.id(), be.nbt()));
            }

            if (opts.copyEntities()) {
                for (SpongeSchematicReader.ParsedEntity ent : parsed.entities()) {
                    double[] rot = rotateDouble(ent.dx(), ent.dz(), opts.rotationDegrees());
                    double wx = originX + rot[0];
                    double wy = originY + ent.dy();
                    double wz = originZ + rot[1];
                    if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                        continue;
                    }
                    int bx = (int) Math.floor(wx);
                    int bz = (int) Math.floor(wz);
                    if (bounds != null && !bounds.contains(bx, (int) Math.floor(wy), bz)) {
                        continue;
                    }
                    long chunkKey = packChunk(bx >> 4, bz >> 4);
                    byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                            .entities().add(new PlacedEntity(wx, wy, wz, ent.id(), ent.nbt()));
                }
            }

            if (opts.copyBiomes() && !parsed.biomes().isEmpty()) {
                Map<String, Biome> biomeCache = new HashMap<>();
                for (SpongeSchematicReader.ParsedBiome pb : parsed.biomes()) {
                    int[] rot = rotate(pb.dx(), pb.dz(), opts.rotationDegrees());
                    int wx = originX + rot[0];
                    int wz = originZ + rot[1];
                    int wy = pb.dy() == Integer.MIN_VALUE ? Integer.MIN_VALUE : originY + pb.dy();
                    if (wy != Integer.MIN_VALUE && (wy < world.getMinHeight() || wy >= world.getMaxHeight())) {
                        continue;
                    }
                    if (bounds != null && (wy != Integer.MIN_VALUE ? !bounds.contains(wx, wy, wz) : !bounds.contains(wx, wz))) {
                        continue;
                    }
                    Biome biome = biomeCache.computeIfAbsent(pb.biomeKey(), NativeFoliaWorldEngine::matchBiome);
                    if (biome == null) {
                        continue;
                    }
                    long chunkKey = packChunk(wx >> 4, wz >> 4);
                    byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                            .biomes().add(new PlacedBiome(wx, wy, wz, biome));
                }
            }

            PasteResult.PasteBounds pastedBounds = (minX <= maxX && minY <= maxY && minZ <= maxZ)
                    ? new PasteResult.PasteBounds(minX, minY, minZ, maxX, maxY, maxZ)
                    : null;
            return new PastePlan(byChunk, bedrockAnchor, cached.blockCounts(), pastedBounds);
        }, executors.compute()).thenCompose(plan -> {
            Map<Long, ChunkBucket> byChunk = plan.byChunk();
            if (byChunk.isEmpty()) {
                return CompletableFuture.completedFuture(new PasteResult(
                        0, 0, (System.nanoTime() - startNano) / 1_000_000L,
                        Set.of(), plan.anchorOffset(), plan.blockCounts(), plan.pastedBounds()));
            }
            Set<Long> affectedChunks = Collections.unmodifiableSet(new LinkedHashSet<>(byChunk.keySet()));
            AtomicInteger totalPlaced = new AtomicInteger(0);
            AtomicInteger totalEntities = new AtomicInteger(0);
            CompletableFuture<PasteResult> done = new CompletableFuture<>();
            Deque<Map.Entry<Long, ChunkBucket>> phase1Queue = new ArrayDeque<>(byChunk.entrySet());
            Deque<Map.Entry<Long, ChunkBucket>> phase2Queue = new ArrayDeque<>();
            for (Map.Entry<Long, ChunkBucket> entry : byChunk.entrySet()) {
                if (entry.getValue().hasPhase2Work()) {
                    phase2Queue.add(entry);
                }
            }

            drainPhase1Batch(world, opts, phase1Queue, phase2Queue, totalPlaced, totalEntities,
                    affectedChunks, plan.anchorOffset(), plan.blockCounts(), plan.pastedBounds(), startNano, done);
            return done;
        });
    }

    private record PastePlan(
            Map<Long, ChunkBucket> byChunk,
            int @Nullable [] anchorOffset,
            Map<String, Integer> blockCounts,
            @Nullable PasteResult.PasteBounds pastedBounds
    ) {
    }

    private void drainPhase1Batch(
            World world,
            SchematicPasteOptions opts,
            Deque<Map.Entry<Long, ChunkBucket>> phase1Queue,
            Deque<Map.Entry<Long, ChunkBucket>> phase2Queue,
            AtomicInteger totalPlaced,
            AtomicInteger totalEntities,
            Set<Long> affectedChunks,
            int @Nullable [] anchorOffset,
            Map<String, Integer> blockCounts,
            @Nullable PasteResult.PasteBounds pastedBounds,
            long startNano,
            CompletableFuture<PasteResult> done
    ) {
        int batchCap = Math.max(1, chunksPerTick);
        List<CompletableFuture<Void>> batch = new ArrayList<>(Math.min(batchCap, phase1Queue.size()));
        for (int i = 0; i < batchCap && !phase1Queue.isEmpty(); i++) {
            Map.Entry<Long, ChunkBucket> entry = phase1Queue.poll();
            long key = entry.getKey();
            int cx = (int) (key >> 32);
            int cz = (int) key;
            ChunkBucket bucket = entry.getValue();

            CompletableFuture<Void> chunkFuture = world.getChunkAtAsync(cx, cz, true).thenCompose(chunk -> {
                if (!bucket.biomes().isEmpty()) {
                    applyChunkBiomes(world, bucket.biomes());
                }
                List<PlacedVoxel> solids = bucket.solidVoxels();
                if (solids.isEmpty()) {
                    return CompletableFuture.completedFuture(null);
                }
                if (pasteTimeBudgetMs <= 0 || solids.size() <= 2048) {
                    for (PlacedVoxel v : solids) {
                        world.getBlockAt(v.worldX(), v.worldY(), v.worldZ()).setBlockData(v.blockData(), false);
                        totalPlaced.incrementAndGet();
                    }
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<Void> sliceDone = new CompletableFuture<>();
                placeVoxelSlices(world, cx, cz, solids, 0, totalPlaced, sliceDone);
                return sliceDone;
            });
            batch.add(chunkFuture);
        }

        CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            if (err != null) {
                done.completeExceptionally(err);
                return;
            }
            if (!phase1Queue.isEmpty()) {
                Bukkit.getGlobalRegionScheduler().runDelayed(
                        plugin,
                        task -> drainPhase1Batch(world, opts, phase1Queue, phase2Queue, totalPlaced, totalEntities,
                                affectedChunks, anchorOffset, blockCounts, pastedBounds, startNano, done),
                        1L
                );
            } else if (!phase2Queue.isEmpty()) {
                drainPhase2Batch(world, opts, phase2Queue, totalPlaced, totalEntities,
                        affectedChunks, anchorOffset, blockCounts, pastedBounds, startNano, done);
            } else {
                done.complete(new PasteResult(
                        totalPlaced.get(),
                        totalEntities.get(),
                        (System.nanoTime() - startNano) / 1_000_000L,
                        affectedChunks,
                        anchorOffset,
                        blockCounts,
                        pastedBounds
                ));
            }
        });
    }

    private void placeVoxelSlices(
            World world,
            int cx,
            int cz,
            List<PlacedVoxel> voxels,
            int startIndex,
            AtomicInteger totalPlaced,
            CompletableFuture<Void> sliceDone
    ) {
        long budgetNanos = pasteTimeBudgetMs * 1_000_000L;
        long sliceStart = System.nanoTime();
        int idx = startIndex;
        int size = voxels.size();
        while (idx < size) {
            int end = Math.min(size, idx + 256);
            for (; idx < end; idx++) {
                PlacedVoxel v = voxels.get(idx);
                world.getBlockAt(v.worldX(), v.worldY(), v.worldZ()).setBlockData(v.blockData(), false);
                totalPlaced.incrementAndGet();
            }
            if (idx < size && (System.nanoTime() - sliceStart) >= budgetNanos) {
                final int nextIdx = idx;
                Location anchor = new Location(world, (cx << 4) + 8, world.getMinHeight() + 16, (cz << 4) + 8);
                Bukkit.getRegionScheduler().runDelayed(
                        plugin,
                        anchor,
                        task -> placeVoxelSlices(world, cx, cz, voxels, nextIdx, totalPlaced, sliceDone),
                        1L
                );
                return;
            }
        }
        sliceDone.complete(null);
    }

    private void drainPhase2Batch(
            World world,
            SchematicPasteOptions opts,
            Deque<Map.Entry<Long, ChunkBucket>> phase2Queue,
            AtomicInteger totalPlaced,
            AtomicInteger totalEntities,
            Set<Long> affectedChunks,
            int @Nullable [] anchorOffset,
            Map<String, Integer> blockCounts,
            @Nullable PasteResult.PasteBounds pastedBounds,
            long startNano,
            CompletableFuture<PasteResult> done
    ) {
        int batchCap = Math.max(1, chunksPerTick);
        List<CompletableFuture<Void>> batch = new ArrayList<>(Math.min(batchCap, phase2Queue.size()));
        for (int i = 0; i < batchCap && !phase2Queue.isEmpty(); i++) {
            Map.Entry<Long, ChunkBucket> entry = phase2Queue.poll();
            long key = entry.getKey();
            int cx = (int) (key >> 32);
            int cz = (int) key;
            ChunkBucket bucket = entry.getValue();

            CompletableFuture<Void> chunkFuture = world.getChunkAtAsync(cx, cz, true).thenAccept(chunk -> {
                for (PlacedVoxel v : bucket.attachedVoxels()) {
                    world.getBlockAt(v.worldX(), v.worldY(), v.worldZ()).setBlockData(v.blockData(), false);
                    totalPlaced.incrementAndGet();
                }
                for (PlacedBlockEntity be : bucket.blockEntities()) {
                    applyBlockEntity(world, be, opts.signPlaceholders());
                }
                for (PlacedEntity ent : bucket.entities()) {
                    if (spawnParsedEntity(world, ent, opts.rotationDegrees())) {
                        totalEntities.incrementAndGet();
                    }
                }
            });
            batch.add(chunkFuture);
        }

        CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            if (err != null) {
                done.completeExceptionally(err);
                return;
            }
            if (phase2Queue.isEmpty()) {
                done.complete(new PasteResult(
                        totalPlaced.get(),
                        totalEntities.get(),
                        (System.nanoTime() - startNano) / 1_000_000L,
                        affectedChunks,
                        anchorOffset,
                        blockCounts,
                        pastedBounds
                ));
            } else {
                Bukkit.getGlobalRegionScheduler().runDelayed(
                        plugin,
                        task -> drainPhase2Batch(world, opts, phase2Queue, totalPlaced, totalEntities,
                                affectedChunks, anchorOffset, blockCounts, pastedBounds, startNano, done),
                        1L
                );
            }
        });
    }

    private static void applyChunkBiomes(World world, List<PlacedBiome> biomes) {
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        for (PlacedBiome pb : biomes) {
            if (pb.worldY() == Integer.MIN_VALUE) {
                for (int y = minY; y < maxY; y += 4) {
                    world.setBiome(pb.worldX(), y, pb.worldZ(), pb.biome());
                }
            } else {
                world.setBiome(pb.worldX(), pb.worldY(), pb.worldZ(), pb.biome());
            }
        }
    }

    private void applyBlockEntity(World world, PlacedBlockEntity be, Map<String, String> signPlaceholders) {
        try {
            Block block = world.getBlockAt(be.worldX(), be.worldY(), be.worldZ());
            BlockState state = block.getState();
            Map<String, Object> nbt = be.nbt();

            if (state instanceof InventoryHolder holder && nbt.get("Items") instanceof List<?> items) {
                Inventory inv = holder.getInventory();
                for (Object rawItem : items) {
                    if (!(rawItem instanceof Map<?, ?> itemMap)) {
                        continue;
                    }
                    ItemStack stack = deserializeItemMap(itemMap);
                    if (stack == null || stack.getType() == Material.AIR) {
                        continue;
                    }
                    int slot = asInt(itemMap.get("Slot"), -1);
                    if (slot >= 0 && slot < inv.getSize()) {
                        inv.setItem(slot, stack);
                    } else {
                        inv.addItem(stack);
                    }
                }
            } else if (state instanceof Sign sign) {
                applySignLines(sign, Side.FRONT, nbt.get("front_text"), nbt, signPlaceholders);
                applySignLines(sign, Side.BACK, nbt.get("back_text"), null, signPlaceholders);
                if (nbt.get("is_waxed") instanceof Number n && n.intValue() != 0) {
                    sign.setWaxed(true);
                }
                sign.update(true, false);
            } else if (state instanceof TrialSpawner trial) {
                if (nbt.get("is_ominous") instanceof Number n) {
                    trial.setOminous(n.intValue() != 0);
                }
                if (nbt.get("target_cooldown_length") instanceof Number n) {
                    trial.setCooldownLength(Math.max(1, n.intValue()));
                }
                if (nbt.get("required_player_range") instanceof Number n) {
                    trial.setRequiredPlayerRange(Math.max(1, n.intValue()));
                }
                if (nbt.get("normal_config") instanceof Map<?, ?> normalCfg) {
                    applyTrialSpawnerConfig(trial.getNormalConfiguration(), normalCfg);
                }
                if (nbt.get("ominous_config") instanceof Map<?, ?> ominousCfg) {
                    applyTrialSpawnerConfig(trial.getOminousConfiguration(), ominousCfg);
                }
                trial.update(true, false);
            } else if (state instanceof CreatureSpawner spawner) {
                String entityId = extractSpawnerEntityId(nbt);
                EntityType entityType = entityId != null ? matchEntityType(entityId) : null;
                if (entityType != null) {
                    spawner.setSpawnedType(entityType);
                }
                if (nbt.get("Delay") instanceof Number n) {
                    spawner.setDelay(n.intValue());
                }
                if (nbt.get("MinSpawnDelay") instanceof Number n) {
                    spawner.setMinSpawnDelay(Math.max(1, n.intValue()));
                }
                if (nbt.get("MaxSpawnDelay") instanceof Number n) {
                    spawner.setMaxSpawnDelay(Math.max(spawner.getMinSpawnDelay(), n.intValue()));
                }
                if (nbt.get("SpawnCount") instanceof Number n) {
                    spawner.setSpawnCount(Math.max(1, n.intValue()));
                }
                if (nbt.get("MaxNearbyEntities") instanceof Number n) {
                    spawner.setMaxNearbyEntities(Math.max(1, n.intValue()));
                }
                if (nbt.get("RequiredPlayerRange") instanceof Number n) {
                    spawner.setRequiredPlayerRange(Math.max(1, n.intValue()));
                }
                if (nbt.get("SpawnRange") instanceof Number n) {
                    spawner.setSpawnRange(Math.max(1, n.intValue()));
                }
                spawner.update(true, false);
            } else if (state instanceof Banner banner && nbt.get("patterns") instanceof List<?> rawPatterns) {
                List<Pattern> patterns = new ArrayList<>();
                for (Object rawPat : rawPatterns) {
                    if (!(rawPat instanceof Map<?, ?> pm)) {
                        continue;
                    }
                    String colorStr = pm.get("color") != null ? String.valueOf(pm.get("color")) : "WHITE";
                    String patStr = pm.get("pattern") != null ? String.valueOf(pm.get("pattern")) : "";
                    DyeColor color = parseDyeColor(colorStr);
                    PatternType type = matchPatternType(patStr);
                    if (color != null && type != null) {
                        patterns.add(new Pattern(color, type));
                    }
                }
                if (!patterns.isEmpty()) {
                    banner.setPatterns(patterns);
                    banner.update(true, false);
                }
            } else if (state instanceof Skull skull) {
                applySkullProfile(skull, nbt);
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to apply schematic block entity '{}' at {},{},{}: {}",
                    be.id(), be.worldX(), be.worldY(), be.worldZ(), ex.getMessage());
        }
    }

    private void applyTrialSpawnerConfig(TrialSpawnerConfiguration cfg, Map<?, ?> map) {
        if (map.get("ticks_between_spawn") instanceof Number n) {
            cfg.setDelay(n.intValue());
        }
        if (map.get("spawn_range") instanceof Number n) {
            cfg.setSpawnRange(Math.max(1, n.intValue()));
        }
        if (map.get("total_mobs") instanceof Number n) {
            cfg.setBaseSpawnsBeforeCooldown(n.floatValue());
        }
        if (map.get("simultaneous_mobs") instanceof Number n) {
            cfg.setBaseSimultaneousEntities(n.floatValue());
        }
        if (map.get("total_mobs_added_per_player") instanceof Number n) {
            cfg.setAdditionalSpawnsBeforeCooldown(n.floatValue());
        }
        if (map.get("simultaneous_mobs_added_per_player") instanceof Number n) {
            cfg.setAdditionalSimultaneousEntities(n.floatValue());
        }
        if (map.get("loot_tables_to_eject") instanceof List<?> rawRewards) {
            Map<LootTable, Integer> rewards = new LinkedHashMap<>();
            for (Object item : rawRewards) {
                if (!(item instanceof Map<?, ?> rm) || rm.get("data") == null) {
                    continue;
                }
                NamespacedKey key = NamespacedKey.fromString(String.valueOf(rm.get("data")).trim().toLowerCase(Locale.ROOT));
                LootTable lt = key != null ? Bukkit.getLootTable(key) : null;
                if (lt != null) {
                    rewards.put(lt, Math.max(1, asInt(rm.get("weight"), 1)));
                }
            }
            if (!rewards.isEmpty()) {
                cfg.setPossibleRewards(rewards);
            }
        }
        if (map.get("spawn_potentials") instanceof List<?> rawPotentials && !rawPotentials.isEmpty()) {
            List<SpawnerEntry> entries = new ArrayList<>();
            for (Object item : rawPotentials) {
                if (!(item instanceof Map<?, ?> pm)) {
                    continue;
                }
                int weight = Math.max(1, asInt(pm.get("weight"), 1));
                EntitySnapshot snapshot = null;
                if (pm.get("snapshot") instanceof String snapStr && !snapStr.isBlank()) {
                    try {
                        snapshot = Bukkit.getEntityFactory().createEntitySnapshot(snapStr);
                    } catch (Throwable ignored) {
                    }
                } else if (pm.get("data") instanceof Map<?, ?> dataMap
                        && dataMap.get("entity") instanceof Map<?, ?> entMap
                        && entMap.get("id") != null) {
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> casted = (Map<String, Object>) entMap;
                        snapshot = Bukkit.getEntityFactory().createEntitySnapshot(
                                SnbtConverter.toEntitySnbt(String.valueOf(entMap.get("id")), casted));
                    } catch (Throwable ignored) {
                    }
                }
                if (snapshot != null) {
                    SpawnRule rule = null;
                    if (pm.get("spawn_rule") instanceof Map<?, ?> ruleMap) {
                        try {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> castedRule = (Map<String, Object>) ruleMap;
                            rule = SpawnRule.deserialize(castedRule);
                        } catch (Throwable ignored) {
                        }
                    }
                    entries.add(new SpawnerEntry(snapshot, weight, rule));
                }
            }
            if (!entries.isEmpty()) {
                cfg.setPotentialSpawns(entries);
            }
        } else if (map.get("spawned_type") instanceof String typeKey) {
            EntityType type = matchEntityType(typeKey);
            if (type != null) {
                cfg.setSpawnedType(type);
            }
        }
    }

    private static void applySkullProfile(Skull skull, Map<String, Object> nbt) {
        if (nbt.get("AetherSkullProfile") instanceof Map<?, ?> aetherMap) {
            PlayerProfile profile = buildSkullProfile(
                    aetherMap.get("uuid") != null ? String.valueOf(aetherMap.get("uuid")) : null,
                    aetherMap.get("name") != null ? String.valueOf(aetherMap.get("name")) : null,
                    aetherMap.get("texture") != null ? String.valueOf(aetherMap.get("texture")) : null,
                    aetherMap.get("signature") != null ? String.valueOf(aetherMap.get("signature")) : null
            );
            if (profile != null) {
                skull.setPlayerProfile(profile);
                skull.update(true, false);
                return;
            }
        }
        if (nbt.get("profile") instanceof Map<?, ?> profMap) {
            String name = profMap.get("name") != null ? String.valueOf(profMap.get("name")) : null;
            String texture = null;
            String signature = null;
            if (profMap.get("properties") instanceof List<?> props) {
                for (Object rawProp : props) {
                    if (rawProp instanceof Map<?, ?> prop && "textures".equals(String.valueOf(prop.get("name")))) {
                        texture = prop.get("value") != null ? String.valueOf(prop.get("value")) : null;
                        signature = prop.get("signature") != null ? String.valueOf(prop.get("signature")) : null;
                        break;
                    }
                }
            }
            PlayerProfile profile = buildSkullProfile(null, name, texture, signature);
            if (profile != null) {
                skull.setPlayerProfile(profile);
                skull.update(true, false);
                return;
            }
        }
        Object ownerObj = nbt.get("SkullOwner");
        if (ownerObj instanceof String name && !name.isBlank()) {
            skull.setPlayerProfile(Bukkit.createProfile(name));
            skull.update(true, false);
        } else if (ownerObj instanceof Map<?, ?> ownerMap && ownerMap.get("Name") != null) {
            skull.setPlayerProfile(Bukkit.createProfile(String.valueOf(ownerMap.get("Name"))));
            skull.update(true, false);
        }
    }

    private static @Nullable PlayerProfile buildSkullProfile(
            @Nullable String uuidStr,
            @Nullable String name,
            @Nullable String texture,
            @Nullable String signature
    ) {
        UUID uuid = null;
        if (uuidStr != null && !uuidStr.isBlank()) {
            try {
                uuid = UUID.fromString(uuidStr);
            } catch (IllegalArgumentException ignored) {
            }
        }
        String cleanName = (name != null && !name.isBlank()) ? name : null;
        if (uuid == null && cleanName == null && (texture == null || texture.isBlank())) {
            return null;
        }
        PlayerProfile profile = Bukkit.createProfile(
                uuid != null ? uuid : (texture != null ? UUID.nameUUIDFromBytes(texture.getBytes()) : UUID.randomUUID()),
                cleanName
        );
        if (texture != null && !texture.isBlank()) {
            if (signature != null && !signature.isBlank()) {
                profile.setProperty(new ProfileProperty("textures", texture, signature));
            } else {
                profile.setProperty(new ProfileProperty("textures", texture));
            }
        }
        return profile;
    }

    private static @Nullable ItemStack deserializeItemMap(Map<?, ?> itemMap) {
        if (itemMap.get("AetherItemBytes") instanceof String b64 && !b64.isBlank()) {
            try {
                byte[] bytes = Base64.getDecoder().decode(b64);
                return ItemStack.deserializeBytes(bytes);
            } catch (Throwable ignored) {
            }
        }
        Object rawId = itemMap.get("id");
        if (rawId == null) {
            return null;
        }
        String idStr = String.valueOf(rawId);
        int count = Math.max(1, asInt(itemMap.get("count"), asInt(itemMap.get("Count"), 1)));
        if (itemMap.get("components") instanceof Map<?, ?> components && !components.isEmpty()) {
            try {
                String spec = SnbtConverter.toItemComponentSpec(idStr, components);
                ItemStack created = Bukkit.getItemFactory().createItemStack(spec);
                created.setAmount(Math.min(created.getMaxStackSize(), count));
                return created;
            } catch (Throwable ignored) {
            }
        }
        Material mat = matchMaterial(idStr);
        if (mat == null || mat == Material.AIR) {
            return null;
        }
        return new ItemStack(mat, Math.min(mat.getMaxStackSize(), count));
    }

    private static @Nullable Map<String, Object> serializeItemMap(int slot, ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Slot", (byte) slot);
        m.put("id", stack.getType().getKey().asString());
        m.put("count", stack.getAmount());
        try {
            m.put("AetherItemBytes", Base64.getEncoder().encodeToString(stack.serializeAsBytes()));
        } catch (Throwable ignored) {
        }
        return m;
    }

    private static void applySignLines(
            Sign sign,
            Side side,
            @Nullable Object sideObj,
            @Nullable Map<String, Object> legacyRoot,
            Map<String, String> placeholders
    ) {
        if (sideObj instanceof Map<?, ?> sideMap) {
            SignSide signSide = sign.getSide(side);
            if (sideMap.get("messages") instanceof List<?> msgs) {
                for (int i = 0; i < Math.min(4, msgs.size()); i++) {
                    Component comp = parseJsonOrPlainComponent(String.valueOf(msgs.get(i)));
                    signSide.line(i, applySignPlaceholders(comp, placeholders));
                }
            }
            if (sideMap.get("has_glowing_text") instanceof Number n && n.intValue() != 0) {
                signSide.setGlowingText(true);
            }
            if (sideMap.get("color") instanceof String colorStr) {
                DyeColor dc = parseDyeColor(colorStr);
                if (dc != null) {
                    signSide.setColor(dc);
                }
            }
            return;
        }
        if (side == Side.FRONT && legacyRoot != null) {
            SignSide signSide = sign.getSide(Side.FRONT);
            for (int i = 0; i < 4; i++) {
                Object raw = legacyRoot.get("Text" + (i + 1));
                if (raw != null) {
                    Component comp = parseJsonOrPlainComponent(String.valueOf(raw));
                    signSide.line(i, applySignPlaceholders(comp, placeholders));
                }
            }
        }
    }

    private static Component applySignPlaceholders(Component comp, Map<String, String> placeholders) {
        if (placeholders == null || placeholders.isEmpty()) {
            return comp;
        }
        Component out = comp;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            out = out.replaceText(b -> b.matchLiteral(entry.getKey()).replacement(entry.getValue()));
        }
        return out;
    }

    private static Component parseJsonOrPlainComponent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("{")) {
            try {
                return GsonComponentSerializer.gson().deserialize(trimmed);
            } catch (Throwable ignored) {
            }
        }
        return Component.text(extractPlainSignText(raw));
    }

    static String extractPlainSignText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.startsWith("{") && trimmed.contains("\"text\"")) {
            int idx = trimmed.indexOf("\"text\"");
            int colon = trimmed.indexOf(':', idx);
            if (colon >= 0) {
                int q1 = trimmed.indexOf('"', colon + 1);
                int q2 = q1 >= 0 ? trimmed.indexOf('"', q1 + 1) : -1;
                if (q1 >= 0 && q2 > q1) {
                    return trimmed.substring(q1 + 1, q2);
                }
            }
        }
        return trimmed;
    }

    private static @Nullable String extractSpawnerEntityId(Map<String, Object> nbt) {
        if (nbt.get("SpawnData") instanceof Map<?, ?> spawnData) {
            if (spawnData.get("entity") instanceof Map<?, ?> entityMap && entityMap.get("id") != null) {
                return String.valueOf(entityMap.get("id"));
            }
            if (spawnData.get("id") != null) {
                return String.valueOf(spawnData.get("id"));
            }
        }
        return null;
    }

    @SuppressWarnings("UnstableApiUsage")
    private boolean spawnParsedEntity(World world, PlacedEntity ent, int rotationDegrees) {
        try {
            Map<String, Object> nbt = ent.nbt();
            float yaw = 0.0f;
            float pitch = 0.0f;
            if (nbt.get("Rotation") instanceof List<?> rotList && rotList.size() >= 2) {
                yaw = asFloat(rotList.get(0), 0.0f) + rotationDegrees;
                pitch = asFloat(rotList.get(1), 0.0f);
            }
            Location loc = new Location(world, ent.worldX(), ent.worldY(), ent.worldZ(), yaw, pitch);

            if (nbt.get("AetherSnapshot") instanceof String snapStr && !snapStr.isBlank()) {
                try {
                    EntitySnapshot snap = Bukkit.getEntityFactory().createEntitySnapshot(snapStr);
                    Entity spawned = snap.createEntity(loc);
                    if (rotationDegrees != 0) {
                        spawned.setRotation(spawned.getYaw() + rotationDegrees, spawned.getPitch());
                    }
                    return true;
                } catch (Throwable ignored) {
                }
            }
            if (!nbt.isEmpty()) {
                try {
                    String snbt = SnbtConverter.toEntitySnbt(ent.id(), nbt);
                    EntitySnapshot snap = Bukkit.getEntityFactory().createEntitySnapshot(snbt);
                    Entity spawned = snap.createEntity(loc);
                    if (rotationDegrees != 0) {
                        spawned.setRotation(spawned.getYaw() + rotationDegrees, spawned.getPitch());
                    }
                    return true;
                } catch (Throwable ignored) {
                }
            }

            EntityType type = matchEntityType(ent.id());
            if (type == null || !type.isSpawnable()) {
                return false;
            }
            Entity spawned = world.spawnEntity(loc, type);

            if (nbt.get("CustomName") != null) {
                spawned.customName(parseJsonOrPlainComponent(String.valueOf(nbt.get("CustomName"))));
                if (nbt.get("CustomNameVisible") instanceof Number n && n.intValue() != 0) {
                    spawned.setCustomNameVisible(true);
                }
            }
            if (nbt.get("Silent") instanceof Number n && n.intValue() != 0) {
                spawned.setSilent(true);
            }
            if (nbt.get("Invulnerable") instanceof Number n && n.intValue() != 0) {
                spawned.setInvulnerable(true);
            }
            if (nbt.get("Glowing") instanceof Number n && n.intValue() != 0) {
                spawned.setGlowing(true);
            }
            if (nbt.get("NoGravity") instanceof Number n && n.intValue() != 0) {
                spawned.setGravity(false);
            }
            if (spawned instanceof Mob mob && nbt.get("NoAI") instanceof Number n && n.intValue() != 0) {
                mob.setAware(false);
            }
            if (spawned instanceof Ageable ageable) {
                if (nbt.get("Age") instanceof Number n) {
                    ageable.setAge(n.intValue());
                } else if (nbt.get("IsBaby") instanceof Number n && n.intValue() != 0) {
                    ageable.setBaby();
                }
            }
            if (spawned instanceof Colorable colorable && nbt.get("Color") instanceof Number n) {
                DyeColor[] values = DyeColor.values();
                int idx = n.intValue();
                if (idx >= 0 && idx < values.length) {
                    colorable.setColor(values[idx]);
                }
            }
            if (spawned instanceof Tameable tameable && nbt.get("Tamed") instanceof Number n) {
                tameable.setTamed(n.intValue() != 0);
            }
            if (spawned instanceof Villager villager) {
                if (nbt.get("VillagerProfession") instanceof String profKey) {
                    Villager.Profession prof = matchRegistry(RegistryKey.VILLAGER_PROFESSION, profKey);
                    if (prof != null) {
                        villager.setProfession(prof);
                    }
                }
                if (nbt.get("VillagerType") instanceof String typeKey) {
                    Villager.Type vType = matchRegistry(RegistryKey.VILLAGER_TYPE, typeKey);
                    if (vType != null) {
                        villager.setVillagerType(vType);
                    }
                }
                if (nbt.get("VillagerLevel") instanceof Number lvl) {
                    villager.setVillagerLevel(Math.max(1, Math.min(5, lvl.intValue())));
                }
            }
            if (spawned instanceof ArmorStand stand) {
                if (nbt.get("Small") instanceof Number n) stand.setSmall(n.intValue() != 0);
                if (nbt.get("ShowArms") instanceof Number n) stand.setArms(n.intValue() != 0);
                if (nbt.get("NoBasePlate") instanceof Number n) stand.setBasePlate(n.intValue() == 0);
                if (nbt.get("Marker") instanceof Number n) stand.setMarker(n.intValue() != 0);
                if (nbt.get("Invisible") instanceof Number n) stand.setVisible(n.intValue() == 0);
                if (nbt.get("AetherEquipment") instanceof Map<?, ?> eqMap) {
                    EntityEquipment eq = stand.getEquipment();
                    if (eq != null) {
                        for (Map.Entry<?, ?> e : eqMap.entrySet()) {
                            try {
                                EquipmentSlot slot = EquipmentSlot.valueOf(String.valueOf(e.getKey()));
                                if (e.getValue() instanceof String b64 && !b64.isBlank()) {
                                    eq.setItem(slot, ItemStack.deserializeBytes(Base64.getDecoder().decode(b64)));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
            if (spawned instanceof ItemFrame frame) {
                if (nbt.get("AetherItemBytes") instanceof String b64 && !b64.isBlank()) {
                    try {
                        frame.setItem(ItemStack.deserializeBytes(Base64.getDecoder().decode(b64)), false);
                    } catch (Throwable ignored) {
                    }
                }
                if (nbt.get("ItemRotation") instanceof Number n) {
                    Rotation[] rots = Rotation.values();
                    int rIdx = Math.floorMod(n.intValue(), rots.length);
                    frame.setRotation(rots[rIdx]);
                }
                if (nbt.get("Fixed") instanceof Number n) frame.setFixed(n.intValue() != 0);
                if (nbt.get("Invisible") instanceof Number n) frame.setVisible(n.intValue() == 0);
            }
            return true;
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to spawn schematic entity '{}' at {},{},{}: {}",
                    ent.id(), ent.worldX(), ent.worldY(), ent.worldZ(), ex.getMessage());
            return false;
        }
    }

    private static @Nullable Material matchMaterial(String rawId) {
        String cleaned = rawId.trim();
        Material direct = Material.matchMaterial(cleaned);
        if (direct != null) {
            return direct;
        }
        if (cleaned.startsWith("minecraft:")) {
            return Material.matchMaterial(cleaned.substring("minecraft:".length()));
        }
        return null;
    }

    private static @Nullable EntityType matchEntityType(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(rawId.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        return Registry.ENTITY_TYPE.get(key);
    }

    @SuppressWarnings("UnstableApiUsage")
    private static @Nullable Biome matchBiome(String rawId) {
        if (rawId == null || rawId.isBlank() || Bukkit.getServer() == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(rawId.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
    }

    @SuppressWarnings("UnstableApiUsage")
    private static @Nullable PatternType matchPatternType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
        if (key != null) {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.BANNER_PATTERN).get(key);
        }
        return null;
    }

    @SuppressWarnings("UnstableApiUsage")
    private static <T extends org.bukkit.Keyed> @Nullable T matchRegistry(RegistryKey<T> registryKey, String raw) {
        NamespacedKey key = NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        return RegistryAccess.registryAccess().getRegistry(registryKey).get(key);
    }

    private static @Nullable DyeColor parseDyeColor(String raw) {
        try {
            return DyeColor.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int asInt(@Nullable Object obj, int fallback) {
        return obj instanceof Number n ? n.intValue() : fallback;
    }

    private static float asFloat(@Nullable Object obj, float fallback) {
        return obj instanceof Number n ? n.floatValue() : fallback;
    }

    @Override
    public CompletableFuture<Void> clearRegion(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            @Nullable Collection<Long> dirtyChunks
    ) {
        Deque<Long> queue = new ArrayDeque<>();
        if (dirtyChunks != null && !dirtyChunks.isEmpty()) {
            queue.addAll(dirtyChunks);
        } else {
            int minCx = minBlockX >> 4;
            int maxCx = maxBlockX >> 4;
            int minCz = minBlockZ >> 4;
            int maxCz = maxBlockZ >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    queue.add(packChunk(cx, cz));
                }
            }
        }
        if (queue.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }

        CompletableFuture<Void> done = new CompletableFuture<>();
        drainClearBatch(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ, queue, done);
        return done;
    }

    private void drainClearBatch(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            Deque<Long> queue,
            CompletableFuture<Void> done
    ) {
        List<CompletableFuture<Void>> batch = new ArrayList<>(chunksPerTick);
        for (int i = 0; i < chunksPerTick && !queue.isEmpty(); i++) {
            long key = queue.poll();
            int cx = (int) (key >> 32);
            int cz = (int) key;
            batch.add(world.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                if (chunk == null) {
                    return;
                }
                clearChunkWithinBounds(world, chunk, minBlockX, maxBlockX, minBlockZ, maxBlockZ);
            }));
        }

        CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            if (err != null) {
                done.completeExceptionally(err);
                return;
            }
            if (queue.isEmpty()) {
                done.complete(null);
            } else {
                Bukkit.getGlobalRegionScheduler().runDelayed(
                        plugin,
                        task -> drainClearBatch(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ, queue, done),
                        1L
                );
            }
        });
    }

    private static void clearChunkWithinBounds(
            World world,
            Chunk chunk,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ
    ) {
        for (Entity entity : chunk.getEntities()) {
            if (!(entity instanceof Player)) {
                int ex = entity.getLocation().getBlockX();
                int ez = entity.getLocation().getBlockZ();
                if (ex >= minBlockX && ex <= maxBlockX && ez >= minBlockZ && ez <= maxBlockZ) {
                    entity.remove();
                }
            }
        }

        ChunkSnapshot snapshot = chunk.getChunkSnapshot(false, false, false);
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        int sectionCount = (maxY - minY) >> 4;
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        BlockData air = Material.AIR.createBlockData();

        for (int s = 0; s < sectionCount; s++) {
            if (snapshot.isSectionEmpty(s)) {
                continue;
            }
            int sy0 = minY + (s << 4);
            int sy1 = Math.min(maxY, sy0 + 16);
            for (int lx = 0; lx < 16; lx++) {
                int wx = baseX + lx;
                if (wx < minBlockX || wx > maxBlockX) {
                    continue;
                }
                for (int lz = 0; lz < 16; lz++) {
                    int wz = baseZ + lz;
                    if (wz < minBlockZ || wz > maxBlockZ) {
                        continue;
                    }
                    for (int wy = sy0; wy < sy1; wy++) {
                        if (!snapshot.getBlockType(lx, wy, lz).isAir()) {
                            Block b = chunk.getBlock(lx, wy, lz);
                            b.setBlockData(air, false);
                        }
                    }
                }
            }
        }
    }

    @Override
    public CompletableFuture<Void> setBiome(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            Biome biome
    ) {
        int minCx = minBlockX >> 4;
        int maxCx = maxBlockX >> 4;
        int minCz = minBlockZ >> 4;
        int maxCz = maxBlockZ >> 4;
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                final int fcx = cx;
                final int fcz = cz;
                futures.add(world.getChunkAtAsync(fcx, fcz, true).thenAccept(chunk -> {
                    int bx0 = Math.max(minBlockX, fcx << 4);
                    int bx1 = Math.min(maxBlockX, (fcx << 4) + 15);
                    int bz0 = Math.max(minBlockZ, fcz << 4);
                    int bz1 = Math.min(maxBlockZ, (fcz << 4) + 15);
                    for (int x = bx0; x <= bx1; x += 4) {
                        for (int z = bz0; z <= bz1; z += 4) {
                            for (int y = minY; y < maxY; y += 4) {
                                world.setBiome(x, y, z, biome);
                            }
                        }
                    }
                }));
            }
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    @Override
    public CompletableFuture<Void> captureRegion(
            World world,
            int minBlockX,
            int minBlockY,
            int minBlockZ,
            int maxBlockX,
            int maxBlockY,
            int maxBlockZ,
            Path targetFile
    ) {
        return captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ,
                targetFile, SchematicCaptureOptions.DEFAULT);
    }

    @Override
    public CompletableFuture<Void> captureRegion(
            World world,
            int minBlockX,
            int minBlockY,
            int minBlockZ,
            int maxBlockX,
            int maxBlockY,
            int maxBlockZ,
            Path targetFile,
            SchematicCaptureOptions options
    ) {
        SchematicCaptureOptions opts = options != null ? options : SchematicCaptureOptions.DEFAULT;
        int width = maxBlockX - minBlockX + 1;
        int height = maxBlockY - minBlockY + 1;
        int length = maxBlockZ - minBlockZ + 1;
        long totalVolume = (long) width * (long) height * (long) length;
        if (width <= 0 || height <= 0 || length <= 0 || totalVolume <= 0 || totalVolume > 64_000_000L) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid region bounds"));
        }
        int volInt = (int) totalVolume;
        String[] capturedStates = new String[volInt];
        String[] capturedBiomes = opts.captureBiomes() ? new String[volInt] : null;
        List<SpongeSchematicReader.ParsedBlockEntity> blockEntities = Collections.synchronizedList(new ArrayList<>());
        List<SpongeSchematicReader.ParsedEntity> entities = Collections.synchronizedList(new ArrayList<>());

        int minCx = minBlockX >> 4;
        int maxCx = maxBlockX >> 4;
        int minCz = minBlockZ >> 4;
        int maxCz = maxBlockZ >> 4;
        List<CompletableFuture<Void>> chunkReads = new ArrayList<>();

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                final int fcx = cx;
                final int fcz = cz;
                CompletableFuture<Void> chunkFuture = new CompletableFuture<>();
                world.getChunkAtAsync(fcx, fcz, true).whenComplete((chunk, err) -> {
                    if (err != null || chunk == null) {
                        chunkFuture.completeExceptionally(err != null ? err : new IllegalStateException("Chunk load failed"));
                        return;
                    }
                    Location anchor = new Location(world, (fcx << 4) + 8, minBlockY, (fcz << 4) + 8);
                    Bukkit.getRegionScheduler().run(plugin, anchor, task -> {
                        try {
                            int bx0 = Math.max(minBlockX, fcx << 4);
                            int bx1 = Math.min(maxBlockX, (fcx << 4) + 15);
                            int bz0 = Math.max(minBlockZ, fcz << 4);
                            int bz1 = Math.min(maxBlockZ, (fcz << 4) + 15);
                            for (int y = minBlockY; y <= maxBlockY; y++) {
                                int dy = y - minBlockY;
                                int yBase = dy * width * length;
                                for (int z = bz0; z <= bz1; z++) {
                                    int dz = z - minBlockZ;
                                    int zBase = yBase + dz * width;
                                    for (int x = bx0; x <= bx1; x++) {
                                        Block block = world.getBlockAt(x, y, z);
                                        int dx = x - minBlockX;
                                        Material mat = block.getType();
                                        capturedStates[zBase + dx] = (!opts.saveAir() && mat.isAir())
                                                ? "minecraft:air"
                                                : block.getBlockData().getAsString();
                                        if (opts.captureBiomes() && capturedBiomes != null) {
                                            capturedBiomes[zBase + dx] = world.getBiome(x, y, z).getKey().asString();
                                        }
                                        if (opts.captureBlockEntities() && !mat.isAir()) {
                                            captureBlockEntity(block, dx + opts.offsetX(), dy + opts.offsetY(), dz + opts.offsetZ(), blockEntities);
                                        }
                                    }
                                }
                            }
                            if (opts.captureEntities()) {
                                for (Entity e : chunk.getEntities()) {
                                    if (e instanceof Player) {
                                        continue;
                                    }
                                    Location el = e.getLocation();
                                    if (el.getX() < minBlockX || el.getX() > maxBlockX + 1
                                            || el.getY() < minBlockY || el.getY() > maxBlockY + 1
                                            || el.getZ() < minBlockZ || el.getZ() > maxBlockZ + 1) {
                                        continue;
                                    }
                                    captureEntity(e, el, minBlockX - opts.offsetX(), minBlockY - opts.offsetY(),
                                            minBlockZ - opts.offsetZ(), entities);
                                }
                            }
                            chunkFuture.complete(null);
                        } catch (Throwable ex) {
                            chunkFuture.completeExceptionally(ex);
                        }
                    });
                });
                chunkReads.add(chunkFuture);
            }
        }

        return CompletableFuture.allOf(chunkReads.toArray(CompletableFuture[]::new))
                .thenRunAsync(() -> {
                    try {
                        int trimMinX = 0, trimMaxX = width - 1;
                        int trimMinY = 0, trimMaxY = height - 1;
                        int trimMinZ = 0, trimMaxZ = length - 1;
                        if (!opts.saveAir()) {
                            int tMinX = width, tMinY = height, tMinZ = length;
                            int tMaxX = -1, tMaxY = -1, tMaxZ = -1;
                            for (int dy = 0; dy < height; dy++) {
                                int yBase = dy * width * length;
                                for (int dz = 0; dz < length; dz++) {
                                    int zBase = yBase + dz * width;
                                    for (int dx = 0; dx < width; dx++) {
                                        String st = capturedStates[zBase + dx];
                                        if (st != null && !SpongeSchematicReader.isAirState(st)) {
                                            tMinX = Math.min(tMinX, dx);
                                            tMinY = Math.min(tMinY, dy);
                                            tMinZ = Math.min(tMinZ, dz);
                                            tMaxX = Math.max(tMaxX, dx);
                                            tMaxY = Math.max(tMaxY, dy);
                                            tMaxZ = Math.max(tMaxZ, dz);
                                        }
                                    }
                                }
                            }
                            if (tMaxX >= tMinX && tMaxY >= tMinY && tMaxZ >= tMinZ) {
                                trimMinX = tMinX;
                                trimMaxX = tMaxX;
                                trimMinY = tMinY;
                                trimMaxY = tMaxY;
                                trimMinZ = tMinZ;
                                trimMaxZ = tMaxZ;
                            }
                        }

                        int outW = trimMaxX - trimMinX + 1;
                        int outH = trimMaxY - trimMinY + 1;
                        int outL = trimMaxZ - trimMinZ + 1;
                        int outOffX = opts.offsetX() + trimMinX;
                        int outOffY = opts.offsetY() + trimMinY;
                        int outOffZ = opts.offsetZ() + trimMinZ;

                        Map<String, Integer> palette = new LinkedHashMap<>();
                        palette.put("minecraft:air", 0);
                        ByteArrayOutputStream blockBytes = new ByteArrayOutputStream(outW * outH * outL);

                        Map<String, Integer> biomePalette = capturedBiomes != null ? new LinkedHashMap<>() : null;
                        ByteArrayOutputStream bOut = capturedBiomes != null ? new ByteArrayOutputStream(outW * outH * outL) : null;

                        for (int dy = trimMinY; dy <= trimMaxY; dy++) {
                            int yBase = dy * width * length;
                            for (int dz = trimMinZ; dz <= trimMaxZ; dz++) {
                                int zBase = yBase + dz * width;
                                for (int dx = trimMinX; dx <= trimMaxX; dx++) {
                                    String state = capturedStates[zBase + dx];
                                    String key = state != null ? state : "minecraft:air";
                                    int pid = palette.computeIfAbsent(key, k -> palette.size());
                                    writeVarInt(blockBytes, pid);

                                    if (capturedBiomes != null && biomePalette != null && bOut != null) {
                                        String bKey = capturedBiomes[zBase + dx];
                                        String bk = bKey != null ? bKey : "minecraft:plains";
                                        int bid = biomePalette.computeIfAbsent(bk, ignored -> biomePalette.size());
                                        writeVarInt(bOut, bid);
                                    }
                                }
                            }
                        }

                        byte[] biomeBytes = bOut != null ? bOut.toByteArray() : null;

                        Map<String, Object> metadata = new LinkedHashMap<>();
                        metadata.put("AetherSpawnYaw", opts.yaw());
                        metadata.put("AetherSpawnPitch", opts.pitch());

                        SpongeSchematicReader.writeSpongeV3(
                                targetFile, outW, outH, outL,
                                outOffX, outOffY, outOffZ,
                                palette, blockBytes.toByteArray(),
                                List.copyOf(blockEntities), List.copyOf(entities),
                                biomePalette, biomeBytes, metadata
                        );
                    } catch (IOException ex) {
                        throw new RuntimeException("Failed to write captured schematic", ex);
                    }
                }, executors.compute());
    }

    private static void captureBlockEntity(
            Block block,
            int relX,
            int relY,
            int relZ,
            List<SpongeSchematicReader.ParsedBlockEntity> out
    ) {
        BlockState state = block.getState(false);
        if (state instanceof InventoryHolder holder) {
            Inventory inv = holder.getInventory();
            List<Map<String, Object>> items = new ArrayList<>();
            for (int slot = 0; slot < inv.getSize(); slot++) {
                ItemStack stack = inv.getItem(slot);
                Map<String, Object> itemMap = serializeItemMap(slot, stack);
                if (itemMap != null) {
                    items.add(itemMap);
                }
            }
            if (!items.isEmpty()) {
                out.add(new SpongeSchematicReader.ParsedBlockEntity(
                        relX, relY, relZ, block.getType().getKey().asString(), Map.of("Items", items)));
            }
        } else if (state instanceof Sign sign) {
            Map<String, Object> nbt = new LinkedHashMap<>();
            nbt.put("front_text", captureSignSide(sign.getSide(Side.FRONT)));
            nbt.put("back_text", captureSignSide(sign.getSide(Side.BACK)));
            nbt.put("is_waxed", sign.isWaxed() ? (byte) 1 : (byte) 0);
            out.add(new SpongeSchematicReader.ParsedBlockEntity(relX, relY, relZ, "minecraft:sign", nbt));
        } else if (state instanceof TrialSpawner trial) {
            Map<String, Object> nbt = new LinkedHashMap<>();
            nbt.put("is_ominous", trial.isOminous() ? (byte) 1 : (byte) 0);
            nbt.put("target_cooldown_length", trial.getCooldownLength());
            nbt.put("required_player_range", trial.getRequiredPlayerRange());
            nbt.put("normal_config", captureTrialSpawnerConfig(trial.getNormalConfiguration()));
            nbt.put("ominous_config", captureTrialSpawnerConfig(trial.getOminousConfiguration()));
            out.add(new SpongeSchematicReader.ParsedBlockEntity(relX, relY, relZ, "minecraft:trial_spawner", nbt));
        } else if (state instanceof CreatureSpawner spawner && spawner.getSpawnedType() != null) {
            Map<String, Object> nbt = new LinkedHashMap<>();
            nbt.put("SpawnData", Map.of("entity", Map.of("id", spawner.getSpawnedType().getKey().asString())));
            nbt.put("Delay", (short) spawner.getDelay());
            nbt.put("MinSpawnDelay", (short) spawner.getMinSpawnDelay());
            nbt.put("MaxSpawnDelay", (short) spawner.getMaxSpawnDelay());
            nbt.put("SpawnCount", (short) spawner.getSpawnCount());
            nbt.put("MaxNearbyEntities", (short) spawner.getMaxNearbyEntities());
            nbt.put("RequiredPlayerRange", (short) spawner.getRequiredPlayerRange());
            nbt.put("SpawnRange", (short) spawner.getSpawnRange());
            out.add(new SpongeSchematicReader.ParsedBlockEntity(relX, relY, relZ, "minecraft:mob_spawner", nbt));
        } else if (state instanceof Banner banner && !banner.getPatterns().isEmpty()) {
            List<Map<String, Object>> patterns = new ArrayList<>();
            for (Pattern pat : banner.getPatterns()) {
                NamespacedKey patKey = RegistryAccess.registryAccess().getRegistry(RegistryKey.BANNER_PATTERN).getKey(pat.getPattern());
                if (patKey != null) {
                    patterns.add(Map.of(
                            "color", pat.getColor().name().toLowerCase(Locale.ROOT),
                            "pattern", patKey.asString()
                    ));
                }
            }
            out.add(new SpongeSchematicReader.ParsedBlockEntity(
                    relX, relY, relZ, "minecraft:banner", Map.of("patterns", patterns)));
        } else if (state instanceof Skull skull && skull.getPlayerProfile() != null) {
            PlayerProfile profile = skull.getPlayerProfile();
            Map<String, Object> profileMap = new LinkedHashMap<>();
            if (profile.getId() != null) {
                profileMap.put("uuid", profile.getId().toString());
            }
            if (profile.getName() != null) {
                profileMap.put("name", profile.getName());
            }
            for (ProfileProperty prop : profile.getProperties()) {
                if ("textures".equals(prop.getName())) {
                    profileMap.put("texture", prop.getValue());
                    if (prop.getSignature() != null) {
                        profileMap.put("signature", prop.getSignature());
                    }
                    break;
                }
            }
            if (!profileMap.isEmpty()) {
                Map<String, Object> nbt = new LinkedHashMap<>();
                nbt.put("AetherSkullProfile", profileMap);
                if (profile.getName() != null) {
                    nbt.put("SkullOwner", profile.getName());
                }
                out.add(new SpongeSchematicReader.ParsedBlockEntity(relX, relY, relZ, "minecraft:skull", nbt));
            }
        }
    }

    private static Map<String, Object> captureTrialSpawnerConfig(TrialSpawnerConfiguration cfg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ticks_between_spawn", cfg.getDelay());
        map.put("spawn_range", cfg.getSpawnRange());
        map.put("total_mobs", cfg.getBaseSpawnsBeforeCooldown());
        map.put("simultaneous_mobs", cfg.getBaseSimultaneousEntities());
        map.put("total_mobs_added_per_player", cfg.getAdditionalSpawnsBeforeCooldown());
        map.put("simultaneous_mobs_added_per_player", cfg.getAdditionalSimultaneousEntities());
        if (!cfg.getPossibleRewards().isEmpty()) {
            List<Map<String, Object>> rewards = new ArrayList<>();
            for (Map.Entry<LootTable, Integer> e : cfg.getPossibleRewards().entrySet()) {
                rewards.add(Map.of(
                        "data", e.getKey().getKey().asString(),
                        "weight", e.getValue()
                ));
            }
            map.put("loot_tables_to_eject", rewards);
        }
        List<SpawnerEntry> potentials = cfg.getPotentialSpawns();
        if (!potentials.isEmpty()) {
            List<Map<String, Object>> list = new ArrayList<>(potentials.size());
            for (SpawnerEntry se : potentials) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("snapshot", se.getSnapshot().getAsString());
                entry.put("weight", se.getSpawnWeight());
                if (se.getSpawnRule() != null) {
                    entry.put("spawn_rule", se.getSpawnRule().serialize());
                }
                list.add(entry);
            }
            map.put("spawn_potentials", list);
        } else if (cfg.getSpawnedType() != null) {
            map.put("spawned_type", cfg.getSpawnedType().getKey().asString());
        }
        return map;
    }

    private static Map<String, Object> captureSignSide(SignSide side) {
        List<String> msgs = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            msgs.add(GsonComponentSerializer.gson().serialize(side.line(i)));
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("messages", msgs);
        map.put("has_glowing_text", side.isGlowingText() ? (byte) 1 : (byte) 0);
        if (side.getColor() != null) {
            map.put("color", side.getColor().name().toLowerCase(Locale.ROOT));
        }
        return map;
    }

    private static void captureEntity(
            Entity e,
            Location el,
            double originBaseX,
            double originBaseY,
            double originBaseZ,
            List<SpongeSchematicReader.ParsedEntity> out
    ) {
        Map<String, Object> nbt = new LinkedHashMap<>();
        try {
            EntitySnapshot snapshot = e.createSnapshot();
            if (snapshot != null) {
                nbt.put("AetherSnapshot", snapshot.getAsString());
            }
        } catch (Throwable ignored) {
        }
        nbt.put("Rotation", List.of(el.getYaw(), el.getPitch()));
        Component customName = e.customName();
        if (customName != null) {
            nbt.put("CustomName", GsonComponentSerializer.gson().serialize(customName));
            nbt.put("CustomNameVisible", e.isCustomNameVisible() ? (byte) 1 : (byte) 0);
        }
        if (e.isSilent()) nbt.put("Silent", (byte) 1);
        if (e.isInvulnerable()) nbt.put("Invulnerable", (byte) 1);
        if (e.isGlowing()) nbt.put("Glowing", (byte) 1);
        if (!e.hasGravity()) nbt.put("NoGravity", (byte) 1);
        if (e instanceof Mob mob && !mob.isAware()) nbt.put("NoAI", (byte) 1);
        if (e instanceof Ageable ageable) {
            nbt.put("Age", ageable.getAge());
            nbt.put("IsBaby", !ageable.isAdult() ? (byte) 1 : (byte) 0);
        }
        if (e instanceof Colorable colorable && colorable.getColor() != null) {
            nbt.put("Color", (byte) colorable.getColor().ordinal());
        }
        if (e instanceof Tameable tameable && tameable.isTamed()) {
            nbt.put("Tamed", (byte) 1);
        }
        if (e instanceof Villager villager) {
            nbt.put("VillagerProfession", villager.getProfession().getKey().asString());
            nbt.put("VillagerType", villager.getVillagerType().getKey().asString());
            nbt.put("VillagerLevel", villager.getVillagerLevel());
        }
        if (e instanceof ArmorStand stand) {
            nbt.put("Small", stand.isSmall() ? (byte) 1 : (byte) 0);
            nbt.put("ShowArms", stand.hasArms() ? (byte) 1 : (byte) 0);
            nbt.put("NoBasePlate", !stand.hasBasePlate() ? (byte) 1 : (byte) 0);
            nbt.put("Marker", stand.isMarker() ? (byte) 1 : (byte) 0);
            nbt.put("Invisible", !stand.isVisible() ? (byte) 1 : (byte) 0);
            EntityEquipment eq = stand.getEquipment();
            if (eq != null) {
                Map<String, String> eqMap = new LinkedHashMap<>();
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    try {
                        ItemStack item = eq.getItem(slot);
                        if (item != null && item.getType() != Material.AIR) {
                            eqMap.put(slot.name(), Base64.getEncoder().encodeToString(item.serializeAsBytes()));
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (!eqMap.isEmpty()) {
                    nbt.put("AetherEquipment", eqMap);
                }
            }
        }
        if (e instanceof ItemFrame frame) {
            ItemStack item = frame.getItem();
            if (item != null && item.getType() != Material.AIR) {
                nbt.put("AetherItemBytes", Base64.getEncoder().encodeToString(item.serializeAsBytes()));
            }
            nbt.put("ItemRotation", (byte) frame.getRotation().ordinal());
            nbt.put("Fixed", frame.isFixed() ? (byte) 1 : (byte) 0);
            nbt.put("Invisible", !frame.isVisible() ? (byte) 1 : (byte) 0);
        }

        out.add(new SpongeSchematicReader.ParsedEntity(
                el.getX() - originBaseX,
                el.getY() - originBaseY,
                el.getZ() - originBaseZ,
                e.getType().getKey().asString(),
                nbt
        ));
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    @Override
    public CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
        return CompletableFuture.supplyAsync(() -> {
            SpongeSchematicReader.ParsedSchematic parsed = loadCachedSchematic(schematicFile).parsed();
            int limit = Math.max(1, maxBlocks);
            List<PreviewBlock> out = new ArrayList<>(Math.min(limit, parsed.nonAirVoxels().size()));
            for (SpongeSchematicReader.Voxel v : parsed.nonAirVoxels()) {
                if (out.size() >= limit) {
                    break;
                }
                out.add(new PreviewBlock(v.dx(), v.dy(), v.dz(), v.blockDataString()));
            }
            return Collections.unmodifiableList(out);
        }, executors.compute());
    }

    @Override
    public CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
        return CompletableFuture.supplyAsync(() -> loadCachedSchematic(schematicFile).blockCounts(), executors.compute());
    }

    @Override
    public void invalidateCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    private CachedSchematic loadCachedSchematic(Path file) {
        Path norm = file.toAbsolutePath().normalize();
        try {
            FileTime mtime = Files.getLastModifiedTime(norm);
            synchronized (cache) {
                CachedSchematic cached = cache.get(norm);
                if (cached != null && cached.lastModified().equals(mtime)) {
                    return cached;
                }
            }
            SpongeSchematicReader.ParsedSchematic parsed = SpongeSchematicReader.read(norm);
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (SpongeSchematicReader.Voxel v : parsed.nonAirVoxels()) {
                String state = v.blockDataString();
                int bracket = state.indexOf('[');
                String blockId = bracket > 0 ? state.substring(0, bracket) : state;
                counts.merge(blockId, 1, Integer::sum);
            }
            CachedSchematic built = new CachedSchematic(mtime, parsed, Collections.unmodifiableMap(counts));
            synchronized (cache) {
                cache.put(norm, built);
            }
            return built;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to read schematic " + norm, ex);
        }
    }

    private static StructureRotation toStructureRotation(int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> StructureRotation.CLOCKWISE_90;
            case 180 -> StructureRotation.CLOCKWISE_180;
            case 270 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
    }

    private static int[] rotate(int dx, int dz, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new int[]{-dz, dx};
            case 180 -> new int[]{-dx, -dz};
            case 270 -> new int[]{dz, -dx};
            default -> new int[]{dx, dz};
        };
    }

    private static double[] rotateDouble(double dx, double dz, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new double[]{-dz, dx};
            case 180 -> new double[]{-dx, -dz};
            case 270 -> new double[]{dz, -dx};
            default -> new double[]{dx, dz};
        };
    }

    private static long packChunk(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }
}
