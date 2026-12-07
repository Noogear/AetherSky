package com.aether.sky.addon.blueprints;

import com.aether.runtime.PaperMaterials;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Tracks admin cuboid selections ({@code pos1}/{@code pos2}/{@code origin}), wand interaction,
 * 6-face {@code BlockDisplay} light-wall overlays (or 12-edge particle fallback),
 * schematic paste testing, and Sponge v2 schematic capture.
 */
final class SchematicCaptureService implements Listener {

    private static final String SELECTION_OVERLAY_KEY = "schem_selection";
    private static final double LINE_RADIUS = 0.12;

    private final AetherSkyProvider api;
    private final Plugin plugin;
    private final Path schematicsDir;
    private final Supplier<BlueprintsConfig> configSupplier;
    private final @Nullable MessageBundle messages;
    private final NamespacedKey wandKey;

    private final Map<UUID, Location> pos1Map = new ConcurrentHashMap<>();
    private final Map<UUID, Location> pos2Map = new ConcurrentHashMap<>();
    private final Map<UUID, Location> originMap = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> particleTasks = new ConcurrentHashMap<>();
    private final Set<UUID> activeOverlayPlayers = ConcurrentHashMap.newKeySet();

    SchematicCaptureService(
            AetherSkyProvider api,
            Path dataDir,
            Supplier<BlueprintsConfig> configSupplier,
            @Nullable MessageBundle messages
    ) {
        this.api = api;
        this.plugin = api.plugin();
        this.schematicsDir = dataDir.resolve("schematics");
        this.configSupplier = configSupplier != null ? configSupplier : () -> BlueprintsConfig.DEFAULTS;
        this.messages = messages;
        this.wandKey = new NamespacedKey("as_blueprints", "schem_wand");
    }

    void setPos1(UUID playerId, Location loc) {
        pos1Map.put(playerId, loc.clone());
        refreshIfActive(playerId);
    }

    void setPos2(UUID playerId, Location loc) {
        pos2Map.put(playerId, loc.clone());
        refreshIfActive(playerId);
    }

    void setOrigin(UUID playerId, Location loc) {
        originMap.put(playerId, loc.clone());
        refreshIfActive(playerId);
    }

