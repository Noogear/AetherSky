package com.aether.sky.core.blueprint;

import com.aether.config.paper.MessageBundle;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.blueprint.SchematicParser;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.config.CoreConfig;
import io.papermc.paper.math.Position;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Core {@link BlueprintService} managing per-GameMode {@link BlueprintBundle}s, schematic files,
 * custom {@link SchematicParser} extensions, and Folia-native blueprint previews (3D BlockDisplay
 * holographic sandbox when PacketEvents is active, or chunk-bucketed client block changes).
 */
public final class BlueprintServiceImpl implements BlueprintService, Listener {

    private static final String PREVIEW_OVERLAY_KEY = "blueprint_preview";

    private record Coord(int x, int y, int z) {
    }

    private static final class PreviewSession {
        final UUID playerId;
        final boolean hologramMode;
        final String worldName;
        final @Nullable Map<Long, Map<Position, BlockData>> originalChunks;
        @Nullable ScheduledTask expiryTask;

        PreviewSession(
                UUID playerId,
                boolean hologramMode,
                String worldName,
                @Nullable Map<Long, Map<Position, BlockData>> originalChunks
        ) {
            this.playerId = playerId;
            this.hologramMode = hologramMode;
            this.worldName = worldName;
            this.originalChunks = originalChunks;
        }
    }

    private final Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final Path coreSchematicsDir;
    private final AddonManager addonManager;
    private final Supplier<WorldEditEngine> engineSupplier;
    private final Supplier<CoreConfig.BlueprintSection> blueprintConfig;
    private final @Nullable MessageBundle messages;
    private final @Nullable VisualService visualService;

    private final Map<String, Map<String, BlueprintBundle>> bundlesByGameMode = new ConcurrentHashMap<>();
    private final List<SchematicParser> customParsers = new CopyOnWriteArrayList<>();
    private final Map<UUID, PreviewSession> activePreviews = new ConcurrentHashMap<>();

    public BlueprintServiceImpl(
            Plugin plugin,
            Path dataDir,
            AddonManager addonManager,
            Supplier<WorldEditEngine> engineSupplier,
            Supplier<CoreConfig.BlueprintSection> blueprintConfig,
            @Nullable MessageBundle messages
    ) {
        this(plugin, dataDir, addonManager, engineSupplier, blueprintConfig, messages, null);
    }

    public BlueprintServiceImpl(
            Plugin plugin,
            Path dataDir,
            AddonManager addonManager,
            Supplier<WorldEditEngine> engineSupplier,
            Supplier<CoreConfig.BlueprintSection> blueprintConfig,
            @Nullable MessageBundle messages,
            @Nullable VisualService visualService
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.coreSchematicsDir = dataDir.resolve("schematics");
        this.addonManager = addonManager;
        this.engineSupplier = engineSupplier;
        this.blueprintConfig = blueprintConfig;
        this.messages = messages;
        this.visualService = visualService;
    }

    public Path coreSchematicsDir() {
        return coreSchematicsDir;
    }

    public void syncFromAddons() {
        for (GameModeAddon gm : addonManager.gameModes()) {
            Map<String, BlueprintBundle> map = new LinkedHashMap<>(gm.blueprintBundles());
            bundlesByGameMode.put(gm.gameModeId().toLowerCase(Locale.ROOT), new ConcurrentHashMap<>(map));
        }
    }

    @Override
    public Collection<BlueprintBundle> listBundles(String gameModeId) {
        Map<String, BlueprintBundle> map = bundlesByGameMode.get(gameModeId.toLowerCase(Locale.ROOT));
        if (map == null || map.isEmpty()) {
            return addonManager.getGameMode(gameModeId)
                    .map(gm -> gm.blueprintBundles().values())
                    .orElse(List.of());
        }
        List<BlueprintBundle> out = new ArrayList<>(map.values());
        out.sort(Comparator.comparingInt(BlueprintBundle::slot).thenComparing(BlueprintBundle::id));
        return Collections.unmodifiableList(out);
    }

