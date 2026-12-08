package com.aether.sky.addon.warps;

import com.aether.common.MoneyParser;
import com.aether.config.paper.MessageBundle;
import com.aether.runtime.PaperMaterials;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;

import static com.aether.sky.addon.warps.WarpsPermissions.*;

public final class WarpService implements Listener {
    enum Field {
        NAME(MANAGE), MOVE(MANAGE), CATEGORY(MANAGE), DESC(WarpsPermissions.DESC), ICON(WarpsPermissions.ICON),
        PUBLIC(WarpsPermissions.PUBLIC), LOCK(ACCESS), COST(WarpsPermissions.COST), PASSWORD(ACCESS), WHITELIST(ACCESS);

        final String permission;
        Field(String permission) { this.permission = permission; }
    }

    private static final NamespacedKey SYNC = key("sync");
    private final AetherSkyProvider api;
    private final Supplier<WarpsConfig> config;
    private final MessageBundle messages;
    private final AetherScheduler scheduler;
    private final WarpRepository repository;
    private final IslandActivityFilter activity;
    private final WarpDirectory directory;
    private final WarpTeleportCoordinator teleports;
    private final WarpSponsorService sponsor;
    private volatile boolean closed;

    WarpService(AetherSkyProvider api, Supplier<WarpsConfig> config, MessageBundle messages, AetherScheduler scheduler) {
        this.api = api;
        this.config = config;
        this.messages = messages;
        this.scheduler = scheduler;
        repository = new WarpRepository(api.database());
        activity = new IslandActivityFilter(api.players());
        directory = new WarpDirectory(this, activity);
        teleports = new WarpTeleportCoordinator(this);
        sponsor = new WarpSponsorService(this);
    }

    AetherSkyProvider api() { return api; }
    MessageBundle messages() { return messages; }
    private com.aether.dialog.DeclarativeDialogHost dialogs;
    void dialogs(com.aether.dialog.DeclarativeDialogHost dialogs) { this.dialogs = dialogs; }
    com.aether.dialog.DeclarativeDialogHost dialogs() { return dialogs; }
    WarpsConfig config() { return config.get(); }
    AetherScheduler scheduler() { return scheduler; }
    WarpRepository repository() { return repository; }
    WarpDirectory directory() { return directory; }
    WarpTeleportCoordinator teleports() { return teleports; }
    WarpSponsorService sponsor() { return sponsor; }
    boolean closed() { return closed; }
    static NamespacedKey key(String name) { return new NamespacedKey("as_warps", name); }

    AutoCloseable initialize() throws java.sql.SQLException {
        repository.initialize();
        activity.seed();
        directory.refreshTop();
        return api.syncBus().subscribeCustom(SYNC, this::receive);
    }

    void reload() {
        activity.reset();
        directory.refreshTop();
    }

    void tick() {
        repository.expireSponsors(Instant.now());
        repository.flush().thenAccept(this::publishVisits).exceptionally(error -> {
            log("Could not flush warp visits", error);
            return null;
        });
        directory.refreshTop();
    }

    void close() {
        closed = true;
        teleports.close();
        repository.close().thenAccept(this::publishVisits).join();
    }

    private void publishVisits(java.util.Set<UUID> ids) {
        for (UUID id : ids) {
            WarpRecord warp = get(id);
            if (warp != null) publish(warp.islandId(), null, "VISIT_INC:" + id + ":" + warp.visits());
        }
    }

    public WarpRecord get(UUID id) { return repository.get(id); }
    public WarpRecord find(UUID island, String name) { return repository.find(island, name); }
    public List<WarpRecord> listWarps(UUID island) { return repository.island(island).stream().sorted(WarpDirectory.NAME).toList(); }
    public int countWarps(UUID island) { return repository.count(island); }
    List<WarpRecord> favorites(UUID player) {
        return repository.favorites(player).stream().map(this::get).filter(Objects::nonNull).sorted(WarpDirectory.NAME).toList();
    }

    Island island(UUID id) { return api.spatial().getIslandById(id).orElse(null); }
    Island own(Player player) { return api.contextResolver().resolveForPlayer(player).orElse(null); }

