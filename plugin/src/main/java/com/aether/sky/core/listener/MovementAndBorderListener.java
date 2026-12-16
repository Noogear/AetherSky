package com.aether.sky.core.listener;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandPreVoidRescueEvent;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.WorldManager;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.runtime.spatial.AsyncSpatialEngine;
import com.aether.runtime.spatial.PlayerPose;
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Tracks per-player island residency on move/teleport/join/quit, handles void rescue teleportation,
 * enforces bans & visitor access, fires {@link IslandEnterEvent}/{@link IslandLeaveEvent}, and syncs borders.
 */
public final class MovementAndBorderListener implements Listener {

    private static final String BYPASS_PERMISSION = SkyPermissions.BYPASS_PROTECTION;

    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final Supplier<VisualService> visuals;
    private final MessageBundle messages;
    private final @Nullable TeleportService teleports;
    private final Supplier<CoreConfig.ProtectionSection> protectionConfig;
    private final @Nullable ProtectionHelper helper;
    private volatile @Nullable PlayerDataService playerData;
    private volatile @Nullable IslandGeometryService geometryService;
    private volatile @Nullable IslandContextResolver contextResolver;
    private volatile @Nullable Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    private volatile Supplier<CoreConfig.FeedbackSection> feedbackConfig = () -> CoreConfig.FeedbackSection.DEFAULTS;
    private volatile @Nullable AetherScheduler scheduler;
    private volatile @Nullable Plugin spatialOwner;
    private final Map<UUID, Object> checks = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerCurrentIsland = new ConcurrentHashMap<>();
    private final Map<UUID, Location> lastSafePosition = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerPose> lastSafeServerSample = new ConcurrentHashMap<>();
    private final Set<UUID> borderReturnInFlight = ConcurrentHashMap.newKeySet();
    private final Set<UUID> voidRescueInFlight = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> voidRescueDeniedAtMs = new ConcurrentHashMap<>();

    public void setPlugin(@Nullable Plugin plugin) {
        this.spatialOwner = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
    }

