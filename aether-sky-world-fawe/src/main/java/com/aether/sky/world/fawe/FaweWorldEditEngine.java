package com.aether.sky.world.fawe;

import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.function.pattern.Pattern;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.world.block.BlockTypes;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Primary high-throughput {@link WorldEditEngine} backed by FastAsyncWorldEdit with
 * mtime-validated LRU {@link Clipboard} caching.
 */
public final class FaweWorldEditEngine implements WorldEditEngine {

    private record CachedClipboard(FileTime lastModified, Clipboard clipboard) {
    }

    private final AetherExecutors executors;
    private final boolean foliaSafe;
    private final Map<Path, CachedClipboard> clipboardCache;

    public FaweWorldEditEngine(AetherExecutors executors, boolean isFolia, boolean allowFaweOnFolia, int cacheCapacity) {
        this.executors = executors;
        this.foliaSafe = !isFolia || allowFaweOnFolia;
        int cap = Math.max(4, cacheCapacity);
        this.clipboardCache = new LinkedHashMap<>(cap, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Path, CachedClipboard> eldest) {
                return size() > cap;
            }
        };
    }

    @Override
    public String engineId() {
        return "fawe";
    }

    @Override
    public boolean isFoliaSafe() {
        return foliaSafe;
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
        return CompletableFuture.supplyAsync(() -> {
            long start = System.nanoTime();
            Clipboard clipboard = loadClipboard(schematicFile);
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            int placed;
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .build()) {
                ClipboardHolder holder = new ClipboardHolder(clipboard);
                if (options.rotationDegrees() != 0) {
                    holder.setTransform(new AffineTransform().rotateY(options.rotationDegrees()));
                }
                Operation op = holder.createPaste(session)
                        .to(BlockVector3.at(originX, originY, originZ))
                        .ignoreAirBlocks(options.ignoreAir())
                        .copyEntities(options.copyEntities())
                        .copyBiomes(options.copyBiomes())
                        .build();
                Operations.complete(op);
                placed = session.getBlockChangeCount();
            } catch (WorldEditException ex) {
                throw new RuntimeException("FAWE paste failed for " + schematicFile.getFileName(), ex);
            }
            long ms = (System.nanoTime() - start) / 1_000_000L;
            return new PasteResult(placed, 0, ms);
        }, executors.io());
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
        return CompletableFuture.runAsync(() -> {
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            int minY = world.getMinHeight();
            int maxY = world.getMaxHeight() - 1;
            Pattern air = BlockTypes.AIR.getDefaultState();
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .build()) {
                if (dirtyChunks != null && !dirtyChunks.isEmpty()) {
                    for (long packed : dirtyChunks) {
                        int cx = (int) (packed >> 32);
                        int cz = (int) packed;
                        int bx0 = Math.max(minBlockX, cx << 4);
                        int bz0 = Math.max(minBlockZ, cz << 4);
                        int bx1 = Math.min(maxBlockX, (cx << 4) + 15);
                        int bz1 = Math.min(maxBlockZ, (cz << 4) + 15);
                        if (bx0 <= bx1 && bz0 <= bz1) {
                            CuboidRegion region = new CuboidRegion(
                                    weWorld,
                                    BlockVector3.at(bx0, minY, bz0),
                                    BlockVector3.at(bx1, maxY, bz1)
                            );
                            session.setBlocks((Region) region, air);
                        }
                    }
                } else {
                    CuboidRegion region = new CuboidRegion(
                            weWorld,
                            BlockVector3.at(minBlockX, minY, minBlockZ),
                            BlockVector3.at(maxBlockX, maxY, maxBlockZ)
                    );
                    session.setBlocks((Region) region, air);
                }
            }
        }, executors.io());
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
        return CompletableFuture.runAsync(() -> {
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            var weBiome = BukkitAdapter.adapt(biome);
            CuboidRegion region = new CuboidRegion(
                    weWorld,
                    BlockVector3.at(minBlockX, world.getMinHeight(), minBlockZ),
                    BlockVector3.at(maxBlockX, world.getMaxHeight() - 1, maxBlockZ)
            );
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .build()) {
                for (BlockVector3 pt : region) {
                    if ((pt.x() & 3) == 0 && (pt.y() & 3) == 0 && (pt.z() & 3) == 0) {
                        session.setBiome(pt, weBiome);
                    }
                }
            }
        }, executors.io());
    }

    @Override
    public void invalidateCache() {
        synchronized (clipboardCache) {
            clipboardCache.clear();
        }
    }

    private Clipboard loadClipboard(Path path) {
        Path norm = path.toAbsolutePath().normalize();
        try {
            FileTime mtime = Files.getLastModifiedTime(norm);
            synchronized (clipboardCache) {
                CachedClipboard cached = clipboardCache.get(norm);
                if (cached != null && cached.lastModified().equals(mtime)) {
                    return cached.clipboard();
                }
            }
            ClipboardFormat format = ClipboardFormats.findByFile(norm.toFile());
            if (format == null) {
                throw new IllegalArgumentException("Unsupported schematic format: " + norm.getFileName());
            }
            Clipboard clipboard;
            try (InputStream in = Files.newInputStream(norm);
                 ClipboardReader reader = format.getReader(in)) {
                clipboard = reader.read();
            }
            synchronized (clipboardCache) {
                clipboardCache.put(norm, new CachedClipboard(mtime, clipboard));
            }
            return clipboard;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to load schematic " + norm, ex);
        }
    }
}