    WarpRecord named(String player, String warp) {
        return api.players().resolveUuid(player).flatMap(api.contextResolver()::resolveForOffline)
                .map(island -> find(island.id(), warp)).orElse(null);
    }

    WarpRecord uniquePublic(UUID viewer, String name) {
        String normalized = WarpRecord.norm(name);
        WarpRecord match = null;
        for (UUID id : repository.namedPublic(normalized)) {
            WarpRecord warp = get(id);
            if (warp == null || !warp.normName().equals(normalized) || !directory.visible(viewer, warp)) continue;
            if (match != null) return null;
            match = warp;
        }
        return match;
    }

    boolean manages(Player actor, Island island, String permission) {
        return island != null && actor.hasPermission(permission) && (api.isBypassing(actor)
                || actor.getUniqueId().equals(island.owner())
                || island.permissions().hasPermission(actor.getUniqueId(), BuiltInPermissions.MANAGE_SETTINGS));
    }

    int quota(Player actor, Island island) {
        return api.isBypassing(actor) || actor.hasPermission(SkyPermissions.BYPASS_LIMITS) ? 0
                : api.quotas().resolveQuota(actor, island, "warps", "count", config().maxWarpsPerIsland());
    }

    boolean categoryAllowed(Player actor, String category) {
        if (!category.matches("[a-z0-9_-]{1,32}")) return false;
        var spec = config().directory().categories().get(category);
        return spec != null && (spec.permission().isBlank() || actor.hasPermission(spec.permission())
                || actor.hasPermission(CATEGORY_ALL));
    }

    CompletableFuture<String> create(Player actor, Island island, String rawName, String category) {
        if (!manages(actor, island, MANAGE)) return result("no-permission");
        if (!categoryAllowed(actor, category)) return result("category-invalid");
        String name;
        try { name = validatedName(rawName); }
        catch (IllegalArgumentException ex) { return result(ex.getMessage()); }
        Location at = actor.getLocation();
        if (!inIsland(island, at)) return result("out-of-bounds");
        int quota = quota(actor, island);
        if (quota > 0 && countWarps(island.id()) >= quota) return result("quota");
        if (find(island.id(), name) != null) return result("duplicate");
        Instant now = Instant.ofEpochMilli(System.currentTimeMillis());
        var warp = new WarpRecord(UUID.randomUUID(), island.id(), name, WarpRecord.norm(name), category,
                null, null, IslandPoint.of(at), false, false, null, false, 0, 0, null, now, now);
        var event = new WarpPreSetEvent(WarpPreSetEvent.OperationType.CREATE, island, actor, name, at,
                config().economy().createWarpCost());
        fire(event);
        if (event.isCancelled()) return result("cancelled");
        return chargeThen(actor, island, "create", event.cost(), () -> repository.insert(warp, quota))
                .thenApply(status -> {
                    if (status.equals("saved")) {
                        audit(api.auditLog().record(island.id(), AuditAction.WARP_CREATE, actor.getUniqueId(), null,
                                "name=" + name + ", cat=" + category + ", id=" + warp.id()));
                        upserted(warp);
                    }
                    return status.equals("changed") ? "quota" : status;
                });
    }

    CompletableFuture<String> edit(Player actor, WarpRecord before, Map<Field, String> changes) {
        if (before == null) return result("not-found-v2");
        if (!current(before)) return result("changed");
        Island island = island(before.islandId());
        var draft = new Draft(before);
        try {
            for (var entry : changes.entrySet()) {
                Field field = entry.getKey();
                if (!manages(actor, island, field.permission)) return result("no-permission");
                draft.apply(field, entry.getValue(), actor, island);
            }
        } catch (IllegalArgumentException ex) {
            return result(ex.getMessage());
        }
        WarpRecord after = draft.build();
        if (after.equals(before)) return result("saved");
        var event = new WarpPreSetEvent(draft.operation, island, actor, after.name(),
                draft.operation == WarpPreSetEvent.OperationType.MOVE ? actor.getLocation()
                        : Bukkit.getServer() == null ? null : after.point().toLocation(), draft.cost);
        fire(event);
        if (event.isCancelled()) return result("cancelled");
        return chargeThen(actor, island, draft.operation.name().toLowerCase(Locale.ROOT), event.cost(),
                () -> repository.update(before, after)).thenApply(status -> {
                    if (status.equals("saved")) {
                        upserted(after);
                        if (changes.keySet().stream().anyMatch(field -> switch (field) {
                            case PUBLIC, LOCK, COST, PASSWORD, WHITELIST -> true;
                            default -> false;
                        })) {
                            customAudit(after, actor.getUniqueId(), "access", "public=" + after.isPublic()
                                    + ", locked=" + after.locked() + ", costScaled=" + after.visitCostScaled()
                                    + ", whitelist=" + after.whitelistEnabled() + ", password=" + after.hasPassword());
                        }
                        if (draft.operation != WarpPreSetEvent.OperationType.UPDATE_META) {
                            customAudit(after, actor.getUniqueId(), "update", "op=" + draft.operation);
                        }
                    }
                    return status;
                });
    }

