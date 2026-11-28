package com.aether.sky.world.nativeengine;

import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Folia-native {@link WorldEditEngine}:
 * <ul>
 *   <li>Reads Sponge {@code .schem} (v2/v3) files including block entities and entities with mtime-validated LRU cache.</li>
 *   <li>Buckets voxels, block entities, and entities by target chunk and dispatches each chunk via {@code world.getChunkAtAsync}
 *       so cross-region schematics execute safely on each chunk's owning Folia region thread.</li>
 *   <li>Two-pass placement (solid structural blocks first, then attachments), followed by block entities and entities.</li>
 *   <li>Rate-limited backpressure chunk clearing skipping empty chunk sections.</li>
 * </ul>
 */
public final class NativeFoliaWorldEngine implements WorldEditEngine {

    private record CachedSchematic(FileTime lastModified, SpongeSchematicReader.ParsedSchematic parsed) {
    }

    private record PlacedVoxel(int worldX, int worldY, int worldZ, BlockData blockData) {
    }

    private record PlacedBlockEntity(int worldX, int worldY, int worldZ, String id, Map<String, Object> nbt) {
    }

    private record PlacedEntity(double worldX, double worldY, double worldZ, String id, Map<String, Object> nbt) {
    }

    private record ChunkBucket(
            List<PlacedVoxel> voxels,
            List<PlacedBlockEntity> blockEntities,
            List<PlacedEntity> entities
    ) {
        ChunkBucket() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }
    }

    private final Plugin plugin;
    private final AetherExecutors executors;
    private final int chunksPerTick;
    private final Map<Path, CachedSchematic> cache;

    public NativeFoliaWorldEngine(Plugin plugin, AetherExecutors executors, int chunksPerTick, int cacheCapacity) {
        this.plugin = plugin;
        this.executors = executors;
        this.chunksPerTick = Math.max(1, chunksPerTick);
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
        return CompletableFuture.supplyAsync(() -> {
            SpongeSchematicReader.ParsedSchematic parsed = loadSchematic(schematicFile);
            Map<String, BlockData> blockDataCache = new HashMap<>();
            Map<Long, ChunkBucket> byChunk = new LinkedHashMap<>();

            for (SpongeSchematicReader.Voxel voxel : parsed.nonAirVoxels()) {
                int[] rot = rotate(voxel.dx(), voxel.dz(), options.rotationDegrees());
                int wx = originX + rot[0];
                int wy = originY + voxel.dy();
                int wz = originZ + rot[1];
                if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                    continue;
                }
                BlockData bd = blockDataCache.computeIfAbsent(voxel.blockDataString(), s -> {
                    try {
                        return Bukkit.createBlockData(s);
                    } catch (IllegalArgumentException ex) {
                        return null;
                    }
                });
                if (bd == null) {
                    continue;
                }
                long chunkKey = packChunk(wx >> 4, wz >> 4);
                byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                        .voxels().add(new PlacedVoxel(wx, wy, wz, bd));
            }

            for (SpongeSchematicReader.ParsedBlockEntity be : parsed.blockEntities()) {
                int[] rot = rotate(be.dx(), be.dz(), options.rotationDegrees());
                int wx = originX + rot[0];
                int wy = originY + be.dy();
                int wz = originZ + rot[1];
                if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                    continue;
                }
                long chunkKey = packChunk(wx >> 4, wz >> 4);
                byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                        .blockEntities().add(new PlacedBlockEntity(wx, wy, wz, be.id(), be.nbt()));
            }

            if (options.copyEntities()) {
                for (SpongeSchematicReader.ParsedEntity ent : parsed.entities()) {
                    double[] rot = rotateDouble(ent.dx(), ent.dz(), options.rotationDegrees());
                    double wx = originX + rot[0];
                    double wy = originY + ent.dy();
                    double wz = originZ + rot[1];
                    if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                        continue;
                    }
                    long chunkKey = packChunk(((int) Math.floor(wx)) >> 4, ((int) Math.floor(wz)) >> 4);
                    byChunk.computeIfAbsent(chunkKey, k -> new ChunkBucket())
                            .entities().add(new PlacedEntity(wx, wy, wz, ent.id(), ent.nbt()));
                }
            }

            return byChunk;
        }, executors.compute()).thenCompose(byChunk -> {
            AtomicInteger totalPlaced = new AtomicInteger(0);
            AtomicInteger totalEntities = new AtomicInteger(0);
            List<CompletableFuture<Void>> futures = new ArrayList<>(byChunk.size());

            for (Map.Entry<Long, ChunkBucket> entry : byChunk.entrySet()) {
                long key = entry.getKey();
                int cx = (int) (key >> 32);
                int cz = (int) key;
                ChunkBucket bucket = entry.getValue();

                CompletableFuture<Void> chunkFuture = world.getChunkAtAsync(cx, cz, true)
                        .thenAccept(chunk -> {
                            List<PlacedVoxel> attachments = new ArrayList<>();
                            for (PlacedVoxel v : bucket.voxels()) {
                                if (!v.blockData().getMaterial().isSolid()) {
                                    attachments.add(v);
                                    continue;
                                }
                                world.getBlockAt(v.worldX(), v.worldY(), v.worldZ()).setBlockData(v.blockData(), false);
                                totalPlaced.incrementAndGet();
                            }
                            for (PlacedVoxel v : attachments) {
                                world.getBlockAt(v.worldX(), v.worldY(), v.worldZ()).setBlockData(v.blockData(), false);
                                totalPlaced.incrementAndGet();
                            }
                            for (PlacedBlockEntity be : bucket.blockEntities()) {
                                applyBlockEntity(world, be);
                            }
                            for (PlacedEntity ent : bucket.entities()) {
                                if (spawnParsedEntity(world, ent)) {
                                    totalEntities.incrementAndGet();
                                }
                            }
                        });
                futures.add(chunkFuture);
            }
            return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .thenApply(v -> new PasteResult(
                            totalPlaced.get(),
                            totalEntities.get(),
                            (System.nanoTime() - startNano) / 1_000_000L
                    ));
        });
    }

    private void applyBlockEntity(World world, PlacedBlockEntity be) {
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
                    Object rawId = itemMap.get("id");
                    if (rawId == null) {
                        continue;
                    }
                    Material mat = matchMaterial(String.valueOf(rawId));
                    if (mat == null || mat == Material.AIR) {
                        continue;
                    }
                    int count = asInt(itemMap.get("count"), asInt(itemMap.get("Count"), 1));
                    int slot = asInt(itemMap.get("Slot"), -1);
                    ItemStack stack = new ItemStack(mat, Math.max(1, Math.min(mat.getMaxStackSize(), count)));
                    if (slot >= 0 && slot < inv.getSize()) {
                        inv.setItem(slot, stack);
                    } else {
                        inv.addItem(stack);
                    }
                }
            } else if (state instanceof Sign sign) {
                applySignLines(sign, Side.FRONT, nbt.get("front_text"), nbt);
                applySignLines(sign, Side.BACK, nbt.get("back_text"), null);
                sign.update(true, false);
            } else if (state instanceof CreatureSpawner spawner) {
                String entityId = extractSpawnerEntityId(nbt);
                EntityType entityType = entityId != null ? matchEntityType(entityId) : null;
                if (entityType != null) {
                    spawner.setSpawnedType(entityType);
                    spawner.update(true, false);
                }
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to apply schematic block entity '{}' at {},{},{}: {}",
                    be.id(), be.worldX(), be.worldY(), be.worldZ(), ex.getMessage());
        }
    }

    private static void applySignLines(
            Sign sign,
            Side side,
            @Nullable Object sideObj,
            @Nullable Map<String, Object> legacyRoot
    ) {
        if (sideObj instanceof Map<?, ?> sideMap && sideMap.get("messages") instanceof List<?> msgs) {
            var signSide = sign.getSide(side);
            for (int i = 0; i < Math.min(4, msgs.size()); i++) {
                String text = extractPlainSignText(String.valueOf(msgs.get(i)));
                signSide.line(i, Component.text(text));
            }
            return;
        }
        if (side == Side.FRONT && legacyRoot != null) {
            var signSide = sign.getSide(Side.FRONT);
            for (int i = 0; i < 4; i++) {
                Object raw = legacyRoot.get("Text" + (i + 1));
                if (raw != null) {
                    signSide.line(i, Component.text(extractPlainSignText(String.valueOf(raw))));
                }
            }
        }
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

    private boolean spawnParsedEntity(World world, PlacedEntity ent) {
        try {
            EntityType type = matchEntityType(ent.id());
            if (type == null || !type.isSpawnable()) {
                return false;
            }
            Location loc = new Location(world, ent.worldX(), ent.worldY(), ent.worldZ());
            Entity spawned = world.spawnEntity(loc, type);
            Map<String, Object> nbt = ent.nbt();
            if (nbt.get("CustomName") != null) {
                spawned.customName(Component.text(extractPlainSignText(String.valueOf(nbt.get("CustomName")))));
            }
            if (nbt.get("Silent") instanceof Number n && n.intValue() != 0) {
                spawned.setSilent(true);
            }
            if (nbt.get("Invulnerable") instanceof Number n && n.intValue() != 0) {
                spawned.setInvulnerable(true);
            }
            if (spawned instanceof Mob mob && nbt.get("NoAI") instanceof Number n && n.intValue() != 0) {
                mob.setAware(false);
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

    private static int asInt(@Nullable Object obj, int fallback) {
        return obj instanceof Number n ? n.intValue() : fallback;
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
        int width = maxBlockX - minBlockX + 1;
        int height = maxBlockY - minBlockY + 1;
        int length = maxBlockZ - minBlockZ + 1;
        if (width <= 0 || height <= 0 || length <= 0) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid region bounds"));
        }
        String[] capturedStates = new String[width * height * length];
        List<SpongeSchematicReader.ParsedBlockEntity> blockEntities = Collections.synchronizedList(new ArrayList<>());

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
                                        capturedStates[zBase + dx] = block.getBlockData().getAsString();
                                        if (block.getState(false) instanceof CreatureSpawner spawner && spawner.getSpawnedType() != null) {
                                            blockEntities.add(new SpongeSchematicReader.ParsedBlockEntity(
                                                    dx, dy, dz, "minecraft:mob_spawner",
                                                    Map.of("SpawnData", Map.of("entity", Map.of("id", spawner.getSpawnedType().getKey().asString())))
                                            ));
                                        }
                                    }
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
                        Map<String, Integer> palette = new LinkedHashMap<>();
                        palette.put("minecraft:air", 0);
                        ByteArrayOutputStream blockBytes = new ByteArrayOutputStream(capturedStates.length);
                        for (String state : capturedStates) {
                            String key = state != null ? state : "minecraft:air";
                            int pid = palette.computeIfAbsent(key, k -> palette.size());
                            writeVarInt(blockBytes, pid);
                        }
                        SpongeSchematicReader.writeSpongeV2(
                                targetFile, width, height, length, 0, 0, 0,
                                palette, blockBytes.toByteArray(), List.copyOf(blockEntities)
                        );
                    } catch (IOException ex) {
                        throw new RuntimeException("Failed to write captured schematic", ex);
                    }
                }, executors.compute());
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
    public void invalidateCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    private SpongeSchematicReader.ParsedSchematic loadSchematic(Path file) {
        Path norm = file.toAbsolutePath().normalize();
        try {
            FileTime mtime = Files.getLastModifiedTime(norm);
            synchronized (cache) {
                CachedSchematic cached = cache.get(norm);
                if (cached != null && cached.lastModified().equals(mtime)) {
                    return cached.parsed();
                }
            }
            SpongeSchematicReader.ParsedSchematic parsed = SpongeSchematicReader.read(norm);
            synchronized (cache) {
                cache.put(norm, new CachedSchematic(mtime, parsed));
            }
            return parsed;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to read schematic " + norm, ex);
        }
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