    ItemStack createWandItem(Locale locale) {
        BlueprintsConfig cfg = configSupplier.get();
        Material mat = PaperMaterials.find(cfg.selectionWandMaterial());
        if (mat == null || !mat.isItem()) {
            mat = Material.GOLDEN_HOE;
        }
        ItemStack stack = ItemStack.of(mat);
        var name = messages != null ? messages.render(locale, "admin.schem-wand-name")
                : Component.text("AetherSky Schematic Wand", NamedTextColor.AQUA);
        com.aether.item.ItemComponents.setCustomName(stack, name);
        if (messages != null) {
            com.aether.item.ItemComponents.setLore(stack, List.of(messages.render(locale, "admin.schem-wand-lore")));
        }
        com.aether.item.ItemComponents.setGlintOverride(stack, true);
        stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.TOOLTIP_DISPLAY,
                io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay()
                        .hiddenComponents(java.util.Set.of(io.papermc.paper.datacomponent.DataComponentTypes.ATTRIBUTE_MODIFIERS)));
        stack.editPersistentDataContainer(pdc -> pdc.set(wandKey, PersistentDataType.BYTE, (byte) 1));
        return stack;
    }

    boolean isWandItem(@Nullable ItemStack stack) {
        return stack != null && !stack.getType().isAir()
                && stack.getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWandInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isWandItem(event.getItem())) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission(SkyPermissions.ADMIN_SCHEM)) {
            return;
        }
        Block clicked = event.getClickedBlock();
        Action action = event.getAction();
        if (clicked == null) {
            return;
        }
        Location loc = clicked.getLocation();
        if (action == Action.LEFT_CLICK_BLOCK) {
            event.setCancelled(true);
            setPos1(player.getUniqueId(), loc);
            if (messages != null) {
                messages.send(player, "admin.schem-pos1",
                        Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                        Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                        Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
            }
            if (hasSameWorldBounds(player.getUniqueId())) {
                showSelectionDisplay(player);
                sendSelectionSize(player);
            }
        } else if (action == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            if (player.isSneaking()) {
                setOrigin(player.getUniqueId(), loc);
                if (messages != null) {
                    messages.send(player, "admin.schem-origin",
                            Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                            Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                            Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
                }
            } else {
                setPos2(player.getUniqueId(), loc);
                if (messages != null) {
                    messages.send(player, "admin.schem-pos2",
                            Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                            Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                            Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
                }
                if (hasSameWorldBounds(player.getUniqueId())) {
                    showSelectionDisplay(player);
                    sendSelectionSize(player);
                }
            }
        }
    }

    private @Nullable VisualService activeVisuals() {
        return api.services().find(VisualService.class).orElse(api.visuals());
    }

    private boolean hasSameWorldBounds(UUID pid) {
        Location p1 = pos1Map.get(pid);
        Location p2 = pos2Map.get(pid);
        return p1 != null && p2 != null && p1.getWorld() != null && p1.getWorld().equals(p2.getWorld());
    }

    private void sendSelectionSize(Player player) {
        if (messages == null) {
            return;
        }
        Location p1 = pos1Map.get(player.getUniqueId());
        Location p2 = pos2Map.get(player.getUniqueId());
        if (p1 == null || p2 == null || p1.getWorld() == null || !p1.getWorld().equals(p2.getWorld())) {
            return;
        }
        int w = Math.abs(p1.getBlockX() - p2.getBlockX()) + 1;
        int h = Math.abs(p1.getBlockY() - p2.getBlockY()) + 1;
        int l = Math.abs(p1.getBlockZ() - p2.getBlockZ()) + 1;
        long vol = (long) w * h * l;
        messages.send(player, "admin.schem-size",
                Placeholder.unparsed("w", String.valueOf(w)),
                Placeholder.unparsed("h", String.valueOf(h)),
                Placeholder.unparsed("l", String.valueOf(l)),
                Placeholder.unparsed("volume", String.valueOf(vol)));
    }

    boolean toggleSelectionDisplay(Player player) {
        UUID pid = player.getUniqueId();
        if (activeOverlayPlayers.contains(pid) || particleTasks.containsKey(pid)) {
            stopSelectionDisplay(pid);
            return false;
        }
        return showSelectionDisplay(player);
    }

    boolean showSelectionDisplay(Player player) {
        UUID pid = player.getUniqueId();
        VisualService visuals = activeVisuals();
        if (visuals != null && visuals.overlays().isAvailable()) {
            activeOverlayPlayers.add(pid);
            renderPacketCuboid(player, visuals);
            return true;
        }
        BlueprintsConfig cfg = configSupplier.get();
        if (plugin == null || !cfg.selectionParticleEnabled() || player.getScheduler() == null) {
            return false;
        }
        ScheduledTask existing = particleTasks.remove(pid);
        if (existing != null) {
            try {
                existing.cancel();
            } catch (Throwable ignored) {
            }
        }
        activeOverlayPlayers.add(pid);
        long period = Math.max(5L, cfg.selectionParticleIntervalTicks());
        ScheduledTask task = player.getScheduler().runAtFixedRate(plugin, t -> {
            if (!player.isOnline()) {
                stopSelectionDisplay(pid);
                return;
            }
            renderSelectionEdges(player);
        }, () -> particleTasks.remove(pid), 1L, period);
        if (task != null) {
            particleTasks.put(pid, task);
            return true;
        }
        activeOverlayPlayers.remove(pid);
        return false;
    }

    void stopSelectionDisplay(UUID playerId) {
        activeOverlayPlayers.remove(playerId);
        ScheduledTask existing = particleTasks.remove(playerId);
        if (existing != null) {
            try {
                existing.cancel();
            } catch (Throwable ignored) {
            }
        }
        VisualService visuals = activeVisuals();
        if (visuals != null && visuals.overlays().isAvailable()) {
            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline()) {
                visuals.overlays().hide(p, SELECTION_OVERLAY_KEY);
            }
        }
    }

    void stopAllDisplays() {
        for (UUID pid : Set.copyOf(activeOverlayPlayers)) {
            stopSelectionDisplay(pid);
        }
        for (UUID pid : Set.copyOf(particleTasks.keySet())) {
            stopSelectionDisplay(pid);
        }
    }

    private void refreshIfActive(UUID playerId) {
        if (!activeOverlayPlayers.contains(playerId)) {
            return;
        }
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        VisualService visuals = activeVisuals();
        if (visuals != null && visuals.overlays().isAvailable()) {
            renderPacketCuboid(p, visuals);
        }
    }

    private void renderPacketCuboid(Player player, VisualService visuals) {
        Location p1 = pos1Map.get(player.getUniqueId());
        Location p2 = pos2Map.get(player.getUniqueId());
        if (p1 == null || p2 == null || p1.getWorld() == null || !p1.getWorld().equals(player.getWorld())
                || !p1.getWorld().equals(p2.getWorld())) {
            return;
        }
        int minX = Math.min(p1.getBlockX(), p2.getBlockX());
        int minY = Math.min(p1.getBlockY(), p2.getBlockY());
        int minZ = Math.min(p1.getBlockZ(), p2.getBlockZ());
        int maxX = Math.max(p1.getBlockX(), p2.getBlockX()) + 1;
        int maxY = Math.max(p1.getBlockY(), p2.getBlockY()) + 1;
        int maxZ = Math.max(p1.getBlockZ(), p2.getBlockZ()) + 1;

        Material wallMat = PaperMaterials.find(configSupplier.get().selectionWallMaterial());
        if (wallMat == null || !wallMat.isBlock()) {
            wallMat = Material.LIGHT_BLUE_STAINED_GLASS;
        }
        Location origin = originMap.get(player.getUniqueId());
        Component label = Component.text((maxX - minX) + "x" + (maxY - minY) + "x" + (maxZ - minZ), NamedTextColor.AQUA);
        visuals.overlays().showCuboid(
                player,
                SELECTION_OVERLAY_KEY,
                new Location(p1.getWorld(), minX, minY, minZ),
                new Location(p1.getWorld(), maxX, maxY, maxZ),
                wallMat,
                origin,
                label,
                0L
        );
    }

    private void renderSelectionEdges(Player player) {
        Location p1 = pos1Map.get(player.getUniqueId());
        Location p2 = pos2Map.get(player.getUniqueId());
        if (p1 == null || p2 == null || p1.getWorld() == null || !p1.getWorld().equals(player.getWorld())
                || !p1.getWorld().equals(p2.getWorld())) {
            return;
        }
        double x1 = Math.min(p1.getBlockX(), p2.getBlockX());
        double y1 = Math.min(p1.getBlockY(), p2.getBlockY());
        double z1 = Math.min(p1.getBlockZ(), p2.getBlockZ());
        double x2 = Math.max(p1.getBlockX(), p2.getBlockX()) + 1.0;
        double y2 = Math.max(p1.getBlockY(), p2.getBlockY()) + 1.0;
        double z2 = Math.max(p1.getBlockZ(), p2.getBlockZ()) + 1.0;

        BlueprintsConfig cfg = configSupplier.get();
        int edgeRgb = PaperCodecs.decodeArgbColor(cfg.selectionEdgeParticleColor(), 0xFF00B4FF) & 0x00FFFFFF;
        int originRgb = PaperCodecs.decodeArgbColor(cfg.selectionOriginParticleColor(), 0xFF55FF55) & 0x00FFFFFF;
        double density = Math.max(0.5, Math.min(10.0, cfg.selectionEdgeParticleDensity()));
        Particle.DustOptions edgeDust = new Particle.DustOptions(Color.fromRGB(edgeRgb), 1.0f);

        spawnEdge(player, x1, y1, z1, x2, y1, z1, edgeDust, density);
        spawnEdge(player, x1, y1, z2, x2, y1, z2, edgeDust, density);
        spawnEdge(player, x1, y1, z1, x1, y1, z2, edgeDust, density);
        spawnEdge(player, x2, y1, z1, x2, y1, z2, edgeDust, density);

        spawnEdge(player, x1, y2, z1, x2, y2, z1, edgeDust, density);
        spawnEdge(player, x1, y2, z2, x2, y2, z2, edgeDust, density);
        spawnEdge(player, x1, y2, z1, x1, y2, z2, edgeDust, density);
        spawnEdge(player, x2, y2, z1, x2, y2, z2, edgeDust, density);

        spawnEdge(player, x1, y1, z1, x1, y2, z1, edgeDust, density);
        spawnEdge(player, x2, y1, z1, x2, y2, z1, edgeDust, density);
        spawnEdge(player, x1, y1, z2, x1, y2, z2, edgeDust, density);
        spawnEdge(player, x2, y1, z2, x2, y2, z2, edgeDust, density);

        Location origin = originMap.get(player.getUniqueId());
        if (origin != null && origin.getWorld() != null && origin.getWorld().equals(player.getWorld())) {
            player.spawnParticle(Particle.DUST, origin.getBlockX() + 0.5, origin.getBlockY() + 0.5,
                    origin.getBlockZ() + 0.5, 4, 0.25, 0.25, 0.25, 0,
                    new Particle.DustOptions(Color.fromRGB(originRgb), 1.3f));
        }
    }

    private static void spawnEdge(
            Player player,
            double sx,
            double sy,
            double sz,
            double ex,
            double ey,
            double ez,
            Particle.DustOptions dust,
            double density
    ) {
        double dx = ex - sx;
        double dy = ey - sy;
        double dz = ez - sz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.001) {
            return;
        }
        int count = Math.max(1, (int) Math.min(200, Math.ceil(len * density)));
        double cx = (sx + ex) / 2.0;
        double cy = (sy + ey) / 2.0;
        double cz = (sz + ez) / 2.0;
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        double ox, oy, oz;
        if (ax > ay && ax > az) {
            ox = len / 2.0;
            oy = LINE_RADIUS;
            oz = LINE_RADIUS;
        } else if (ay > ax && ay > az) {
            ox = LINE_RADIUS;
            oy = len / 2.0;
            oz = LINE_RADIUS;
        } else {
            ox = LINE_RADIUS;
            oy = LINE_RADIUS;
            oz = len / 2.0;
        }
        player.spawnParticle(Particle.DUST, cx, cy, cz, count, ox, oy, oz, 0, dust);
    }

    CompletableFuture<Path> capture(
            UUID playerId,
            String fileName,
            boolean saveAir,
            @Nullable GameModeAddon targetGameMode
    ) {
        Location p1 = pos1Map.get(playerId);
        Location p2 = pos2Map.get(playerId);
        if (p1 == null || p2 == null || p1.getWorld() == null || !p1.getWorld().equals(p2.getWorld())) {
            return CompletableFuture.failedFuture(new IllegalStateException("NEED_BOTH_POSITIONS"));
        }
        String sanitized = fileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!sanitized.endsWith(".schem")) {
            sanitized = sanitized + ".schem";
        }
        int minX = Math.min(p1.getBlockX(), p2.getBlockX());
        int minY = Math.min(p1.getBlockY(), p2.getBlockY());
        int minZ = Math.min(p1.getBlockZ(), p2.getBlockZ());
        int maxX = Math.max(p1.getBlockX(), p2.getBlockX());
        int maxY = Math.max(p1.getBlockY(), p2.getBlockY());
        int maxZ = Math.max(p1.getBlockZ(), p2.getBlockZ());
        long maxCapture = Math.max(1000L, configSupplier.get().maxCaptureBlocks());
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (volume <= 0 || volume > maxCapture) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Volume exceeds capture limit (" + maxCapture + " blocks)"));
        }

        Location origin = originMap.get(playerId);
        int offX = 0, offY = 0, offZ = 0;
        float yaw = 0.0f, pitch = 0.0f;
        if (origin != null && origin.getWorld() != null && origin.getWorld().equals(p1.getWorld())) {
            offX = minX - origin.getBlockX();
            offY = minY - origin.getBlockY();
            offZ = minZ - origin.getBlockZ();
            yaw = origin.getYaw();
            pitch = origin.getPitch();
        }
        SchematicCaptureOptions options = new SchematicCaptureOptions(
                offX, offY, offZ, saveAir, true, true, true, yaw, pitch
        );

        Path targetDir = (targetGameMode != null && configSupplier.get().saveToGameModeDirectory())
                ? targetGameMode.schematicsDirectory()
                : schematicsDir;
        Path base = targetDir.toAbsolutePath().normalize();
        Path target = base.resolve(sanitized).normalize();
        if (!target.startsWith(base) || target.equals(base)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid schematic filename: " + fileName));
        }
        World world = p1.getWorld();
        return api.worldEdit().captureRegion(world, minX, minY, minZ, maxX, maxY, maxZ, target, options)
                .thenApply(v -> target);
    }

    CompletableFuture<PasteResult> pasteAt(
            @Nullable UUID playerId,
            Location origin,
            Path schematicFile,
            SchematicPasteOptions options
    ) {
        if (origin.getWorld() == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Origin world is null"));
        }
        return api.worldEdit().paste(
                schematicFile,
                origin.getWorld(),
                origin.getBlockX(),
                origin.getBlockY(),
                origin.getBlockZ(),
                options
        ).thenApply(res -> {
            if (playerId != null && res != null && res.pastedBounds() != null) {
                PasteResult.PasteBounds b = res.pastedBounds();
                World w = origin.getWorld();
                setPos1(playerId, new Location(w, b.minX(), b.minY(), b.minZ()));
                setPos2(playerId, new Location(w, b.maxX(), b.maxY(), b.maxZ()));
                setOrigin(playerId, origin);
            }
            return res;
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        stopSelectionDisplay(pid);
        pos1Map.remove(pid);
        pos2Map.remove(pid);
        originMap.remove(pid);
    }
}