    CompletableFuture<String> password(Player actor, WarpRecord before, String password) {
        if (before == null) return result("not-found-v2");
        if (!manages(actor, island(before.islandId()), ACCESS)) return result("no-permission");
        if (password.isBlank()) return edit(actor, before, Map.of(Field.PASSWORD, ""));
        return CompletableFuture.supplyAsync(() -> WarpPasswordCodec.encode(password), api.executors().compute())
                .handle((encoded, error) -> {
                    if (error != null) return result("password-invalid");
                    var future = new CompletableFuture<String>();
                    runOnPlayer(actor, () -> edit(actor, before, Map.of(Field.PASSWORD, encoded))
                            .whenComplete((status, failure) -> {
                                if (failure == null) future.complete(status);
                                else future.completeExceptionally(failure);
                            }), () -> future.complete("cancelled"));
                    return future;
                }).thenCompose(future -> future);
    }

    CompletableFuture<String> whitelist(Player actor, WarpRecord warp, String target, boolean add) {
        if (warp == null) return result("not-found-v2");
        UUID player = api.players().resolveUuid(target).orElse(null);
        if (player == null) {
            try { player = UUID.fromString(target); }
            catch (IllegalArgumentException ex) { return result("player-unknown"); }
        }
        return whitelist(actor, warp, player, add);
    }

    CompletableFuture<String> whitelist(Player actor, WarpRecord warp, UUID player, boolean add) {
        if (warp == null) return result("not-found-v2");
        if (!manages(actor, island(warp.islandId()), ACCESS)) return result("no-permission");
        return repository.setRelation(false, player, warp.id(), add).thenApply(present -> {
            publish(warp.islandId(), player, "WL_SYNC:" + warp.id() + ":" + player + ":" + (present ? 1 : 0));
            customAudit(warp, actor.getUniqueId(), "access", "whitelist=" + player + ", present=" + present);
            return "saved";
        });
    }

    CompletableFuture<String> favorite(Player actor, WarpRecord warp) {
        if (!actor.hasPermission(FAVORITE)) return result("no-permission");
        if (warp == null) return result("not-found-v2");
        UUID player = actor.getUniqueId();
        if (!repository.favorites(player).contains(warp.id()) && !directory.visible(player, warp)) return result("not-found-v2");
        return repository.setRelation(true, player, warp.id(), null).thenApply(present -> {
            invalidate(warp.islandId(), player);
            publish(warp.islandId(), player, "FAV_SYNC:" + player + ":" + warp.id() + ":" + (present ? 1 : 0));
            return present ? "favorite-added" : "favorite-removed";
        });
    }

    CompletableFuture<String> delete(Player player, WarpRecord warp) {
        if (warp == null) return result("not-found-v2");
        if (!manages(player, island(warp.islandId()), MANAGE)) return result("no-permission");
        return moderate(player.getUniqueId(), warp, "delete");
    }

