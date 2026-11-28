package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandManager;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.core.config.CoreConfig;
import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Prevents cross-island boundary griefing (liquids, pistons, dispensers, hoppers, gravity blocks,
 * fire/block spread, Frost Walker / entity block forming) and handles Folia-safe portal access and routing.
 */
public final class WorldBoundaryListener implements Listener {

    private static final UUID VOID_ORIGIN = new UUID(0L, 0L);

    private final ProtectionHelper helper;
    private final @Nullable TeleportService teleports;
    private final @Nullable IslandManager islandManager;
    private final Supplier<CoreConfig.ProtectionSection> protectionConfig;
    private final Map<UUID, Long> portalCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> fallingBlockOrigins = new ConcurrentHashMap<>();

    public WorldBoundaryListener(ProtectionHelper helper) {
        this(helper, null, null, () -> new CoreConfig.ProtectionSection(
                false, -64, false, false, false, 1500, com.aether.sky.api.visual.BorderColor.BLUE, false));
    }

    public WorldBoundaryListener(
            ProtectionHelper helper,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        this(helper, teleports, null, protectionConfig);
    }

    public WorldBoundaryListener(
            ProtectionHelper helper,
            @Nullable TeleportService teleports,
            @Nullable IslandManager islandManager,
            Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        this.helper = helper;
        this.teleports = teleports;
        this.islandManager = islandManager;
        this.protectionConfig = protectionConfig;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        Block from = event.getBlock();
        if (!helper.worlds().isIslandWorld(from.getWorld().getName())) {
            return;
        }
        Island srcIsland = helper.spatial().getIslandAt(from.getLocation()).orElse(null);
        Island dstIsland = helper.spatial().getIslandAt(event.getToBlock().getLocation()).orElse(null);
        if (!ProtectionHelper.isSameIsland(srcIsland, dstIsland)) {
            event.setCancelled(true);
            return;
        }
        if (srcIsland != null) {
            Material type = from.getType();
            if (type == Material.LAVA) {
                if (!srcIsland.permissions().getSetting(BuiltInSettings.LAVA_FLOW)) {
                    event.setCancelled(true);
                }
            } else if (type == Material.WATER || type == Material.BUBBLE_COLUMN) {
                if (!srcIsland.permissions().getSetting(BuiltInSettings.WATER_FLOW)) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        Block piston = event.getBlock();
        if (!helper.worlds().isIslandWorld(piston.getWorld().getName())) {
            return;
        }
        Island origin = helper.spatial().getIslandAt(piston.getLocation()).orElse(null);
        if (origin != null && !origin.permissions().getSetting(BuiltInSettings.PISTON_USE)) {
            event.setCancelled(true);
            return;
        }
        BlockFace dir = event.getDirection();
        if (event.getBlocks().isEmpty()) {
            Island headDst = helper.spatial().getIslandAt(piston.getRelative(dir).getLocation()).orElse(null);
            if (!ProtectionHelper.isSameIsland(origin, headDst)) {
                event.setCancelled(true);
            }
            return;
        }
        for (Block moved : event.getBlocks()) {
            Island dst = helper.spatial().getIslandAt(moved.getRelative(dir).getLocation()).orElse(null);
            if (!ProtectionHelper.isSameIsland(origin, dst)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        Block piston = event.getBlock();
        if (!helper.worlds().isIslandWorld(piston.getWorld().getName())) {
            return;
        }
        Island origin = helper.spatial().getIslandAt(piston.getLocation()).orElse(null);
        if (origin != null && !origin.permissions().getSetting(BuiltInSettings.PISTON_USE)) {
            event.setCancelled(true);
            return;
        }
        for (Block pulled : event.getBlocks()) {
            Island src = helper.spatial().getIslandAt(pulled.getLocation()).orElse(null);
            if (!ProtectionHelper.isSameIsland(origin, src)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDispense(BlockDispenseEvent event) {
        Block block = event.getBlock();
        if (!helper.worlds().isIslandWorld(block.getWorld().getName())) {
            return;
        }
        if (block.getBlockData() instanceof Directional dir) {
            Island origin = helper.spatial().getIslandAt(block.getLocation()).orElse(null);
            Island dst = helper.spatial().getIslandAt(block.getRelative(dir.getFacing()).getLocation()).orElse(null);
            if (!ProtectionHelper.isSameIsland(origin, dst)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        Location srcLoc = event.getSource().getLocation();
        Location dstLoc = event.getDestination().getLocation();
        if (srcLoc == null || dstLoc == null || srcLoc.getWorld() == null || dstLoc.getWorld() == null) {
            return;
        }
        if (!helper.worlds().isIslandWorld(srcLoc.getWorld().getName())
                && !helper.worlds().isIslandWorld(dstLoc.getWorld().getName())) {
            return;
        }
        Island srcIsland = helper.spatial().getIslandAt(srcLoc).orElse(null);
        Island dstIsland = helper.spatial().getIslandAt(dstLoc).orElse(null);
        if (!ProtectionHelper.isSameIsland(srcIsland, dstIsland)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFallingBlockBoundary(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof FallingBlock fb)) {
            return;
        }
        Block block = event.getBlock();
        if (!helper.worlds().isIslandWorld(block.getWorld().getName())) {
            return;
        }
        if (event.getTo() == Material.AIR) {
            if (fallingBlockOrigins.size() > 8192) {
                fallingBlockOrigins.clear();
            }
            UUID originId = helper.spatial().getIslandAt(block.getLocation())
                    .map(Island::id)
                    .orElse(VOID_ORIGIN);
            fallingBlockOrigins.put(fb.getUniqueId(), originId);
            return;
        }
        UUID originId = fallingBlockOrigins.remove(fb.getUniqueId());
        if (originId == null) {
            return;
        }
        UUID landingId = helper.spatial().getIslandAt(block.getLocation())
                .map(Island::id)
                .orElse(VOID_ORIGIN);
        if (!originId.equals(landingId)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockSpread(BlockSpreadEvent event) {
        Block source = event.getSource();
        if (!helper.worlds().isIslandWorld(source.getWorld().getName())) {
            return;
        }
        Island srcIsland = helper.spatial().getIslandAt(source.getLocation()).orElse(null);
        Island dstIsland = helper.spatial().getIslandAt(event.getBlock().getLocation()).orElse(null);
        if (!ProtectionHelper.isSameIsland(srcIsland, dstIsland)) {
            event.setCancelled(true);
            return;
        }
        Material mat = event.getNewState().getType();
        if ((mat == Material.FIRE || mat == Material.SOUL_FIRE)
                && dstIsland != null
                && !dstIsland.permissions().getSetting(BuiltInSettings.FIRE_SPREAD)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBlockForm(EntityBlockFormEvent event) {
        if (!helper.worlds().isIslandWorld(event.getBlock().getWorld().getName())) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getBlock().getLocation(), BuiltInPermissions.FROST_WALKER);
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.MOB_GRIEFING)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent event) {
        if (event.getEntity() instanceof Player) {
            return;
        }
        World w = event.getFrom().getWorld();
        if (w != null && helper.worlds().isIslandWorld(w.getName()) && !protectionConfig.get().allowEntityPortals()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityInsidePortal(EntityInsideBlockEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Material type = event.getBlock().getType();
        if (type != Material.NETHER_PORTAL && type != Material.END_PORTAL) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isEmpty()) {
            return;
        }
        Island island = isl.get();
        boolean bypass = helper.hasEffectiveBypass(player);
        if (!island.membership().isTrusted(player.getUniqueId())
                && !bypass
                && (island.membership().isBanned(player.getUniqueId())
                || !island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW))) {
            event.setCancelled(true);
            return;
        }
        if (!island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.PORTAL_USE) && !bypass) {
            event.setCancelled(true);
            return;
        }
        if (teleports == null || !protectionConfig.get().enablePortalRouting()) {
            return;
        }
        long cooldownMs = Math.max(0L, protectionConfig.get().portalCooldownMs());
        long now = System.currentTimeMillis();
        Long last = portalCooldowns.get(player.getUniqueId());
        if (last != null && (now - last) < cooldownMs) {
            return;
        }

        World srcWorldObj = event.getBlock().getWorld();
        String srcWorld = srcWorldObj.getName();
        World.Environment targetEnv = resolveTargetEnvironment(srcWorldObj.getEnvironment(), type);
        String targetWorldName = resolveTargetWorldName(island, srcWorld, type, targetEnv);
        if (targetWorldName == null) {
            return;
        }
        World targetWorld = Bukkit.getWorld(targetWorldName);
        if (targetWorld == null) {
            return;
        }
        portalCooldowns.put(player.getUniqueId(), now);
        event.setCancelled(true);

        IslandPoint dest = IslandPoint.of(
                targetWorldName,
                island.geometry().centerX() + 0.5,
                Math.max(targetWorld.getMinHeight() + 16.0,
                        Math.min(targetWorld.getMaxHeight() - 32.0, island.geometry().centerY() + 1.0)),
                island.geometry().centerZ() + 0.5
        );

        CompletableFuture<Void> ensureReady = islandManager != null && targetEnv != World.Environment.NORMAL
                ? islandManager.ensureDimensionPasted(island, targetEnv)
                : CompletableFuture.completedFuture(null);
        ensureReady.thenRun(() -> teleports.teleportSafe(player, dest));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        portalCooldowns.remove(event.getPlayer().getUniqueId());
    }

    private static World.Environment resolveTargetEnvironment(World.Environment srcEnv, Material portalType) {
        if (portalType == Material.NETHER_PORTAL) {
            return srcEnv == World.Environment.NETHER ? World.Environment.NORMAL : World.Environment.NETHER;
        }
        if (portalType == Material.END_PORTAL) {
            return srcEnv == World.Environment.THE_END ? World.Environment.NORMAL : World.Environment.THE_END;
        }
        return srcEnv;
    }

    private @Nullable String resolveTargetWorldName(
            Island island,
            String srcWorld,
            Material portalType,
            World.Environment targetEnv
    ) {
        if (targetEnv == World.Environment.NORMAL) {
            return island.geometry().primaryWorld();
        }
        Optional<String> registered = helper.worlds().worldForGameMode(island.gameModeId(), targetEnv);
        if (registered.isPresent()) {
            return registered.get();
        }
        if (portalType == Material.NETHER_PORTAL) {
            if (srcWorld.endsWith("_nether")) {
                return srcWorld.substring(0, srcWorld.length() - "_nether".length());
            }
            return srcWorld.endsWith("_the_end") ? null : srcWorld + "_nether";
        }
        if (portalType == Material.END_PORTAL) {
            if (srcWorld.endsWith("_the_end")) {
                return srcWorld.substring(0, srcWorld.length() - "_the_end".length());
            }
            return srcWorld.endsWith("_nether") ? null : srcWorld + "_the_end";
        }
        return null;
    }
}