    /**
     * Re-applies the visual world border for all online players currently standing inside {@code island}
     * after its protection size or maximum size changes.
     */
    public void refreshBordersForIsland(Island island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        UUID targetId = island.id();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!targetId.equals(playerCurrentIsland.get(online.getUniqueId()))) {
                continue;
            }
            BorderColor borderColor = resolveEffectiveBorderColor(online.getUniqueId());
            Runnable task = () -> {
                if (!online.isOnline()) {
                    return;
                }
                VisualService currentVisuals = visuals.get();
                if (currentVisuals == null) {
                    return;
                }
                if (borderColor != null && borderColor != BorderColor.OFF) {
                    currentVisuals.borders().applyBorder(online, island, borderColor);
                } else {
                    currentVisuals.borders().clearBorder(online);
                }
            };
            AetherScheduler sched = this.scheduler;
            if (sched != null) {
                sched.runForEntity(online, task, null);
            } else {
                task.run();
            }
        }
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            VisualService visuals,
            MessageBundle messages
    ) {
        this(spatial, worlds, () -> visuals, messages);
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            Supplier<VisualService> visuals,
            MessageBundle messages
    ) {
        this(spatial, worlds, visuals, messages, null,
                () -> CoreConfig.ProtectionSection.DEFAULTS,
                null);
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            VisualService visuals,
            MessageBundle messages,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        this(spatial, worlds, () -> visuals, messages, teleports, protectionConfig, null);
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            Supplier<VisualService> visuals,
            MessageBundle messages,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        this(spatial, worlds, visuals, messages, teleports, protectionConfig, null);
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            VisualService visuals,
            MessageBundle messages,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.ProtectionSection> protectionConfig,
            @Nullable ProtectionHelper helper
    ) {
        this(spatial, worlds, () -> visuals, messages, teleports, protectionConfig, helper);
    }

    public MovementAndBorderListener(
            SpatialIndex spatial,
            WorldManager worlds,
            Supplier<VisualService> visuals,
            MessageBundle messages,
            @Nullable TeleportService teleports,
            Supplier<CoreConfig.ProtectionSection> protectionConfig,
            @Nullable ProtectionHelper helper
    ) {
        this.spatial = spatial;
        this.worlds = worlds;
        this.visuals = visuals;
        this.messages = messages;
        this.teleports = teleports;
        this.protectionConfig = protectionConfig;
        this.helper = helper;
    }

    public void setExtendedDependencies(
            @Nullable PlayerDataService playerData,
            @Nullable IslandGeometryService geometryService,
            @Nullable Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig
    ) {
        setExtendedDependencies(playerData, geometryService, null, lifecycleConfig, null);
    }

    public void setExtendedDependencies(
            @Nullable PlayerDataService playerData,
            @Nullable IslandGeometryService geometryService,
            @Nullable IslandContextResolver contextResolver,
            @Nullable Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig,
            @Nullable Supplier<CoreConfig.FeedbackSection> feedbackConfig
    ) {
        this.playerData = playerData;
        this.geometryService = geometryService;
        this.contextResolver = contextResolver;
        this.lifecycleConfig = lifecycleConfig;
        if (feedbackConfig != null) {
            this.feedbackConfig = feedbackConfig;
        }
    }

    private BorderColor resolveEffectiveBorderColor(UUID playerId) {
        BorderColor def = protectionConfig.get().defaultBorderColor();
        if (playerData == null) {
            return def;
        }
        var meta = playerData.meta(playerId);
        boolean enabled = meta.getOrDefault(PlayerMetaKeys.BORDER_ENABLED, def != BorderColor.OFF);
        if (!enabled) {
            return BorderColor.OFF;
        }
        BorderColor color = meta.getOrDefault(PlayerMetaKeys.BORDER_COLOR,
                def != null && def != BorderColor.OFF ? def : BorderColor.BLUE);
        return color != null ? color : BorderColor.BLUE;
    }

    private record LastChunkPose(UUID worldId, long chunkKey, int epoch, @Nullable UUID islandId) {}
    private final Map<UUID, LastChunkPose> lastChunkPoses = new ConcurrentHashMap<>();

    public void onAsyncPose(AsyncSpatialEngine engine, PlayerPose pose) {
        UUID playerId = pose.playerId();
        UUID previous = playerCurrentIsland.get(playerId);
        if (worlds.isIslandWorld(pose.worldKey())) {
            var config = protectionConfig.get();
            if ((!config.voidTeleportEnabled() || pose.y() >= config.voidTeleportY()) && !pose.authoritative()) {
                int epoch = spatial.worldGeometryEpoch(pose.worldKey());
                long chunkKey = pose.chunkKey();
                LastChunkPose cached = lastChunkPoses.get(playerId);
                if (cached != null && cached.epoch() == epoch && cached.chunkKey() == chunkKey
                        && cached.worldId().equals(pose.worldId()) && Objects.equals(previous, cached.islandId())) {
                    if (previous != null) lastSafeServerSample.put(playerId, pose);
                    return;
                }
                var island = spatial.findIslandAtChunk(pose.worldKey(), pose.chunkX(), pose.chunkZ());
                if (Objects.equals(previous, island == null ? null : island.id())) {
                    lastChunkPoses.put(playerId, new LastChunkPose(pose.worldId(), chunkKey, epoch, previous));
                    if (island != null) lastSafeServerSample.put(playerId, pose);
                    return;
                }
            }
        } else if (previous == null) {
            return;
        }
        lastChunkPoses.remove(playerId);
        Plugin owner = spatialOwner;
        if (owner == null) return;
        Object check = new Object();
        if (checks.putIfAbsent(playerId, check) != null) return;
        engine.runOnPlayer(owner, playerId, player -> evaluatePosition(player, player.getLocation()),
                () -> checks.remove(playerId, check));
    }

    public boolean evaluatePosition(Player player, Location position) {
        if (position == null) {
            return true;
        }
        World world = position.getWorld();
        if (shouldRescue(world, position.getY())) {
            attemptVoidRescue(player, position);
            return false;
        }
        if (handleTransition(player, world, position.getBlockX(), position.getBlockZ())) {
            recordSafePosition(player.getUniqueId(), world, position.getX(), position.getY(), position.getZ(),
                    position.getYaw(), position.getPitch());
            return true;
        }
        returnBorderFallback(player);
        return false;
    }

    private void recordSafePosition(UUID id, @Nullable World world, double x, double y, double z, float yaw, float pitch) {
        if (world == null) {
            return;
        }
        lastSafeServerSample.remove(id);
        Location cached = lastSafePosition.get(id);
        if (cached != null) {
            cached.setWorld(world);
            cached.setX(x);
            cached.setY(y);
            cached.setZ(z);
            cached.setYaw(yaw);
            cached.setPitch(pitch);
        } else {
            lastSafePosition.put(id, new Location(world, x, y, z, yaw, pitch));
        }
    }

    private void returnBorderFallback(Player player) {
        UUID id = player.getUniqueId();
        Location fallback = lastSafePosition.get(id);
        var sample = lastSafeServerSample.get(id);
        World world = player.getWorld();
        UUID islandId = playerCurrentIsland.get(id);
        if (sample != null && world != null && world.getUID().equals(sample.worldId()) && islandId != null
                && spatial.getIslandAt(sample.worldKey(), sample.blockX(), sample.blockZ())
                        .map(Island::id).filter(islandId::equals).isPresent()) {
            boolean trusted = (sample.flags() & PlayerPose.FLAG_SERVER_SAMPLE) != 0;
            if (!trusted) {
                Location current = player.getLocation();
                double dx = current.getX() - sample.x();
                double dy = current.getY() - sample.y();
                double dz = current.getZ() - sample.z();
                trusted = (dx * dx + dy * dy + dz * dz) <= 64.0;
            }
            if (trusted) {
                fallback = new Location(world, sample.x(), sample.y(), sample.z(), sample.yaw(), sample.pitch());
            }
        }
        if ((fallback != null || teleports != null) && borderReturnInFlight.add(id)) {
            try {
                var transfer = fallback != null ? player.teleportAsync(fallback.clone()) : teleports.teleportToSpawn(player);
                transfer.whenComplete((ok, error) -> borderReturnInFlight.remove(id));
            } catch (RuntimeException error) {
                borderReturnInFlight.remove(id);
                throw error;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVoidDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID && event.getEntity() instanceof Player player) {
            Location position = player.getLocation();
            if (shouldRescue(position.getWorld(), position.getY()) && attemptVoidRescue(player, position)) {
                event.setCancelled(true);
            }
        }
    }

    private boolean shouldRescue(@Nullable World world, double y) {
        CoreConfig.ProtectionSection config = protectionConfig.get();
        return config.voidTeleportEnabled() && world != null
                && worlds.isIslandWorld(world.getName()) && y < config.voidTeleportY();
    }

    private boolean attemptVoidRescue(Player player, Location to) {
        CoreConfig.ProtectionSection prot = protectionConfig.get();
        Optional<Island> hereOpt = spatial.getIslandAt(to);
        Optional<Island> ownOpt = contextResolver != null
                ? contextResolver.resolveForPlayer(player)
                : spatial.getIslandByMember(player.getUniqueId());
        if (prot.voidRescueMembersOnly()
                && !hasBypass(player)
                && hereOpt.map(i -> !i.membership().isTrusted(player.getUniqueId())).orElse(ownOpt.isEmpty())) {
            return false;
        }
        UUID pid = player.getUniqueId();
        if (!voidRescueInFlight.add(pid)) {
            return true;
        }
        IslandPreVoidRescueEvent preRescue = new IslandPreVoidRescueEvent(
                UUID.randomUUID(),
                hereOpt.or(() -> ownOpt).orElse(null),
                player,
                to,
                false
        );
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().callEvent(preRescue);
        }
        if (preRescue.isCancelled()) {
            voidRescueInFlight.remove(pid);
            rescueFailed(preRescue, null, SkyErrorCodes.CANCELLED);
            notifyVoidRescueDenied(player, preRescue);
            return false;
        }
        voidRescueDeniedAtMs.remove(pid);
        player.setFallDistance(0f);
        if (prot.voidRescueDamage() > 0.0 && player.getHealth() > 1.0) {
            double dmg = Math.min(prot.voidRescueDamage(), Math.max(0.0, player.getHealth() - 1.0));
            if (dmg > 0.0) {
                player.damage(dmg);
            }
        }
        CoreConfig.FeedbackSection fb = feedbackConfig.get();
        fb.voidRescueSound().playAt(player, to);
        fb.voidRescueParticle().spawn(player.getLocation());


        Optional<Island> target = switch (prot.effectiveVoidRescueMode()) {
            case CURRENT_ISLAND -> hereOpt;
            case OWN_ISLAND -> ownOpt;
            case SPAWN -> Optional.empty();
            case CURRENT_OR_OWN -> hereOpt.or(() -> ownOpt);
        };
        try {
            java.util.concurrent.CompletableFuture<Boolean> transfer;
            if (teleports != null) {
                transfer = target.isPresent() ? teleports.teleportToIsland(player, target.get(), "default")
                        : teleports.teleportToSpawn(player);
            } else {
                World fallback = !Bukkit.getWorlds().isEmpty() ? Bukkit.getWorlds().getFirst() : to.getWorld();
                transfer = player.teleportAsync(fallback.getSpawnLocation());
            }
            transfer.whenComplete((ok, error) -> {
                voidRescueInFlight.remove(pid);
                if (error != null || !Boolean.TRUE.equals(ok)) rescueFailed(preRescue, error, SkyErrorCodes.INTERNAL_ERROR);
                else messages.send(player, "island.void-rescued");
            });
        } catch (RuntimeException error) {
            voidRescueInFlight.remove(pid);
            rescueFailed(preRescue, error, SkyErrorCodes.INTERNAL_ERROR);
            return false;
        }
        return true;
    }

    private void rescueFailed(IslandPreVoidRescueEvent pre, Throwable cause, com.aether.extension.ErrorCode code) {
        PaperRuntime.callEvent(new IslandOperationFailedEvent(pre.operationId(),
                IslandOperationFailedEvent.OperationType.VOID_RESCUE, pre.island(), pre.player().getUniqueId(),
                code, cause, pre.attributes(), PaperRuntime.isCurrentThreadAsync()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null && !handleTransition(event.getPlayer(), event.getTo())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        Location to = event.getTo();
        if (to != null && !handleTransition(event.getPlayer(), to)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        evaluatePosition(event.getPlayer(), event.getPlayer().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        evaluatePosition(event.getPlayer(), event.getPlayer().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (scheduler != null) {
            scheduler.runForEntityLater(player, () -> evaluatePosition(player, player.getLocation()), null, 1L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        checks.remove(pid);
        lastChunkPoses.remove(pid);
        lastSafeServerSample.remove(pid);
        lastSafePosition.remove(pid);
        borderReturnInFlight.remove(pid);
        playerCurrentIsland.remove(pid);
        spatial.updatePlayerPresence(pid, null);
        voidRescueInFlight.remove(pid);
        voidRescueDeniedAtMs.remove(pid);
    }

    private void notifyVoidRescueDenied(Player player, IslandPreVoidRescueEvent event) {
        long now = System.currentTimeMillis();
        Long prev = voidRescueDeniedAtMs.get(player.getUniqueId());
        if (prev != null && now - prev < 2_500L) {
            return;
        }
        voidRescueDeniedAtMs.put(player.getUniqueId(), now);
        if (event.cancelReason() != null) {
            player.sendMessage(event.cancelReason());
        } else if (event.errorCode() != null) {
            String key = "error." + event.errorCode().key().getKey().toLowerCase(Locale.ROOT).replace('_', '-');
            Locale loc = messages.resolveLocale(player);
            if (loc != null && messages.hasKey(loc, key)) {
                String cost = event.errorParams().getOrDefault("cost", event.errorParams().getOrDefault("detail", ""));
                messages.send(player, key, Placeholder.unparsed("cost", cost));
            } else {
                String detail = event.errorParams().getOrDefault("detail", event.errorCode().asString());
                messages.send(player, "error.operation-failed", Placeholder.unparsed("error", detail));
            }
        }
    }

    private boolean handleTransition(Player player, Location to) {
        return handleTransition(player, to.getWorld(), to.getBlockX(), to.getBlockZ());
    }

    private boolean handleTransition(Player player, @Nullable World world, int blockX, int blockZ) {
        if (world == null || !worlds.isIslandWorld(world.getName())) {
            UUID prevId = playerCurrentIsland.remove(player.getUniqueId());
            spatial.updatePlayerPresence(player.getUniqueId(), null);
            if (prevId != null) {
                spatial.getIslandById(prevId).ifPresent(prev -> Bukkit.getPluginManager().callEvent(new IslandLeaveEvent(prev, player)));
                VisualService currentVisuals = visuals.get();
                if (currentVisuals != null) {
                    currentVisuals.borders().clearBorder(player);
                }
            }
            return true;
        }

        Optional<Island> nextOpt = Optional.ofNullable(spatial.findIslandAtBlock(world, blockX, blockZ));
        UUID prevId = playerCurrentIsland.get(player.getUniqueId());
        UUID nextId = nextOpt.map(Island::id).orElse(null);

        if (prevId != null && prevId.equals(nextId)) {
            return true;
        }

        if (nextOpt.isPresent()) {
            Island next = nextOpt.get();
            if (!next.membership().isTrusted(player.getUniqueId()) && !hasBypass(player)) {
                if (next.membership().isBanned(player.getUniqueId())) {
                    messages.send(player, "protection.visitor-banned");
                    return false;
                }
                if (!next.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)) {
                    messages.send(player, "protection.visitors-disabled");
                    return false;
                }
            }
            IslandEnterEvent enter = new IslandEnterEvent(next, player);
            PaperRuntime.callEvent(enter);
            if (enter.isCancelled()) {
                return false;
            }
        }

        if (nextOpt.isEmpty()
                && prevId != null
                && protectionConfig.get().restrictPlayerMovement()
                && !hasBypass(player)) {
            messages.send(player, "protection.boundary-blocked");
            return false;
        }

        Island leftIsland = null;
        if (prevId != null) {
            leftIsland = spatial.getIslandById(prevId).orElse(null);
            if (leftIsland != null) {
                PaperRuntime.callEvent(new IslandLeaveEvent(leftIsland, player));
            }
        }

        if (nextOpt.isPresent()) {
            Island entered = nextOpt.get();
            playerCurrentIsland.put(player.getUniqueId(), nextId);
            spatial.updatePlayerPresence(player.getUniqueId(), nextId);
            if (geometryService != null) {
                geometryService.touchActivity(entered);
            }
            BorderColor borderColor = resolveEffectiveBorderColor(player.getUniqueId());
            VisualService currentVisuals = visuals.get();
            if (currentVisuals != null) {
                if (borderColor != null && borderColor != BorderColor.OFF) {
                    currentVisuals.borders().applyBorder(player, entered, borderColor);
                } else {
                    currentVisuals.borders().clearBorder(player);
                }
            }
            sendTransitionNotice(player, "island.enter", entered);
        } else {
            playerCurrentIsland.remove(player.getUniqueId());
            spatial.updatePlayerPresence(player.getUniqueId(), null);
            VisualService currentVisuals = visuals.get();
            if (currentVisuals != null) {
                currentVisuals.borders().clearBorder(player);
            }
            if (leftIsland != null) {
                sendTransitionNotice(player, "island.leave", leftIsland);
            }
        }
        return true;
    }

    private void sendTransitionNotice(Player player, String messageKey, Island island) {
        if (lifecycleConfig == null) {
            return;
        }
        String mode = lifecycleConfig.get().enterExitDisplayMode();
        if (mode == null || mode.equalsIgnoreCase("NONE")) {
            return;
        }
        String ownerName = playerData != null
                ? playerData.resolveName(island.owner())
                : island.owner().toString().substring(0, 8);
        String label = island.identity().name() != null && !island.identity().name().isBlank()
                ? island.identity().name()
                : ownerName;
        Component rendered = messages.render(
                player.locale(),
                messageKey,
                Placeholder.unparsed("island", label),
                Placeholder.unparsed("owner", ownerName)
        );
        switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "CHAT" -> player.sendMessage(rendered);
            case "TITLE" -> {
                CoreConfig.PlayerLifecycleSection lc = lifecycleConfig.get();
                String subKey = messageKey + "-subtitle";
                Component sub = messages.hasKey(player.locale(), subKey)
                        ? messages.render(player.locale(), subKey,
                                Placeholder.unparsed("island", label),
                                Placeholder.unparsed("owner", ownerName))
                        : Component.empty();
                player.showTitle(Title.title(
                        rendered,
                        sub,
                        Title.Times.times(
                                Duration.ofMillis(Math.max(0, lc.enterTitleFadeInMs())),
                                Duration.ofMillis(Math.max(0, lc.enterTitleStayMs())),
                                Duration.ofMillis(Math.max(0, lc.enterTitleFadeOutMs()))
                        )));
            }
            default -> player.sendActionBar(rendered);
        }
    }

    private boolean hasBypass(Player player) {
        return helper != null ? helper.hasEffectiveBypass(player) : player.hasPermission(BYPASS_PERMISSION);
    }
}