    CompletableFuture<String> moderate(UUID actor, WarpRecord warp, String operation) {
        if (warp == null) return result("not-found-v2");
        if (operation.equals("delete")) {
            return repository.delete(warp.id(), false).thenApply(removed -> {
                if (!removed) return "not-found-v2";
                audit(api.auditLog().record(warp.islandId(), AuditAction.WARP_DELETE, actor, null,
                        "name=" + warp.name() + ", id=" + warp.id()));
                directory.refreshTop();
                invalidate(warp.islandId(), null);
                publish(warp.islandId(), null, "WARP_DELETE:" + warp.id());
                return "deleted-v2";
            });
        }
        Draft draft = new Draft(warp);
        switch (operation) {
            case "unpublish" -> draft.published = false;
            case "unsponsor" -> draft.sponsored = null;
            case "clearmeta" -> { draft.description = null; draft.icon = null; }
            default -> throw new IllegalArgumentException(operation);
        }
        WarpRecord after = draft.build();
        if (after.equals(warp)) return result("saved");
        return repository.update(warp, after).thenApply(written -> {
            if (!written) return "changed";
            upserted(after);
            customAudit(after, actor, operation.equals("unsponsor") ? "sponsor" : "access", "op=" + operation);
            return "saved";
        });
    }

    WarpRecord sponsored(WarpRecord warp, Instant until) {
        Draft draft = new Draft(warp);
        draft.sponsored = until;
        return draft.build();
    }

    boolean current(WarpRecord before) {
        WarpRecord current = get(before.id());
        return current != null && current.updatedAt().equals(before.updatedAt());
    }

    private boolean inIsland(Island island, Location location) {
        return location.getWorld() != null && api.spatial().getIslandAt(location)
                .filter(found -> found.id().equals(island.id())).isPresent();
    }

    EconomyService.ChargeRequest chargeRequest(Island island, Player actor, String action, double cost) {
        return new EconomyService.ChargeRequest("as_warps:" + action, island, actor.getUniqueId(), null,
                MoneyMath.toScaled(cost), null, api.isBypassing(actor), true, null);
    }

    CompletableFuture<String> chargeThen(Player actor, Island island, String action, double cost,
                                         Supplier<CompletableFuture<Boolean>> write) {
        if (closed) return result("cancelled");
        if (!Double.isFinite(cost) || cost < 0) return result("amount-invalid");
        EconomyService economy = api.economy();
        EconomyService.ChargeResult charge;
        try {
            charge = economy.charge(chargeRequest(island, actor, action, cost));
        } catch (RuntimeException error) {
            log("Failed to charge warp operation " + action, error);
            return result("operation-failed");
        }
        if (!charge.isOk()) return result(switch (charge.status()) {
            case INSUFFICIENT_FUNDS -> "funds";
            case BANK_NO_PERMISSION -> "bank-no-permission-v2";
            case ECONOMY_UNAVAILABLE -> "economy-unavailable-v2";
            default -> "operation-failed";
        });
        return CompletableFuture.completedFuture(null).thenCompose(_ -> write.get()).handle((written, error) -> {
            if (error == null && written) return "saved";
            if (charge.receipt() != null && charge.receipt().hasCharge()) {
                try { economy.refund(charge.receipt(), "warp-write-failed"); }
                catch (RuntimeException refundError) { log("Warp operation refund failed for " + actor.getUniqueId(), refundError); }
            }
            if (error != null) log("Failed to persist warp operation " + action, error);
            return error == null ? "changed" : "operation-failed";
        });
    }

    void upserted(WarpRecord warp) {
        invalidate(warp.islandId(), null);
        publish(warp.islandId(), null, "WARP_UPSERT:" + warp.id());
    }

    void customAudit(WarpRecord warp, UUID actor, String action, String detail) {
        audit(api.auditLog().recordCustom(warp.islandId(), key(action), actor, null, "name=" + warp.name() + ", " + detail));
    }

    private void audit(CompletableFuture<Void> future) {
        future.exceptionally(error -> { log("Could not record warp audit", error); return null; });
    }

    private void publish(UUID island, UUID player, String payload) {
        api.syncBus().publishCustom(SYNC, island, player, payload)
                .exceptionally(error -> { log("Warp sync publish failed", error); return null; });
    }