    @Override
    public Optional<BlueprintBundle> getBundle(String gameModeId, String bundleId) {
        String key = (bundleId == null || bundleId.isBlank()) ? "default" : bundleId.trim();
        Map<String, BlueprintBundle> map = bundlesByGameMode.get(gameModeId.toLowerCase(Locale.ROOT));
        if (map != null) {
            BlueprintBundle found = map.get(key);
            if (found != null) {
                return Optional.of(found);
            }
        }
        return addonManager.getGameMode(gameModeId).flatMap(gm -> gm.blueprintBundle(key));
    }

    @Override
    public void registerBundle(String gameModeId, BlueprintBundle bundle) {
        bundlesByGameMode.computeIfAbsent(gameModeId.toLowerCase(Locale.ROOT), k -> new ConcurrentHashMap<>())
                .put(bundle.id(), bundle);
    }

    @Override
    public void unregisterBundle(String gameModeId, String bundleId) {
        Map<String, BlueprintBundle> map = bundlesByGameMode.get(gameModeId.toLowerCase(Locale.ROOT));
        if (map != null) {
            map.remove(bundleId);
        }
    }

    @Override
    public CompletableFuture<Integer> reloadBundles() {
        syncFromAddons();
        int count = 0;
        for (Map<String, BlueprintBundle> m : bundlesByGameMode.values()) {
            count += m.size();
        }
        return CompletableFuture.completedFuture(count);
    }

