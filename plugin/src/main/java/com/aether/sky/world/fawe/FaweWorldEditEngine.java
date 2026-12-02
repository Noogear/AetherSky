package com.aether.sky.world.fawe;

import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.EditSessionBuilder;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.BuiltInClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.mask.ExistingBlockMask;
import com.sk89q.worldedit.function.mask.RegionMask;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.function.pattern.Pattern;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.util.Countable;
import com.sk89q.worldedit.util.SideEffectSet;
import com.sk89q.worldedit.world.block.BlockType;
import com.sk89q.worldedit.world.block.BlockTypes;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Primary high-throughput {@link WorldEditEngine} backed by FastAsyncWorldEdit with
 * mtime-validated LRU {@link Clipboard} caching, pre-computed block counts &amp; anchor metadata,
 * island-bounds clipping, sign placeholder substitution, and Sponge v2/v3 capture.
 */
public final class FaweWorldEditEngine implements WorldEditEngine {

    /**
     * Tunes an {@link EditSession} for bulk island writes.
     *
     * <p>{@code ReorderMode.FAST} applies block changes immediately instead of queueing them for a
     * later reorder/flush pass, which both removes the extra buffering and keeps a large paste from
     * holding two copies of the change set. The default {@link SideEffectSet} keeps neighbour and
     * lighting updates predictable; island schematics are pasted wholesale, so per-block side
     * effects are wasted work here.
     *
     * <p>The session itself must run on the server thread — see {@link #runOnMain}. These settings
     * do not make an off-thread session safe.
     */
    private static void prepareSession(EditSession session) {
        session.setReorderMode(EditSession.ReorderMode.FAST);
        session.setSideEffectApplier(SideEffectSet.defaults());
    }

    private record CachedClipboard(
            FileTime lastModified,
            Clipboard clipboard,
            int @Nullable [] bedrockOffset,
            Map<String, Integer> blockCounts,
            List<int[]> signOffsets,
            int entityCount
    ) {
    }

    private final AetherExecutors executors;
    private final boolean foliaSafe;
    private final Map<Path, CachedClipboard> clipboardCache;
    private final org.bukkit.plugin.Plugin plugin;
    private final @Nullable AetherScheduler scheduler;

