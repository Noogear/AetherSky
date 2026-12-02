package com.aether.sky.world.nativeengine;

import com.aether.runtime.scheduler.AetherScheduler;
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

    private final NativeRegionOps regionOps = new NativeRegionOps(this);

    record CachedSchematic(
            FileTime lastModified,
            SpongeSchematicReader.ParsedSchematic parsed,
            Map<String, Integer> blockCounts
    ) {
    }

    private record PlacedVoxel(int worldX, int worldY, int worldZ, BlockData blockData) {
    }

    private record PlacedBlockEntity(int worldX, int worldY, int worldZ, String id, Map<String, Object> nbt) {
    }

    record PlacedEntity(double worldX, double worldY, double worldZ, String id, Map<String, Object> nbt) {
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

    final Plugin plugin;
    final @Nullable AetherScheduler scheduler;
    final AetherExecutors executors;
    final int chunksPerTick;
    final int pasteTimeBudgetMs;
    final Map<Path, CachedSchematic> cache;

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
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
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
                long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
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
                    long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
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
                long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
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
                    long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(bx >> 4, bz >> 4);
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
                    long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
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

    void drainPhase1Batch(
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
                scheduler.runGlobalLater(
                        () -> drainPhase1Batch(world, opts, phase1Queue, phase2Queue, totalPlaced, totalEntities,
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

    void placeVoxelSlices(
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
                scheduler.runAtLocationLater(
                        anchor,
                        () -> placeVoxelSlices(world, cx, cz, voxels, nextIdx, totalPlaced, sliceDone),
                        1L
                );
                return;
            }
        }
        sliceDone.complete(null);
    }

    void drainPhase2Batch(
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
                scheduler.runGlobalLater(
                        () -> drainPhase2Batch(world, opts, phase2Queue, totalPlaced, totalEntities,
                                affectedChunks, anchorOffset, blockCounts, pastedBounds, startNano, done),
                        1L
                );
            }
        });
    }

    static void applyChunkBiomes(World world, List<PlacedBiome> biomes) {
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

    void applyBlockEntity(World world, PlacedBlockEntity be, Map<String, String> signPlaceholders) {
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
                    ItemStack stack = SchematicBlockEntityNbtHelper.deserializeItemMap(itemMap);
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
                String entityId = SchematicBlockEntityNbtHelper.extractSpawnerEntityId(nbt);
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

    void applyTrialSpawnerConfig(TrialSpawnerConfiguration cfg, Map<?, ?> map) {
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

    static void applySkullProfile(Skull skull, Map<String, Object> nbt) {
        SchematicBlockEntityNbtHelper.applySkullProfile(skull, nbt);
    }

    static void applySignLines(
            Sign sign,
            Side side,
            @Nullable Object sideObj,
            @Nullable Map<String, Object> legacyRoot,
            Map<String, String> placeholders
    ) {
        SchematicBlockEntityNbtHelper.applySignLines(sign, side, sideObj, legacyRoot, placeholders);
    }

    static String extractPlainSignText(String raw) {
        return SchematicBlockEntityNbtHelper.extractPlainSignText(raw);
    }

    private boolean spawnParsedEntity(World world, PlacedEntity ent, int rotationDegrees) {
        return regionOps.spawnParsedEntity(world, ent, rotationDegrees);
    }

    static @Nullable Material matchMaterial(String rawId) {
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

    static @Nullable EntityType matchEntityType(String rawId) {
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
    static @Nullable Biome matchBiome(String rawId) {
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
    static @Nullable PatternType matchPatternType(String raw) {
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
    static <T extends org.bukkit.Keyed> @Nullable T matchRegistry(RegistryKey<T> registryKey, String raw) {
        NamespacedKey key = NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        return RegistryAccess.registryAccess().getRegistry(registryKey).get(key);
    }

    static @Nullable DyeColor parseDyeColor(String raw) {
        try {
            return DyeColor.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static int asInt(@Nullable Object obj, int fallback) {
        return obj instanceof Number n ? n.intValue() : fallback;
    }

    static float asFloat(@Nullable Object obj, float fallback) {
        return obj instanceof Number n ? n.floatValue() : fallback;
    }

    @Override
    public CompletableFuture<Void> clearRegion(World world, int minBlockX, int maxBlockX, int minBlockZ, int maxBlockZ, @Nullable Collection<Long> dirtyChunks) {
        return regionOps.clearRegion(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ, dirtyChunks);
    }

    @Override
    public CompletableFuture<Void> setBiome(World world, int minBlockX, int minBlockZ, int maxBlockX, int maxBlockZ, Biome biome) {
        return regionOps.setBiome(world, minBlockX, minBlockZ, maxBlockX, maxBlockZ, biome);
    }

    @Override
    public CompletableFuture<Void> captureRegion(World world, int minBlockX, int minBlockY, int minBlockZ, int maxBlockX, int maxBlockY, int maxBlockZ, Path outputFile) {
        return regionOps.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, outputFile);
    }

    @Override
    public CompletableFuture<Void> captureRegion(World world, int minBlockX, int minBlockY, int minBlockZ, int maxBlockX, int maxBlockY, int maxBlockZ, Path outputFile, SchematicCaptureOptions options) {
        return regionOps.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, outputFile, options);
    }

    @Override
    public CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
        return regionOps.readPreviewBlocks(schematicFile, maxBlocks);
    }

    @Override
    public CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
        return regionOps.analyzeBlockCounts(schematicFile);
    }

    @Override
    public void invalidateCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    CachedSchematic loadCachedSchematic(Path file) {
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

    static StructureRotation toStructureRotation(int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> StructureRotation.CLOCKWISE_90;
            case 180 -> StructureRotation.CLOCKWISE_180;
            case 270 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
    }

    static int[] rotate(int dx, int dz, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new int[]{-dz, dx};
            case 180 -> new int[]{-dx, -dz};
            case 270 -> new int[]{dz, -dx};
            default -> new int[]{dx, dz};
        };
    }

    static double[] rotateDouble(double dx, double dz, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new double[]{-dz, dx};
            case 180 -> new double[]{-dx, -dz};
            case 270 -> new double[]{dz, -dx};
            default -> new double[]{dx, dz};
        };
    }
}