    @Override
    public List<Path> listSchematicFiles(@Nullable String gameModeId) {
        List<Path> dirs = candidateDirectories(gameModeId);
        List<Path> out = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile)
                        .filter(p -> {
                            String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                            return n.endsWith(".schem") || n.endsWith(".schematic") || customParsers.stream().anyMatch(cp -> cp.supports(p));
                        })
                        .sorted()
                        .forEach(out::add);
            } catch (IOException ignored) {
            }
        }
        return Collections.unmodifiableList(out);
    }

    @Override
    public Optional<Path> resolveSchematicFile(@Nullable String gameModeId, String nameOrFile) {
        if (nameOrFile == null || nameOrFile.isBlank()) {
            return Optional.empty();
        }
        String raw = sanitizeFileName(nameOrFile);
        List<String> candidates = raw.contains(".") ? List.of(raw) : List.of(raw + ".schem", raw);
        for (Path dir : candidateDirectories(gameModeId)) {
            for (String cand : candidates) {
                Path base = dir.toAbsolutePath().normalize();
                Path p = base.resolve(cand).normalize();
                if (p.startsWith(base) && !p.equals(base) && Files.isRegularFile(p)) {
                    return Optional.of(p);
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean deleteSchematicFile(@Nullable String gameModeId, String name) {
        Optional<Path> resolved = resolveSchematicFile(gameModeId, name);
        if (resolved.isEmpty()) {
            return false;
        }
        try {
            boolean deleted = Files.deleteIfExists(resolved.get());
            if (deleted) {
                engineSupplier.get().invalidateCache();
            }
            return deleted;
        } catch (IOException ex) {
            return false;
        }
    }

    @Override
    public boolean renameSchematicFile(@Nullable String gameModeId, String oldName, String newName) {
        Optional<Path> resolved = resolveSchematicFile(gameModeId, oldName);
        if (resolved.isEmpty() || newName == null || newName.isBlank()) {
            return false;
        }
        Path src = resolved.get();
        String targetName = sanitizeFileName(newName);
        if (!targetName.contains(".")) {
            String srcName = src.getFileName().toString();
            int dot = srcName.lastIndexOf('.');
            if (dot > 0) {
                targetName = targetName + srcName.substring(dot);
            }
        }
        Path dst = src.getParent().resolve(targetName).normalize();
        if (!dst.getParent().equals(src.getParent()) || Files.exists(dst)) {
            return false;
        }
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
            engineSupplier.get().invalidateCache();
            return true;
        } catch (IOException ex) {
            try {
                Files.move(src, dst);
                engineSupplier.get().invalidateCache();
                return true;
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    @Override
    public void registerParser(SchematicParser parser) {
        customParsers.add(parser);
    }

    @Override
    public List<SchematicParser> parsers() {
        return Collections.unmodifiableList(customParsers);
    }

    /**
     * Pastes via the first matching custom {@link SchematicParser}, falling back to {@link WorldEditEngine}.
     */
    public CompletableFuture<PasteResult> pasteUsingParsersOrEngine(
            Path schematicFile,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    ) {
        for (SchematicParser parser : customParsers) {
            if (parser.supports(schematicFile)) {
                return parser.paste(schematicFile, world, originX, originY, originZ, options);
            }
        }
        return engineSupplier.get().paste(schematicFile, world, originX, originY, originZ, options);
    }

    public boolean hasCustomParser(Path schematicFile) {
        for (SchematicParser parser : customParsers) {
            if (parser.supports(schematicFile)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public CompletableFuture<Boolean> startPreview(Player player, GameModeAddon gameMode, BlueprintBundle bundle) {
        return startPreviewDetailed(player, gameMode, bundle).thenApply(PreviewResult::isStarted);
    }

    @Override
    public CompletableFuture<PreviewResult> startPreviewDetailed(Player player, GameModeAddon gameMode, BlueprintBundle bundle) {
        CoreConfig.BlueprintSection cfg = blueprintConfig.get();
        if (!cfg.previewEnabled() || !bundle.previewEnabled() || !gameMode.supportsBlueprints()) {
            return CompletableFuture.completedFuture(PreviewResult.DISABLED);
        }
        if (bundle.requirePermission()
                && !player.hasPermission("aethersky.admin.bypass")
                && !player.hasPermission("aethersky.admin")
                && !player.hasPermission(bundle.effectivePermission(gameMode.gameModeId()))) {
            return CompletableFuture.completedFuture(PreviewResult.NO_PERMISSION);
        }
        Path schem = gameMode.resolveSchematic(bundle.id(), World.Environment.NORMAL);
        if (schem == null || !Files.isRegularFile(schem)) {
            return CompletableFuture.completedFuture(PreviewResult.SCHEMATIC_MISSING);
        }
        stopPreview(player);

        return engineSupplier.get().readPreviewBlocks(schem, cfg.previewMaxBlocks())
                .handle((blocks, err) -> {
                    if (err != null) {
                        if (plugin.getComponentLogger() != null) {
                            plugin.getComponentLogger().warn("Failed to read preview blocks for '{}': {}", bundle.id(), err.getMessage());
                        }
                        return CompletableFuture.completedFuture(PreviewResult.ERROR);
                    }
                    if (!player.isOnline()) {
                        return CompletableFuture.completedFuture(PreviewResult.PLAYER_UNAVAILABLE);
                    }
                    if (blocks == null || blocks.isEmpty()) {
                        return CompletableFuture.completedFuture(PreviewResult.EMPTY_SCHEMATIC);
                    }
                    if (cfg.previewUseHologramModel()
                            && visualService != null
                            && visualService.overlays().isAvailable()) {
                        return startHologramModelPreview(player, bundle, cfg, blocks);
                    }
                    return startInPlacePreview(player, bundle, cfg, blocks);
                })
                .thenCompose(Function.identity());
    }

    private CompletableFuture<PreviewResult> startHologramModelPreview(
            Player player,
            BlueprintBundle bundle,
            CoreConfig.BlueprintSection cfg,
            List<WorldEditEngine.PreviewBlock> rawBlocks
    ) {
        List<WorldEditEngine.PreviewBlock> surface = cullSurfaceBlocks(rawBlocks, cfg.previewMaxModelBlocks());
        if (surface.isEmpty()) {
            return CompletableFuture.completedFuture(PreviewResult.EMPTY_SCHEMATIC);
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (WorldEditEngine.PreviewBlock pb : surface) {
            minX = Math.min(minX, pb.dx());
            minY = Math.min(minY, pb.dy());
            minZ = Math.min(minZ, pb.dz());
            maxX = Math.max(maxX, pb.dx());
            maxY = Math.max(maxY, pb.dy());
            maxZ = Math.max(maxZ, pb.dz());
        }
        double cx = (minX + maxX) / 2.0;
        double cz = (minZ + maxZ) / 2.0;
        double maxSpan = Math.max(1.0, Math.max(maxX - minX + 1, Math.max(maxY - minY + 1, maxZ - minZ + 1)));
        float scale = (float) Math.clamp(cfg.previewModelTargetSize() / maxSpan, 0.08, 1.0);

        List<DisplayOverlayService.DisplayBlock> modelBlocks = new ArrayList<>(surface.size());
        for (WorldEditEngine.PreviewBlock pb : surface) {
            modelBlocks.add(new DisplayOverlayService.DisplayBlock(
                    pb.dx() - cx,
                    pb.dy() - minY,
                    pb.dz() - cz,
                    pb.blockData()
            ));
        }

        CompletableFuture<PreviewResult> result = new CompletableFuture<>();
        scheduler.runForEntity(player, () -> {
            if (!player.isOnline()) {
                result.complete(PreviewResult.PLAYER_UNAVAILABLE);
                return;
            }
            Location eye = player.getEyeLocation();
            Vector horiz = eye.getDirection().clone().setY(0);
            if (horiz.lengthSquared() < 1.0E-4) {
                horiz = new Vector(0, 0, 1);
            } else {
                horiz.normalize();
            }
            Location anchor = player.getLocation().clone().add(horiz.multiply(4.5));
            anchor.setY(player.getLocation().getY() + 0.6);

            long durationTicks = Math.max(20L, cfg.previewDurationSeconds() * 20L);
            visualService.overlays().showMiniModel(
                    player,
                    PREVIEW_OVERLAY_KEY,
                    anchor,
                    modelBlocks,
                    scale,
                    cfg.previewModelRotate(),
                    durationTicks
            );
            PreviewSession session = new PreviewSession(
                    player.getUniqueId(),
                    true,
                    player.getWorld().getName(),
                    null
            );
            activePreviews.put(player.getUniqueId(), session);
            schedulePreviewExpiry(player, session, bundle, cfg);
            result.complete(PreviewResult.STARTED);
        }, () -> result.complete(PreviewResult.PLAYER_UNAVAILABLE));
        return result;
    }

    static List<WorldEditEngine.PreviewBlock> cullSurfaceBlocks(
            List<WorldEditEngine.PreviewBlock> blocks,
            int maxBlocks
    ) {
        if (blocks.isEmpty() || maxBlocks <= 0) {
            return List.of();
        }
        Set<Coord> occupied = new HashSet<>(blocks.size() * 2);
        for (WorldEditEngine.PreviewBlock b : blocks) {
            occupied.add(new Coord(b.dx(), b.dy(), b.dz()));
        }
        List<WorldEditEngine.PreviewBlock> surface = new ArrayList<>(blocks.size());
        for (WorldEditEngine.PreviewBlock b : blocks) {
            int x = b.dx();
            int y = b.dy();
            int z = b.dz();
            if (!occupied.contains(new Coord(x + 1, y, z))
                    || !occupied.contains(new Coord(x - 1, y, z))
                    || !occupied.contains(new Coord(x, y + 1, z))
                    || !occupied.contains(new Coord(x, y - 1, z))
                    || !occupied.contains(new Coord(x, y, z + 1))
                    || !occupied.contains(new Coord(x, y, z - 1))) {
                surface.add(b);
            }
        }
        if (surface.size() <= maxBlocks) {
            return Collections.unmodifiableList(surface);
        }
        List<WorldEditEngine.PreviewBlock> sampled = new ArrayList<>(maxBlocks);
        double step = (double) surface.size() / maxBlocks;
        for (int i = 0; i < maxBlocks; i++) {
            sampled.add(surface.get((int) Math.floor(i * step)));
        }
        return Collections.unmodifiableList(sampled);
    }

    private record PlayerAnchor(World world, String worldName, int originX, int originY, int originZ, int minHeight, int maxHeight) {
    }

    private CompletableFuture<PreviewResult> startInPlacePreview(
            Player player,
            BlueprintBundle bundle,
            CoreConfig.BlueprintSection cfg,
            List<WorldEditEngine.PreviewBlock> blocks
    ) {
        CompletableFuture<@Nullable PlayerAnchor> anchorFuture = new CompletableFuture<>();
        scheduler.runForEntity(player, () -> {
            if (!player.isOnline()) {
                anchorFuture.complete(null);
                return;
            }
            Location base = player.getLocation().clone();
            World world = base.getWorld();
            if (world == null) {
                anchorFuture.complete(null);
                return;
            }
            int minH = world.getMinHeight();
            int maxH = world.getMaxHeight();
            int oy = Math.min(maxH - 20, Math.max(minH + 8, base.getBlockY() + 2));
            anchorFuture.complete(new PlayerAnchor(world, world.getName(), base.getBlockX(), oy, base.getBlockZ(), minH, maxH));
        }, () -> anchorFuture.complete(null));

        return anchorFuture.thenCompose(anchor -> {
            if (anchor == null) {
                return CompletableFuture.completedFuture(PreviewResult.PLAYER_UNAVAILABLE);
            }
            World world = anchor.world();
            String worldName = anchor.worldName();
            int originX = anchor.originX();
            int originY = anchor.originY();
            int originZ = anchor.originZ();

            Map<Long, List<PlacedGhost>> byChunk = new LinkedHashMap<>();
            for (WorldEditEngine.PreviewBlock pb : blocks) {
                int wx = originX + pb.dx();
                int wy = originY + pb.dy();
                int wz = originZ + pb.dz();
                if (wy < anchor.minHeight() || wy >= anchor.maxHeight()) {
                    continue;
                }
                try {
                    BlockData ghost = Bukkit.createBlockData(pb.blockData());
                    long chunkKey = com.aether.runtime.spatial.BlockPos.packChunkKey(wx >> 4, wz >> 4);
                    byChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>())
                            .add(new PlacedGhost(wx, wy, wz, ghost));
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (byChunk.isEmpty()) {
                return CompletableFuture.completedFuture(PreviewResult.EMPTY_SCHEMATIC);
            }

            Map<Long, Map<Position, BlockData>> ghostChunks = new ConcurrentHashMap<>();
            Map<Long, Map<Position, BlockData>> originalChunks = new ConcurrentHashMap<>();
            List<CompletableFuture<Void>> snapshots = new ArrayList<>(byChunk.size());
            for (Map.Entry<Long, List<PlacedGhost>> e : byChunk.entrySet()) {
                long key = e.getKey();
                int cx = (int) (key >> 32);
                int cz = (int) key;
                List<PlacedGhost> entries = e.getValue();
                snapshots.add(world.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                    Map<Position, BlockData> origMap = new LinkedHashMap<>(entries.size());
                    Map<Position, BlockData> ghostMap = new LinkedHashMap<>(entries.size());
                    for (PlacedGhost pg : entries) {
                        Position pos = Position.block(pg.wx(), pg.wy(), pg.wz());
                        BlockData current = chunk != null
                                ? world.getBlockAt(pg.wx(), pg.wy(), pg.wz()).getBlockData()
                                : Bukkit.createBlockData(org.bukkit.Material.AIR);
                        origMap.put(pos, current);
                        ghostMap.put(pos, pg.ghost());
                    }
                    originalChunks.put(key, origMap);
                    ghostChunks.put(key, ghostMap);
                }));
            }

            return CompletableFuture.allOf(snapshots.toArray(CompletableFuture[]::new)).thenCompose(v -> {
                CompletableFuture<PreviewResult> rendered = new CompletableFuture<>();
                scheduler.runForEntity(player, () -> {
                    if (!player.isOnline() || !player.getWorld().getName().equals(worldName)) {
                        rendered.complete(PreviewResult.PLAYER_UNAVAILABLE);
                        return;
                    }
                    if (ghostChunks.isEmpty()) {
                        rendered.complete(PreviewResult.EMPTY_SCHEMATIC);
                        return;
                    }
                    PreviewSession session = new PreviewSession(
                            player.getUniqueId(),
                            false,
                            worldName,
                            originalChunks
                    );
                    sendGhostChunks(player, ghostChunks);
                    activePreviews.put(player.getUniqueId(), session);
                    schedulePreviewExpiry(player, session, bundle, cfg);
                    rendered.complete(PreviewResult.STARTED);
                }, () -> rendered.complete(PreviewResult.PLAYER_UNAVAILABLE));
                return rendered;
            });
        });
    }

    private record PlacedGhost(int wx, int wy, int wz, BlockData ghost) {
    }

    private void schedulePreviewExpiry(
            Player player,
            PreviewSession session,
            BlueprintBundle bundle,
            CoreConfig.BlueprintSection cfg
    ) {
        long delayTicks = Math.max(20L, cfg.previewDurationSeconds() * 20L);
        session.expiryTask = scheduler.runForEntityLater(player, () -> {
            if (activePreviews.get(player.getUniqueId()) == session) {
                stopPreview(player);
            }
        }, null, delayTicks);
        if (messages != null) {
            String cmd = addonManager.gameModes().stream()
                    .findFirst()
                    .map(GameModeAddon::primaryCommand)
                    .orElse("is");
            messages.send(player, "blueprint.preview-started",
                    Placeholder.unparsed("bundle", bundle.displayName()),
                    Placeholder.unparsed("seconds", String.valueOf(cfg.previewDurationSeconds())),
                    Placeholder.unparsed("command", cmd));
            messages.send(player, "blueprint.preview-actions",
                    Placeholder.unparsed("id", bundle.id()),
                    Placeholder.unparsed("command", cmd));
        }
    }

    private static void sendGhostChunks(Player player, Map<Long, Map<Position, BlockData>> chunks) {
        for (Map.Entry<Long, Map<Position, BlockData>> entry : chunks.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                player.sendMultiBlockChange(entry.getValue());
            }
        }
    }

    @Override
    public boolean stopPreview(Player player) {
        PreviewSession session = activePreviews.remove(player.getUniqueId());
        if (session == null) {
            return false;
        }
        if (session.expiryTask != null) {
            try {
                session.expiryTask.cancel();
            } catch (Throwable ignored) {
            }
        }
        if (!player.isOnline()) {
            return true;
        }
        if (session.hologramMode) {
            if (visualService != null) {
                visualService.overlays().hide(player, PREVIEW_OVERLAY_KEY);
            }
        } else if (session.originalChunks != null) {
            scheduler.runForEntity(player, () -> {
                if (!player.isOnline() || !player.getWorld().getName().equals(session.worldName)) {
                    return;
                }
                sendGhostChunks(player, session.originalChunks);
            }, null);
        }
        return true;
    }

    public void stopAllPreviews() {
        for (UUID uuid : new ArrayList<>(activePreviews.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                stopPreview(p);
            } else {
                activePreviews.remove(uuid);
            }
        }
    }

    @Override
    public boolean isPreviewing(UUID playerId) {
        return activePreviews.containsKey(playerId);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        PreviewSession session = activePreviews.remove(event.getPlayer().getUniqueId());
        if (session != null && session.expiryTask != null) {
            try {
                session.expiryTask.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        PreviewSession session = activePreviews.get(event.getPlayer().getUniqueId());
        if (session == null || event.getTo() == null || event.getTo().getWorld() == null) {
            return;
        }
        if (!event.getTo().getWorld().getName().equals(session.worldName)) {
            if (!activePreviews.remove(event.getPlayer().getUniqueId(), session)) {
                return;
            }
            if (session.expiryTask != null) {
                try {
                    session.expiryTask.cancel();
                } catch (Throwable ignored) {
                }
            }
            if (session.hologramMode) {
                if (visualService != null) {
                    visualService.overlays().hide(event.getPlayer(), PREVIEW_OVERLAY_KEY);
                }
            } else if (session.originalChunks != null
                    && event.getPlayer().getWorld().getName().equals(session.worldName)) {
                // Send restoration packets while the player is still on their entity thread in the source world.
                sendGhostChunks(event.getPlayer(), session.originalChunks);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        PreviewSession session = activePreviews.get(event.getPlayer().getUniqueId());
        if (session != null && !event.getPlayer().getWorld().getName().equals(session.worldName)) {
            if (activePreviews.remove(event.getPlayer().getUniqueId(), session)) {
                if (session.expiryTask != null) {
                    try {
                        session.expiryTask.cancel();
                    } catch (Throwable ignored) {
                    }
                }
                if (session.hologramMode && visualService != null) {
                    visualService.overlays().hide(event.getPlayer(), PREVIEW_OVERLAY_KEY);
                }
            }
        }
    }

    private List<Path> candidateDirectories(@Nullable String gameModeId) {
        List<Path> dirs = new ArrayList<>();
        if (gameModeId != null && !gameModeId.isBlank()) {
            addonManager.getGameMode(gameModeId).ifPresent(gm -> dirs.add(gm.schematicsDirectory()));
        } else {
            for (GameModeAddon gm : addonManager.gameModes()) {
                dirs.add(gm.schematicsDirectory());
            }
        }
        if (!dirs.contains(coreSchematicsDir)) {
            dirs.add(coreSchematicsDir);
        }
        return dirs;
    }

    private static String sanitizeFileName(String raw) {
        return raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