    private void receive(ClusterSyncBus.CustomSyncMessage message) {
        if (closed || api.syncBus().nodeId().equals(message.sourceNode()) || message.payload() == null) return;
        String[] parts = message.payload().split(":", -1);
        if (parts.length < 2) return;
        try {
            UUID id = UUID.fromString(parts[1]);
            CompletableFuture<Void> update = switch (parts[0]) {
                case "WARP_UPSERT", "WARP_DELETE", "VISIT_INC" -> repository.reload(id);
                case "ISLAND_PURGE" -> repository.evictIsland(id);
                case "FAV_SYNC" -> parts.length == 4 ? repository.reloadRelation(true, id, UUID.fromString(parts[2])) : null;
                case "WL_SYNC" -> parts.length == 4 ? repository.reloadRelation(false, UUID.fromString(parts[2]), id) : null;
                default -> null;
            };
            if (update != null) update.thenRun(() -> {
                if ("ISLAND_PURGE".equals(parts[0]) || "WARP_DELETE".equals(parts[0])) directory.refreshTop();
                invalidate(message.islandId(), message.targetPlayerId());
            }).exceptionally(error -> { log("Warp sync reload failed", error); return null; });
        } catch (IllegalArgumentException ignored) {
        }
    }

    void invalidate(UUID island, UUID player) {
        var placeholders = api.placeholders();
        if (island != null) placeholders.invalidateIsland(island, "warps");
        if (player != null) placeholders.invalidatePlayer(player, "warps_fav");
        placeholders.invalidateGlobal("warps_dir");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void islandDeleted(IslandPostDeleteEvent event) {
        if (event.island() != null) purgeIsland(event.island().id());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void islandReset(IslandPostResetEvent event) {
        if (event.island() != null) purgeIsland(event.island().id());
    }

    private void purgeIsland(UUID id) {
        activity.invalidate(id);
        repository.delete(id, true).thenRun(() -> {
            directory.refreshTop();
            invalidate(id, null);
            publish(id, null, "ISLAND_PURGE:" + id);
        }).exceptionally(error -> { log("Could not purge warps for island " + id, error); return null; });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        activity.join(player.getUniqueId());
        Island island = own(player);
        if (island != null) activity.invalidate(island.id());
        api.placeholders().invalidateGlobal("warps_dir");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        activity.quit(player.getUniqueId());
        Island island = own(player);
        if (island != null) activity.invalidate(island.id());
        teleports.quit(player.getUniqueId());
        api.placeholders().invalidateGlobal("warps_dir");
    }

    static void fire(Event event) {
        if (Bukkit.getServer() != null) Bukkit.getPluginManager().callEvent(event);
    }

    void runOnPlayer(Player player, Runnable action, Runnable retired) {
        if (Bukkit.getServer() == null) action.run();
        else if (api.plugin().isEnabled()) scheduler.runHereOrForEntity(player, action, retired);
        else if (retired != null) retired.run();
    }

    void log(String message, Throwable error) {
        api.plugin().getLogger().log(Level.WARNING, message, error);
    }

    static CompletableFuture<String> result(String message) { return CompletableFuture.completedFuture(message); }

    private static String validatedName(String raw) {
        String name = raw.strip();
        if (name.isEmpty() || name.length() > 64 || WarpRecord.norm(name).length() > 64
                || name.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw new IllegalArgumentException("name-invalid");
        }
        return name;
    }

    private final class Draft {
        private final WarpRecord original;
        private String name, category, description, icon, password;
        private IslandPoint point;
        private boolean published, locked, whitelist;
        private long fee;
        private Instant sponsored;
        private double cost;
        private WarpPreSetEvent.OperationType operation = WarpPreSetEvent.OperationType.UPDATE_META;

        Draft(WarpRecord original) {
            this.original = original;
            name = original.name(); category = original.category(); description = original.description();
            icon = original.iconSpec(); password = original.passwordHash(); point = original.point();
            published = original.isPublic(); locked = original.locked(); whitelist = original.whitelistEnabled();
            fee = original.visitCostScaled(); sponsored = original.sponsoredUntil();
        }

        void apply(Field field, String raw, Player actor, Island island) {
            var costs = config().economy();
            switch (field) {
                case NAME -> {
                    name = validatedName(raw);
                    WarpRecord existing = find(island.id(), name);
                    if (existing != null && !existing.id().equals(original.id())) throw new IllegalArgumentException("duplicate");
                    if (!name.equals(original.name())) {
                        operation = WarpPreSetEvent.OperationType.RENAME;
                        cost += costs.renameWarpCost();
                    }
                }
                case MOVE -> {
                    Location location = actor.getLocation();
                    if (!inIsland(island, location)) throw new IllegalArgumentException("out-of-bounds");
                    point = IslandPoint.of(location);
                    operation = WarpPreSetEvent.OperationType.MOVE;
                    cost += costs.moveWarpCost();
                }
                case CATEGORY -> {
                    category = WarpRecord.norm(raw);
                    if (!categoryAllowed(actor, category)) throw new IllegalArgumentException("category-invalid");
                }
                case DESC -> {
                    description = null;
                    if (!raw.isBlank()) {
                        SafeProfile profile = actor.hasPermission(DESC_COLOR) ? SafeProfile.COLOR_BASIC : SafeProfile.PLAIN;
                        var parsed = SafeMiniMessage.parseAndValidate(profile, raw, 1, config().directory().maxDescriptionLength(), 256);
                        if (!parsed.isOk()) throw new IllegalArgumentException("desc-invalid");
                        description = profile == SafeProfile.PLAIN
                                ? net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(parsed.text().plain())
                                : parsed.text().raw();
                        if (description.length() > 256) throw new IllegalArgumentException("desc-invalid");
                    }
                    if (!Objects.equals(description, original.description())) cost += costs.setDescCost();
                }
                case ICON -> {
                    icon = null;
                    if (!raw.isBlank()) {
                        boolean head = raw.regionMatches(true, 0, "head:", 0, 5);
                        Material material = head ? Material.PLAYER_HEAD : PaperMaterials.find(raw);
                        if (material == null || material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR
                                || (Bukkit.getServer() != null && (material.isAir() || !material.isItem()))
                                || config().directory().blockedIconMaterials().stream().anyMatch(item ->
                                item.equalsIgnoreCase(material.name()) || item.equalsIgnoreCase(material.key().asString()))) {
                            throw new IllegalArgumentException("icon-invalid");
                        }
                        icon = head ? "player:" + api.players().resolveUuid(raw.substring(5).strip())
                                .orElseThrow(() -> new IllegalArgumentException("player-unknown")) : material.name();
                    }
                    if (!Objects.equals(icon, original.iconSpec())) cost += costs.setIconCost();
                }
                case PUBLIC -> {
                    published = toggle(raw, published);
                    if (published && !config().allowPublicWarps()) throw new IllegalArgumentException("public-disabled");
                }
                case LOCK -> locked = toggle(raw, locked);
                case COST -> {
                    var amount = MoneyParser.parse(raw, 0, 0, MoneyMath.toScaled(costs.visitFee().maxCost()));
                    if (MoneyParser.isRelative(raw) || !amount.valid() || amount.amount() > 0 && !costs.visitFee().enabled()) {
                        throw new IllegalArgumentException("amount-invalid");
                    }
                    fee = amount.amount();
                }
                case PASSWORD -> password = raw.isEmpty() ? null : raw;
                case WHITELIST -> whitelist = toggle(raw, whitelist);
            }
        }

        WarpRecord build() {
            WarpRecord after = new WarpRecord(original.id(), original.islandId(), name, WarpRecord.norm(name), category,
                    description, icon, point, published, locked, password, whitelist, fee, original.visits(), sponsored,
                    original.createdAt(), original.updatedAt());
            if (after.equals(original)) return original;
            return new WarpRecord(after.id(), after.islandId(), name, after.normName(), category, description, icon, point,
                    published, locked, password, whitelist, fee, after.visits(), sponsored, after.createdAt(),
                    Instant.ofEpochMilli(Math.max(System.currentTimeMillis(), original.updatedAt().toEpochMilli() + 1)));
        }
    }

    private static boolean toggle(String raw, boolean previous) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "", "toggle" -> !previous;
            case "on", "true" -> true;
            case "off", "false" -> false;
            default -> throw new IllegalArgumentException("toggle-invalid");
        };
    }
}