    public FaweWorldEditEngine(AetherExecutors executors, boolean isFolia, boolean allowFaweOnFolia,
                               int cacheCapacity, org.bukkit.plugin.Plugin plugin) {
        this.executors = executors;
        this.foliaSafe = !isFolia || allowFaweOnFolia;
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        int cap = Math.max(4, cacheCapacity);
        this.clipboardCache = new LinkedHashMap<>(cap, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Path, CachedClipboard> eldest) {
                return size() > cap;
            }
        };
    }

    /** Void-shaped variant of {@link #runOnMain(java.util.function.Supplier)}. */
    private CompletableFuture<Void> runOnMain(Runnable work) {
        return runOnMain(() -> {
            work.run();
            return null;
        });
    }

    /**
     * Runs {@code work} on the server thread (main thread on Paper, global region on Folia) and
     * completes the returned future with its outcome.
     *
     * <p>WorldEdit's {@link EditSession} is not safe to drive from an arbitrary worker: it applies
     * changes through the world's own thread. Running it on an IO/ForkJoin thread makes
     * {@code Operations.complete(...)} block indefinitely, which starves the shared pool and stalls
     * unrelated work — observed live as island creation, teleports and border updates hanging after
     * an island delete. Parsing stays off-thread; only the block mutation comes here.
     */
    private <T> CompletableFuture<T> runOnMain(java.util.function.Supplier<T> work) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                result.complete(work.get());
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        };
        if (scheduler == null || !plugin.isEnabled() || Bukkit.isPrimaryThread()) {
            task.run();
            return result;
        }
        scheduler.runGlobal(task);
        return result;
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
        SchematicPasteOptions opts = options != null ? options : SchematicPasteOptions.DEFAULT;
        // Parse (file IO + NBT) off the main thread; the paste itself must run on the server thread.
        // The second loadCachedClipboard call inside the main-thread body is an LRU cache hit, so
        // the server thread never pays for parsing.
        return CompletableFuture.supplyAsync(() -> loadCachedClipboard(schematicFile), executors.io())
                .thenCompose(preloaded -> runOnMain(() -> {
            long start = System.nanoTime();
            CachedClipboard cached = loadCachedClipboard(schematicFile);
            Clipboard clipboard = cached.clipboard();
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            int placed;
            Set<Long> affectedChunks = computeAffectedChunks(clipboard, originX, originZ, opts);
            PasteResult.PasteBounds pastedBounds = computePasteBounds(clipboard, world, originX, originY, originZ, opts);
            int[] anchorOffset = resolveRotatedAnchor(cached.bedrockOffset(), world, originX, originY, originZ, opts);

            EditSessionBuilder builder = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true);
            CuboidRegion clipRegion = null;
            if (opts.bounds() != null) {
                var b = opts.bounds();
                int clipMinY = Math.max(world.getMinHeight(), b.minBlockY());
                int clipMaxY = Math.min(world.getMaxHeight() - 1, b.maxBlockY());
                if (clipMinY <= clipMaxY && b.minBlockX() <= b.maxBlockX() && b.minBlockZ() <= b.maxBlockZ()) {
                    clipRegion = new CuboidRegion(
                            weWorld,
                            BlockVector3.at(b.minBlockX(), clipMinY, b.minBlockZ()),
                            BlockVector3.at(b.maxBlockX(), clipMaxY, b.maxBlockZ())
                    );
                    builder.allowedRegions(new Region[]{clipRegion});
                }
            }

            try (EditSession session = builder.build()) {
                prepareSession(session);
                if (clipRegion != null) {
                    session.setMask(new RegionMask(clipRegion));
                }
                ClipboardHolder holder = new ClipboardHolder(clipboard);
                if (opts.rotationDegrees() != 0) {
                    holder.setTransform(new AffineTransform().rotateY(opts.rotationDegrees()));
                }
                Operation op = holder.createPaste(session)
                        .to(BlockVector3.at(originX, originY, originZ))
                        .ignoreAirBlocks(opts.ignoreAir())
                        .copyEntities(opts.copyEntities())
                        .copyBiomes(opts.copyBiomes())
                        .build();
                Operations.complete(op);
                placed = session.getBlockChangeCount();
            } catch (WorldEditException ex) {
                throw new RuntimeException("FAWE paste failed for " + schematicFile.getFileName(), ex);
            }
            int entities = opts.copyEntities() ? cached.entityCount() : 0;
            return new PasteContext(
                    cached, placed, entities, start, affectedChunks, anchorOffset, pastedBounds
            );
                })).thenCompose(ctx -> {
            if (opts.signPlaceholders().isEmpty() || ctx.cached().signOffsets().isEmpty()) {
                long ms = (System.nanoTime() - ctx.startNano()) / 1_000_000L;
                return CompletableFuture.completedFuture(new PasteResult(
                        ctx.placed(), ctx.entities(), ms, ctx.affectedChunks(), ctx.anchorOffset(),
                        ctx.cached().blockCounts(), ctx.pastedBounds()
                ));
            }
            return applySignPlaceholdersAsync(world, originX, originY, originZ, opts, ctx.cached().signOffsets())
                    .thenApply(v -> {
                        long ms = (System.nanoTime() - ctx.startNano()) / 1_000_000L;
                        return new PasteResult(
                                ctx.placed(), ctx.entities(), ms, ctx.affectedChunks(), ctx.anchorOffset(),
                                ctx.cached().blockCounts(), ctx.pastedBounds()
                        );
                    });
        });
    }

    private record PasteContext(
            CachedClipboard cached,
            int placed,
            int entities,
            long startNano,
            Set<Long> affectedChunks,
            int @Nullable [] anchorOffset,
            @Nullable PasteResult.PasteBounds pastedBounds
    ) {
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
        return runOnMain(() -> {
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            int minY = world.getMinHeight();
            int maxY = world.getMaxHeight() - 1;
            Pattern air = BlockTypes.AIR.getDefaultState();
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .build()) {
                prepareSession(session);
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
        });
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
        return runOnMain(() -> {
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
        });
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
        return CompletableFuture.runAsync(() -> {
            com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
            BlockVector3 minPt = BlockVector3.at(minBlockX, minBlockY, minBlockZ);
            BlockVector3 maxPt = BlockVector3.at(maxBlockX, maxBlockY, maxBlockZ);
            CuboidRegion region = new CuboidRegion(weWorld, minPt, maxPt);
            BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
            clipboard.setOrigin(BlockVector3.at(
                    minBlockX - opts.offsetX(),
                    minBlockY - opts.offsetY(),
                    minBlockZ - opts.offsetZ()
            ));

            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .build()) {
                ForwardExtentCopy copy = new ForwardExtentCopy(session, region, clipboard, minPt);
                copy.setCopyingEntities(opts.captureEntities());
                copy.setCopyingBiomes(opts.captureBiomes());
                if (!opts.saveAir()) {
                    copy.setSourceMask(new ExistingBlockMask(session));
                }
                Operations.complete(copy);
            } catch (WorldEditException ex) {
                throw new RuntimeException("FAWE capture failed for " + targetFile.getFileName(), ex);
            }

            Clipboard outputClipboard = clipboard;
            if (!opts.saveAir()) {
                int tMinX = Integer.MAX_VALUE, tMinY = Integer.MAX_VALUE, tMinZ = Integer.MAX_VALUE;
                int tMaxX = Integer.MIN_VALUE, tMaxY = Integer.MIN_VALUE, tMaxZ = Integer.MIN_VALUE;
                for (BlockVector3 pt : clipboard.getRegion()) {
                    if (!clipboard.getBlock(pt).getBlockType().getMaterial().isAir()) {
                        tMinX = Math.min(tMinX, pt.x());
                        tMinY = Math.min(tMinY, pt.y());
                        tMinZ = Math.min(tMinZ, pt.z());
                        tMaxX = Math.max(tMaxX, pt.x());
                        tMaxY = Math.max(tMaxY, pt.y());
                        tMaxZ = Math.max(tMaxZ, pt.z());
                    }
                }
                if (tMaxX >= tMinX && tMaxY >= tMinY && tMaxZ >= tMinZ) {
                    BlockVector3 tMin = BlockVector3.at(tMinX, tMinY, tMinZ);
                    BlockVector3 tMax = BlockVector3.at(tMaxX, tMaxY, tMaxZ);
                    if (!tMin.equals(clipboard.getMinimumPoint()) || !tMax.equals(clipboard.getMaximumPoint())) {
                        CuboidRegion trimmedRegion = new CuboidRegion(weWorld, tMin, tMax);
                        BlockArrayClipboard trimmed = new BlockArrayClipboard(trimmedRegion);
                        trimmed.setOrigin(clipboard.getOrigin());
                        try {
                            ForwardExtentCopy trimCopy = new ForwardExtentCopy(clipboard, trimmedRegion, trimmed, tMin);
                            trimCopy.setCopyingEntities(opts.captureEntities());
                            trimCopy.setCopyingBiomes(opts.captureBiomes());
                            trimCopy.setSourceMask(new ExistingBlockMask(clipboard));
                            Operations.complete(trimCopy);
                            outputClipboard = trimmed;
                        } catch (WorldEditException ex) {
                            throw new RuntimeException("FAWE trim failed for " + targetFile.getFileName(), ex);
                        }
                    }
                }
            }

            try {
                if (targetFile.getParent() != null) {
                    Files.createDirectories(targetFile.getParent());
                }
                ClipboardFormat format = BuiltInClipboardFormat.SPONGE_V3_SCHEMATIC;
                try (OutputStream out = Files.newOutputStream(targetFile);
                     ClipboardWriter writer = format.getWriter(out)) {
                    writer.write(outputClipboard);
                }
            } catch (IOException ex) {
                throw new RuntimeException("Failed to write FAWE schematic " + targetFile, ex);
            }
        }, executors.io());
    }

    @Override
    public CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
        return CompletableFuture.supplyAsync(() -> {
            Clipboard clipboard = loadCachedClipboard(schematicFile).clipboard();
            BlockVector3 origin = clipboard.getOrigin();
            int limit = Math.max(1, maxBlocks);
            List<PreviewBlock> out = new ArrayList<>(Math.min(limit, 4096));
            for (BlockVector3 pt : clipboard.getRegion()) {
                if (out.size() >= limit) {
                    break;
                }
                var state = clipboard.getBlock(pt);
                if (state.getBlockType().getMaterial().isAir()) {
                    continue;
                }
                out.add(new PreviewBlock(
                        pt.x() - origin.x(),
                        pt.y() - origin.y(),
                        pt.z() - origin.z(),
                        state.getAsString()
                ));
            }
            return Collections.unmodifiableList(out);
        }, executors.io());
    }

    @Override
    public CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
        return CompletableFuture.supplyAsync(() -> loadCachedClipboard(schematicFile).blockCounts(), executors.io());
    }

    @Override
    public void invalidateCache() {
        synchronized (clipboardCache) {
            clipboardCache.clear();
        }
    }

    private CompletableFuture<Void> applySignPlaceholdersAsync(
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions opts,
            List<int[]> signOffsets
    ) {
        Map<Long, List<int[]>> byChunk = new LinkedHashMap<>();
        for (int[] off : signOffsets) {
            int[] rot = rotateXZ(off[0], off[2], opts.rotationDegrees());
            int wx = originX + rot[0];
            int wy = originY + off[1];
            int wz = originZ + rot[1];
            if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
                continue;
            }
            if (opts.bounds() != null && !opts.bounds().contains(wx, wy, wz)) {
                continue;
            }
            long key = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
            byChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(new int[]{wx, wy, wz});
        }
        if (byChunk.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>(byChunk.size());
        for (Map.Entry<Long, List<int[]>> e : byChunk.entrySet()) {
            long key = e.getKey();
            int cx = com.aether.runtime.spatial.BlockPos.unpackChunkX(key);
            int cz = com.aether.runtime.spatial.BlockPos.unpackChunkZ(key);
            List<int[]> coords = e.getValue();
            futures.add(world.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                if (chunk == null) {
                    return;
                }
                for (int[] c : coords) {
                    if (world.getBlockAt(c[0], c[1], c[2]).getState() instanceof Sign sign) {
                        replaceSignSide(sign.getSide(Side.FRONT), opts.signPlaceholders());
                        replaceSignSide(sign.getSide(Side.BACK), opts.signPlaceholders());
                        sign.update(true, false);
                    }
                }
            }));
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    private static void replaceSignSide(SignSide side, Map<String, String> placeholders) {
        for (int i = 0; i < 4; i++) {
            Component line = side.line(i);
            Component updated = line;
            for (Map.Entry<String, String> p : placeholders.entrySet()) {
                updated = updated.replaceText(b -> b.matchLiteral(p.getKey()).replacement(p.getValue()));
            }
            if (!updated.equals(line)) {
                side.line(i, updated);
            }
        }
    }

    private static int @Nullable [] resolveRotatedAnchor(
            int @Nullable [] rawBedrock,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions opts
    ) {
        if (rawBedrock == null) {
            return null;
        }
        int[] rot = rotateXZ(rawBedrock[0], rawBedrock[2], opts.rotationDegrees());
        int wx = originX + rot[0];
        int wy = originY + rawBedrock[1];
        int wz = originZ + rot[1];
        if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) {
            return null;
        }
        if (opts.bounds() != null && !opts.bounds().contains(wx, wy, wz)) {
            return null;
        }
        return new int[]{rot[0], rawBedrock[1], rot[1]};
    }

    private static @Nullable PasteResult.PasteBounds computePasteBounds(
            Clipboard clipboard,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions opts
    ) {
        BlockVector3 min = clipboard.getMinimumPoint();
        BlockVector3 max = clipboard.getMaximumPoint();
        BlockVector3 clipOrigin = clipboard.getOrigin();
        int dx0 = min.x() - clipOrigin.x();
        int dx1 = max.x() - clipOrigin.x();
        int dz0 = min.z() - clipOrigin.z();
        int dz1 = max.z() - clipOrigin.z();

        int[] c1 = rotateXZ(dx0, dz0, opts.rotationDegrees());
        int[] c2 = rotateXZ(dx1, dz0, opts.rotationDegrees());
        int[] c3 = rotateXZ(dx0, dz1, opts.rotationDegrees());
        int[] c4 = rotateXZ(dx1, dz1, opts.rotationDegrees());

        int wxMin = originX + Math.min(Math.min(c1[0], c2[0]), Math.min(c3[0], c4[0]));
        int wxMax = originX + Math.max(Math.max(c1[0], c2[0]), Math.max(c3[0], c4[0]));
        int wzMin = originZ + Math.min(Math.min(c1[1], c2[1]), Math.min(c3[1], c4[1]));
        int wzMax = originZ + Math.max(Math.max(c1[1], c2[1]), Math.max(c3[1], c4[1]));
        int wyMin = Math.max(world.getMinHeight(), originY + (min.y() - clipOrigin.y()));
        int wyMax = Math.min(world.getMaxHeight() - 1, originY + (max.y() - clipOrigin.y()));

        if (opts.bounds() != null) {
            wxMin = Math.max(wxMin, opts.bounds().minBlockX());
            wxMax = Math.min(wxMax, opts.bounds().maxBlockX());
            wyMin = Math.max(wyMin, opts.bounds().minBlockY());
            wyMax = Math.min(wyMax, opts.bounds().maxBlockY());
            wzMin = Math.max(wzMin, opts.bounds().minBlockZ());
            wzMax = Math.min(wzMax, opts.bounds().maxBlockZ());
        }
        if (wxMin > wxMax || wyMin > wyMax || wzMin > wzMax) {
            return null;
        }
        return new PasteResult.PasteBounds(wxMin, wyMin, wzMin, wxMax, wyMax, wzMax);
    }

    private static Set<Long> computeAffectedChunks(
            Clipboard clipboard,
            int originX,
            int originZ,
            SchematicPasteOptions opts
    ) {
        BlockVector3 min = clipboard.getMinimumPoint();
        BlockVector3 max = clipboard.getMaximumPoint();
        BlockVector3 clipOrigin = clipboard.getOrigin();
        int dx0 = min.x() - clipOrigin.x();
        int dx1 = max.x() - clipOrigin.x();
        int dz0 = min.z() - clipOrigin.z();
        int dz1 = max.z() - clipOrigin.z();

        int[] c1 = rotateXZ(dx0, dz0, opts.rotationDegrees());
        int[] c2 = rotateXZ(dx1, dz0, opts.rotationDegrees());
        int[] c3 = rotateXZ(dx0, dz1, opts.rotationDegrees());
        int[] c4 = rotateXZ(dx1, dz1, opts.rotationDegrees());

        int wxMin = originX + Math.min(Math.min(c1[0], c2[0]), Math.min(c3[0], c4[0]));
        int wxMax = originX + Math.max(Math.max(c1[0], c2[0]), Math.max(c3[0], c4[0]));
        int wzMin = originZ + Math.min(Math.min(c1[1], c2[1]), Math.min(c3[1], c4[1]));
        int wzMax = originZ + Math.max(Math.max(c1[1], c2[1]), Math.max(c3[1], c4[1]));

        if (opts.bounds() != null) {
            wxMin = Math.max(wxMin, opts.bounds().minBlockX());
            wxMax = Math.min(wxMax, opts.bounds().maxBlockX());
            wzMin = Math.max(wzMin, opts.bounds().minBlockZ());
            wzMax = Math.min(wzMax, opts.bounds().maxBlockZ());
        }
        if (wxMin > wxMax || wzMin > wzMax) {
            return Set.of();
        }
        Set<Long> chunks = new LinkedHashSet<>();
        for (int cx = wxMin >> 4; cx <= wxMax >> 4; cx++) {
            for (int cz = wzMin >> 4; cz <= wzMax >> 4; cz++) {
                chunks.add(com.aether.runtime.spatial.BlockPos.packChunkKey(cx, cz));
            }
        }
        return Collections.unmodifiableSet(chunks);
    }

    private static int[] rotateXZ(int dx, int dz, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new int[]{-dz, dx};
            case 180 -> new int[]{-dx, -dz};
            case 270 -> new int[]{dz, -dx};
            default -> new int[]{dx, dz};
        };
    }

    private CachedClipboard loadCachedClipboard(Path path) {
        Path norm = path.toAbsolutePath().normalize();
        try {
            FileTime mtime = Files.getLastModifiedTime(norm);
            synchronized (clipboardCache) {
                CachedClipboard cached = clipboardCache.get(norm);
                if (cached != null && cached.lastModified().equals(mtime)) {
                    return cached;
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

            Map<String, Integer> counts = new LinkedHashMap<>();
            for (Countable<BlockType> entry : clipboard.getBlockDistribution(clipboard.getRegion())) {
                BlockType type = entry.getID();
                if (type != null && !type.getMaterial().isAir() && entry.getAmount() > 0) {
                    counts.merge(type.id(), entry.getAmount(), Integer::sum);
                }
            }

            BlockVector3 origin = clipboard.getOrigin();
            int[] bedrockOffset = null;
            List<int[]> signOffsets = new ArrayList<>();
            for (BlockVector3 pt : clipboard.getRegion()) {
                BlockType type = clipboard.getBlock(pt).getBlockType();
                if (type.getMaterial().isAir()) {
                    continue;
                }
                String id = type.id();
                if (bedrockOffset == null && BlockTypes.BEDROCK.equals(type)) {
                    bedrockOffset = new int[]{pt.x() - origin.x(), pt.y() - origin.y(), pt.z() - origin.z()};
                } else if (id.endsWith("_sign")) {
                    signOffsets.add(new int[]{pt.x() - origin.x(), pt.y() - origin.y(), pt.z() - origin.z()});
                }
            }

            int entityCount = clipboard.getEntities().size();
            CachedClipboard built = new CachedClipboard(
                    mtime,
                    clipboard,
                    bedrockOffset,
                    Collections.unmodifiableMap(counts),
                    Collections.unmodifiableList(signOffsets),
                    entityCount
            );
            synchronized (clipboardCache) {
                clipboardCache.put(norm, built);
            }
            return built;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to load schematic " + norm, ex);
        }
    }
}
