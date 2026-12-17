package com.aether.sky.addon.advancements;

import com.aether.action.Action;
import com.aether.action.ActionKeys;
import com.aether.action.ActionResult;
import com.aether.action.ActionType;
import com.aether.action.ConditionType;
import com.aether.action.EvalContext;
import com.aether.action.meta.ParamSpec;
import com.aether.action.meta.ParamType;
import com.aether.advancement.AdvancementService;
import com.aether.action.delivery.PreparedReward;
import com.aether.objective.SampleResult;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.TxChannel;
import com.aether.item.RegistryKeys;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.TypeRegistry;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandExpelEvent;
import com.aether.sky.api.event.IslandInviteEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandLevelChangeEvent;
import com.aether.sky.api.event.IslandMemberJoinEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandSizeChangeEvent;
import com.aether.sky.api.event.IslandTransferOwnerEvent;
import com.aether.sky.api.island.Island;
import com.aether.trigger.TriggerService;
import com.aether.trigger.action.TriggerActionLibrary;
import com.aether.trigger.bus.TriggerBus;
import com.aether.trigger.meta.TriggerType;
import com.aether.trigger.scope.ScopeType;
import com.aether.trigger.variable.VariableResolver;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

final class IslandAdvancementBridge implements Listener {
    static final String HAS_ISLAND = "sky:has_island";
    static final String LEVEL = "sky:island_level";
    static final String CREATE = "sky:island_create";
    static final String INVITE = "sky:island_invite";
    static final String JOIN = "sky:member_join";
    static final String ENTER = "sky:enter_island";
    static final String LEAVE = "sky:leave_island";
    static final String SIZE = "sky:size_change";
    static final String TRANSFER = "sky:transfer_owner";
    static final String BIOME_CHANGE = "sky:biome_change";

    private static final List<String> CORE_CHANNELS = List.of(
            HAS_ISLAND, LEVEL, CREATE, INVITE, JOIN, ENTER, LEAVE, SIZE, TRANSFER
    );

    private final AetherSkyProvider api;
    private final @Nullable AdvancementService engine;
    private final SkyIslandScopeProvider scopes;
    private final SkyTeamAdvancementPolicy teamPolicy;
    private final TriggerService triggers;
    private final TriggerBus bus;
    private final Function<UUID, @Nullable Player> playerLookup;
    private final Supplier<Collection<? extends Player>> onlinePlayers;
    private final Predicate<Player> regionOwned;
    private final Supplier<@Nullable EconomyLedgerService> ledgerSupplier;
    private final ConcurrentHashMap<UUID, Long> observedLevels = new ConcurrentHashMap<>();
    private volatile Iterator<? extends Player> levelSample = Collections.emptyIterator();

    IslandAdvancementBridge(
            AetherSkyProvider api,
            @Nullable AdvancementService engine,
            SkyIslandScopeProvider scopes,
            SkyTeamAdvancementPolicy teamPolicy
    ) {
        this(
                api,
                engine,
                scopes,
                teamPolicy,
                TriggerService.sharedOrLocal(api.plugin()),
                id -> Bukkit.getServer() == null ? null : Bukkit.getPlayer(id),
                () -> Bukkit.getServer() == null ? List.of() : Bukkit.getOnlinePlayers(),
                player -> Bukkit.getServer() != null && Bukkit.isOwnedByCurrentRegion(player),
                () -> com.aether.runtime.hub.AetherServices.find(api.plugin(), EconomyLedgerService.class)
        );
    }

    IslandAdvancementBridge(
            AetherSkyProvider api,
            @Nullable AdvancementService engine,
            SkyIslandScopeProvider scopes,
            SkyTeamAdvancementPolicy teamPolicy,
            TriggerService triggers,
            Function<UUID, @Nullable Player> playerLookup,
            Supplier<Collection<? extends Player>> onlinePlayers,
            Predicate<Player> regionOwned,
            Supplier<@Nullable EconomyLedgerService> ledgerSupplier
    ) {
        this.api = Objects.requireNonNull(api, "api");
        this.engine = engine;
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.teamPolicy = Objects.requireNonNull(teamPolicy, "teamPolicy");
        this.triggers = Objects.requireNonNull(triggers, "triggers");
        this.bus = triggers.bus();
        this.playerLookup = Objects.requireNonNull(playerLookup, "playerLookup");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
        this.regionOwned = Objects.requireNonNull(regionOwned, "regionOwned");
        this.ledgerSupplier = Objects.requireNonNull(ledgerSupplier, "ledgerSupplier");
    }

    void bind(AddonContext ctx, Plugin hostPlugin) {
        var channels = bus.registrar(hostPlugin);
        registerCoreChannels(ctx, channels);
        ctx.onCleanup(triggers.variables().register(hostPlugin, "sky", new SkyVariableResolver(), skyVariableDescriptions()));
        ctx.onCleanup(triggers.scopes().register(hostPlugin, scopes));

        var actions = triggers.actions().registry();
        ctx.onCleanup(actions.register(ActionType.reward(ActionKeys.of("aethersky", "sky_bank"), this::bankReward,
                ParamSpec.decimal("amount", true, 100.0, 0.01, null),
                ParamSpec.of("currency", ParamType.CURRENCY, false))));
        ctx.onCleanup(actions.register(ConditionType.of(ActionKeys.of("aethersky", "sky_own_island"), "skyblock",
                this::onOwnIslandCondition)));
        ctx.onCleanup(actions.register(ConditionType.of(ActionKeys.of("aethersky", "sky_role"), "skyblock",
                this::roleCondition,
                ParamSpec.select("role", true, List.of("owner", "admin", "member", "coop"), "owner"))));
        ctx.onCleanup(actions.register(ConditionType.of(ActionKeys.of("aethersky", "sky_member_count"), "skyblock",
                this::memberCountCondition,
                ParamSpec.string("expr", true))));
        ctx.onCleanup(actions.register(ConditionType.of(ActionKeys.of("aethersky", "sky_is_visitor"), "skyblock",
                this::isVisitorCondition)));

        if (engine != null) {
            ctx.onCleanup(engine.teamPolicies().register(hostPlugin, teamPolicy));
            ctx.onCleanup(engine.objectives().registerStateful(hostPlugin, HAS_ISLAND, (player, _) ->
                    scopes.memberIsland(player.getUniqueId()) == null ? null : new SampleResult(1, Map.of())));
            ctx.onCleanup(engine.objectives().registerStateful(hostPlugin, LEVEL, (player, _) -> samplePlayerLevel(player)));
        }
        ctx.onCleanup(() -> {
            observedLevels.clear();
            levelSample = Collections.emptyIterator();
        });
    }

    AutoCloseable declareChannel(Plugin hostPlugin, String channel) {
        if (BIOME_CHANGE.equals(channel)) {
            return bus.registrar(hostPlugin).register(TriggerType.builder(BIOME_CHANGE, "skyblock")
                    .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL)
                    .facts(Map.of("biome", "string")).build());
        }
        return bus.registrar(hostPlugin).declare(channel);
    }

    private void registerCoreChannels(AddonContext ctx, com.aether.trigger.bus.TriggerChannelRegistrar channels) {
        ctx.onCleanup(channels.register(TriggerType.builder(HAS_ISLAND, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_STATEFUL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(LEVEL, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_ALL).facts(Map.of("level", "number")).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(CREATE, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(INVITE, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(JOIN, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(ENTER, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(LEAVE, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(SIZE, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_ALL).facts(Map.of("size", "number")).build()));
        ctx.onCleanup(channels.register(TriggerType.builder(TRANSFER, "skyblock")
                .owner("aethersky").modes(TriggerType.MODE_INCREMENTAL).build()));
    }

    boolean hasDemand(String channel) {
        return bus.demand(channel) > 0;
    }

    @Nullable Player findOnlinePlayer(UUID playerId) {
        return playerLookup.apply(playerId);
    }

    // Intentionally ignore IslandCoopChangeEvent: temporary coop players are excluded from ISLAND scope membership.

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCreate(IslandPostCreateEvent event) {
        UUID islandId = event.island().id();
        UUID owner = event.island().owner();
        Player player = playerLookup.apply(owner);
        if (player != null) {
            publish(HAS_ISLAND, player, islandId, Map.of());
            publish(CREATE, player, islandId, Map.of());
        }
        triggers.scopes().notifyMemberJoined(ScopeType.ISLAND, islandId, owner);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(IslandMemberJoinEvent event) {
        UUID islandId = event.island().id();
        Player player = playerLookup.apply(event.playerId());
        if (player != null) {
            publish(HAS_ISLAND, player, islandId, Map.of());
            publish(JOIN, player, islandId, Map.of());
        }
        triggers.scopes().notifyMemberJoined(ScopeType.ISLAND, islandId, event.playerId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLeave(IslandMemberLeaveEvent event) {
        triggers.scopes().notifyMemberLeft(ScopeType.ISLAND, event.island().id(), event.playerId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExpel(IslandExpelEvent event) {
        triggers.scopes().notifyMemberLeft(ScopeType.ISLAND, event.island().id(), event.targetId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onReset(IslandPostResetEvent event) {
        UUID islandId = event.island().id();
        observedLevels.remove(islandId);
        triggers.scopes().notifyScopeReset(ScopeType.ISLAND, islandId);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDelete(IslandPostDeleteEvent event) {
        UUID islandId = event.island().id();
        observedLevels.remove(islandId);
        triggers.scopes().notifyScopeDeleted(ScopeType.ISLAND, islandId);
        UUID owner = event.island().owner();
        triggers.scopes().notifyMemberLeft(ScopeType.ISLAND, islandId, owner);
        for (var member : event.island().membership().members()) {
            if (!member.playerId().equals(owner)) {
                triggers.scopes().notifyMemberLeft(ScopeType.ISLAND, islandId, member.playerId());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLevelChange(IslandLevelChangeEvent event) {
        publishLevel(event.island().id(), event.newLevel());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnter(IslandEnterEvent event) {
        if (bus.demand(ENTER) == 0) return;
        var member = scopes.memberIsland(event.player().getUniqueId());
        publish(ENTER, event.player(), event.island().id(), Map.of("own",
                Boolean.toString(member != null && member.id().equals(event.island().id()))));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLeaveRegion(IslandLeaveEvent event) {
        if (bus.demand(LEAVE) == 0) return;
        publish(LEAVE, event.player(), event.island().id(), Map.of());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInvite(IslandInviteEvent event) {
        if (bus.demand(INVITE) == 0 || event.action() != IslandInviteEvent.Action.SEND) return;
        var actor = playerLookup.apply(event.invite().inviterId());
        if (actor != null) {
            publish(INVITE, actor, event.island().id(), Map.of("invited", event.invite().targetId().toString()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSize(IslandSizeChangeEvent event) {
        if (bus.demand(SIZE) == 0) return;
        var actor = playerLookup.apply(event.island().owner());
        if (actor != null) {
            publish(SIZE, actor, event.island().id(), Map.of(
                    "old_size", Integer.toString(event.oldSizeChunks()),
                    "size", Integer.toString(event.newSizeChunks())
            ));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTransfer(IslandTransferOwnerEvent event) {
        if (bus.demand(TRANSFER) == 0) return;
        var actor = playerLookup.apply(event.previousOwner());
        if (actor != null) {
            publish(TRANSFER, actor, event.island().id(), Map.of("new_owner", event.newOwner().toString()));
        }
    }

    void publish(String channel, Player player, UUID island, Map<String, String> facts) {
        if (bus.demand(channel) == 0) return;
        var values = new HashMap<String, String>(facts.size() + 1);
        values.putAll(facts);
        values.put("island", island.toString());
        bus.publish(channel, player, values, 1);
    }

    void sampleLevels() {
        var scanner = api.scanner();
        if (bus.demand(LEVEL) == 0 || !scanner.isAvailable()) {
            levelSample = Collections.emptyIterator();
            return;
        }
        Iterator<? extends Player> cursor = levelSample;
        if (!cursor.hasNext()) {
            cursor = List.copyOf(onlinePlayers.get()).iterator();
            levelSample = cursor;
        }
        for (int sampled = 0; sampled < 2 && cursor.hasNext(); sampled++) {
            var island = scopes.memberIsland(cursor.next().getUniqueId());
            if (island == null) continue;
            scanner.cachedLevel(island.id()).ifPresent(value -> publishLevel(island.id(), value));
        }
    }

    private void publishLevel(UUID islandId, long level) {
        if (bus.demand(LEVEL) == 0) return;
        Long before = observedLevels.put(islandId, level);
        if (before != null && before == level) return;
        var facts = Map.of("island", islandId.toString(), "level", Long.toString(level));
        for (UUID id : scopes.onlineMembers(islandId)) {
            Player member = playerLookup.apply(id);
            if (member != null) bus.publish(LEVEL, member, facts, 1);
        }
    }

    private @Nullable SampleResult samplePlayerLevel(Player player) {
        var island = scopes.memberIsland(player.getUniqueId());
        if (island == null) return null;
        var level = api.scanner().cachedLevel(island.id());
        return level.isPresent()
                ? new SampleResult(Math.max(0, level.getAsLong()),
                Map.of("island", island.id().toString(), "level", Long.toString(level.getAsLong())))
                : null;
    }

    // ---------- Conditions ----------

    private boolean onOwnIslandCondition(EvalContext eval, String arg) {
        Player actor = eval.player();
        if (actor == null) return false;
        Island island = scopes.memberIsland(actor.getUniqueId());
        if (island == null) return false;

        boolean forceActorLocation = "player".equalsIgnoreCase(arg == null ? "" : arg.trim());
        if (!forceActorLocation) {
            Object rawWorld = eval.rawVariable("world");
            String worldName = rawWorld instanceof World w ? w.getName()
                    : (rawWorld instanceof String s && !s.isEmpty() ? s : null);
            double dx = resolveCoord(eval, "x");
            double dz = resolveCoord(eval, "z");
            if (worldName != null && Double.isFinite(dx) && Double.isFinite(dz)) {
                return api.spatial().getIslandAt(worldName, (int) Math.floor(dx), (int) Math.floor(dz))
                        .filter(at -> at.id().equals(island.id()))
                        .isPresent();
            }
        }
        if (!regionOwned.test(actor)) return false;
        var location = actor.getLocation();
        if (location == null || location.getWorld() == null) return false;
        return api.spatial().getIslandAt(location.getWorld().getName(), location.getBlockX(), location.getBlockZ())
                .filter(at -> at.id().equals(island.id()))
                .isPresent();
    }

    private boolean roleCondition(EvalContext eval, String arg) {
        Player actor = eval.player();
        if (actor == null) return false;
        String expected = arg == null ? "" : arg.trim();
        if (expected.isEmpty()) return false;
        Island island = scopes.memberIsland(actor.getUniqueId());
        if (island == null) return false;
        return resolveRole(island, actor.getUniqueId()).equalsIgnoreCase(expected);
    }

    private boolean memberCountCondition(EvalContext eval, String arg) {
        Player actor = eval.player();
        if (actor == null) return false;
        Island island = scopes.memberIsland(actor.getUniqueId());
        if (island == null) return false;
        String trimmed = arg == null ? "" : arg.trim();
        if (trimmed.isEmpty()) return false;

        String op;
        String numPart;
        if (trimmed.startsWith(">=") || trimmed.startsWith("<=") || trimmed.startsWith("==") || trimmed.startsWith("!=")) {
            op = trimmed.substring(0, 2);
            numPart = trimmed.substring(2).trim();
        } else if (trimmed.startsWith(">") || trimmed.startsWith("<") || trimmed.startsWith("=")) {
            op = trimmed.substring(0, 1);
            numPart = trimmed.substring(1).trim();
        } else {
            op = ">=";
            numPart = trimmed;
        }
        double threshold = parseFiniteNumber(numPart);
        if (Double.isNaN(threshold)) return false;
        int count = SkyIslandScopeProvider.formalMemberCount(island);
        int cmp = Double.compare(count, threshold);
        return switch (op) {
            case ">=" -> cmp >= 0;
            case "<=" -> cmp <= 0;
            case "==", "=" -> cmp == 0;
            case "!=" -> cmp != 0;
            case ">" -> cmp > 0;
            case "<" -> cmp < 0;
            default -> false;
        };
    }

    private boolean isVisitorCondition(EvalContext eval, String arg) {
        Player actor = eval.player();
        return actor != null && Boolean.TRUE.equals(resolveIsVisitor(actor));
    }

    private @Nullable Boolean resolveIsVisitor(Player actor) {
        if (!regionOwned.test(actor)) return null;
        var location = actor.getLocation();
        if (location == null || location.getWorld() == null) return null;
        Island standing = api.spatial().getIslandAt(
                location.getWorld().getName(), location.getBlockX(), location.getBlockZ()).orElse(null);
        return Boolean.valueOf(standing != null
                && SkyIslandScopeProvider.eligibleIsland(standing)
                && !standing.membership().isMember(actor.getUniqueId()));
    }

    // ---------- VariableResolver("sky") backed by TypeRegistry ----------

    private record SkyVariable(
            String key,
            String type,
            boolean requiresOwnIsland,
            java.util.function.BiFunction<Player, @Nullable Island, @Nullable Object> resolver,
            SchemaDescriptor schema
    ) implements SchemaDescriptor.Described {
        SkyVariable {
            key = TypeRegistry.normalizeKey(key);
            schema = schema != null ? schema : SchemaDescriptor.builder("sky:" + key)
                    .category("sky_variable")
                    .owner("as_advancements")
                    .meta("valueType", type)
                    .meta("requiresOwnIsland", requiresOwnIsland)
                    .build();
        }
    }

    private final TypeRegistry<SkyVariable> skyVariables = createSkyVariables();

    private TypeRegistry<SkyVariable> createSkyVariables() {
        var reg = new TypeRegistry<SkyVariable>();
        regSkyVar(reg, "has_island", "boolean", false, (actor, _) -> Boolean.valueOf(scopes.memberIsland(actor.getUniqueId()) != null));
        regSkyVar(reg, "is_visitor", "boolean", false, (actor, _) -> resolveIsVisitor(actor));
        regSkyVar(reg, "current_island_owner", "string", false, (actor, _) -> resolveCurrentIslandOwner(actor));
        regSkyVar(reg, "current_island_biome", "string", false, (actor, _) -> resolveCurrentIslandBiome(actor));
        regSkyVar(reg, "island_id", "string", true, (_, island) -> island.id().toString());
        regSkyVar(reg, "island_name", "string", true, (_, island) -> island.identity().name());
        regSkyVar(reg, "island_level", "number", true, (_, island) -> {
            var level = api.scanner().cachedLevel(island.id());
            return level.isPresent() ? Long.valueOf(level.getAsLong()) : null;
        });
        regSkyVar(reg, "island_role", "string", true, (actor, island) -> resolveRole(island, actor.getUniqueId()));
        regSkyVar(reg, "member_count", "number", true, (_, island) -> Integer.valueOf(SkyIslandScopeProvider.formalMemberCount(island)));
        regSkyVar(reg, "online_members", "number", true, (_, island) -> Integer.valueOf(scopes.onlineMemberCount(island)));
        regSkyVar(reg, "island_size", "number", true, (_, island) -> Integer.valueOf(island.geometry().sizeChunks()));
        regSkyVar(reg, "on_own_island", "boolean", true, (actor, island) -> {
            if (!regionOwned.test(actor)) return null;
            var location = actor.getLocation();
            if (location == null || location.getWorld() == null) return null;
            return Boolean.valueOf(api.spatial().getIslandAt(
                            location.getWorld().getName(), location.getBlockX(), location.getBlockZ())
                    .filter(at -> at.id().equals(island.id()))
                    .isPresent());
        });
        regSkyVar(reg, "bank_balance", "number", true, (_, island) -> resolveBankBalance(island));
        return reg;
    }

    private static void regSkyVar(
            TypeRegistry<SkyVariable> reg,
            String key,
            String type,
            boolean requiresOwnIsland,
            java.util.function.BiFunction<Player, @Nullable Island, @Nullable Object> resolver
    ) {
        reg.register(key, new SkyVariable(key, type, requiresOwnIsland, resolver, null),
                "as_advancements", TypeRegistry.DEFAULT_PRIORITY, List.of());
    }

    private Map<String, String> skyVariableDescriptions() {
        var map = new java.util.LinkedHashMap<String, String>();
        for (SkyVariable v : skyVariables.values()) {
            map.put(v.key(), v.type());
        }
        return Map.copyOf(map);
    }

    private @Nullable String resolveCurrentIslandOwner(Player actor) {
        Island standing = standingIsland(actor);
        if (standing == null) return null;
        return resolveOwnerName(standing.owner());
    }

    private @Nullable String resolveCurrentIslandBiome(Player actor) {
        if (!regionOwned.test(actor)) return null;
        var location = actor.getLocation();
        if (location == null || location.getWorld() == null) return null;
        var biome = location.getWorld().getBiome(
                location.getBlockX(), location.getBlockY(), location.getBlockZ());
        return biome == null ? null : RegistryKeys.biome(biome);
    }

    private final class SkyVariableResolver implements VariableResolver {
        @Override
        public String namespace() {
            return "sky";
        }

        @Override
        public @Nullable String resolve(EvalContext context, String key) {
            Object raw = resolveRaw(context, key);
            return RegistryKeys.format(raw);
        }

        @Override
        public @Nullable Object resolveRaw(EvalContext context, String key) {
            Player actor = context.player();
            if (actor == null) return null;
            SkyVariable variable = skyVariables.find(key).orElse(null);
            if (variable == null) return null;
            Island ownIsland = null;
            if (variable.requiresOwnIsland()) {
                ownIsland = scopes.memberIsland(actor.getUniqueId());
                if (ownIsland == null) return null;
            }
            return variable.resolver().apply(actor, ownIsland);
        }
    }

    private @Nullable Island standingIsland(Player actor) {
        if (regionOwned.test(actor)) {
            var location = actor.getLocation();
            if (location != null && location.getWorld() != null) {
                return api.spatial().getIslandAt(
                        location.getWorld().getName(), location.getBlockX(), location.getBlockZ())
                        .filter(SkyIslandScopeProvider::eligibleIsland)
                        .orElse(null);
            }
        }
        return api.spatial().getCurrentIslandOf(actor.getUniqueId())
                .filter(SkyIslandScopeProvider::eligibleIsland)
                .orElse(null);
    }

    private String resolveOwnerName(UUID ownerId) {
        var players = api.players();
        if (players != null) {
            String name = players.resolveName(ownerId);
            if (name != null && !name.isBlank()) return name;
        }
        return ownerId.toString();
    }

    private static String resolveRole(Island island, UUID playerId) {
        if (island.membership().isOwner(playerId)) {
            return "owner";
        }
        return island.membership().member(playerId)
                .flatMap(member -> member.roleId() != null ? island.membership().role(member.roleId()) : Optional.empty())
                .map(role -> role.name().trim().toLowerCase(Locale.ROOT))
                .filter(name -> !name.isEmpty())
                .orElse("member");
    }

    private BigDecimal resolveBankBalance(Island island) {
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger != null) {
            CurrencySpec primary = ledger.currencies().primary();
            long minor = ledger.balanceMinor(AccountId.island(island.id()), primary.id());
            return normalizeDecimal(minor, primary.scale());
        }
        if (api.bank().isAvailable()) {
            return normalizeDecimal(api.bank().cachedBalanceScaled(island.id()), 2);
        }
        return BigDecimal.ZERO;
    }

    // ---------- Multi-currency sky_bank PreparedReward ----------

    private record BankRewardAmount(@Nullable String currencyKey, BigDecimal amount) {
        static BankRewardAmount parse(String raw) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("Missing island bank reward amount");
            }
            String[] parts = trimmed.split("\\s+");
            String currencyKey;
            BigDecimal amount;
            if (parts.length == 1) {
                currencyKey = null;
                amount = new BigDecimal(parts[0]);
            } else if (parts.length == 2) {
                currencyKey = parts[0];
                amount = new BigDecimal(parts[1]);
            } else {
                throw new IllegalArgumentException("Expected [currency] <amount>: " + raw);
            }
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("Island bank reward must be positive: " + raw);
            }
            return new BankRewardAmount(currencyKey, amount);
        }
    }

    private Action bankReward(String payload) {
        boolean dynamic = payload.indexOf('{') >= 0 || payload.indexOf('%') >= 0;
        BankRewardAmount compiled = dynamic ? null : BankRewardAmount.parse(payload);
        return new PreparedReward() {
            @Override
            public @Nullable Action prepare(EvalContext eval) {
                BankRewardAmount parsed;
                try {
                    parsed = compiled != null ? compiled : BankRewardAmount.parse(eval.expand(payload));
                } catch (IllegalArgumentException invalid) {
                    return null;
                }
                return prepareBankDeposit(eval, parsed);
            }

            @Override
            public ActionResult execute(EvalContext eval) {
                Action prepared = prepare(eval);
                return prepared == null
                        ? ActionResult.fail("SKY_BANK_UNAVAILABLE", null)
                        : prepared.execute(eval);
            }
        };
    }

    private @Nullable Action prepareBankDeposit(EvalContext eval, BankRewardAmount reward) {
        Player player = eval.player();
        if (player == null) return null;
        Island island = resolveTargetIsland(eval, player);
        if (island == null || !island.membership().isMember(player.getUniqueId())) return null;

        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null || !api.bank().isAvailable()) return null;

        CurrencySpec currency = reward.currencyKey() == null
                ? ledger.currencies().primary()
                : ledger.currencies().find(reward.currencyKey()).orElse(null);
        if (currency == null || !currency.islandBankAllowed()) return null;

        long value;
        try {
            value = reward.amount().movePointRight(currency.scale()).longValueExact();
        } catch (ArithmeticException error) {
            return null;
        }
        if (value <= 0L) return null;

        long capacity = api.bank().capacityScaled(island);
        long cap = capacity == Long.MAX_VALUE ? currency.maxBalanceMinor()
                : BigDecimal.valueOf(capacity, 2).movePointRight(currency.scale())
                .min(BigDecimal.valueOf(currency.maxBalanceMinor()))
                .setScale(0, RoundingMode.DOWN)
                .longValueExact();
        var account = AccountId.island(island.id());
        if (value > cap || ledger.balanceMinor(account, currency.id()) > cap - value) return null;

        UUID txId = eval.attachment(TriggerActionLibrary.TRANSACTION);
        var transfer = new MultiLegTransfer(
                txId == null ? UUID.randomUUID() : txId,
                TxChannel.ISLAND_BANK,
                "AS-Advancements",
                player.getUniqueId(),
                List.of(
                        new LedgerLeg(AccountId.systemMint("as-advancements"), currency.id(), -value, false, Long.MAX_VALUE),
                        new LedgerLeg(account, currency.id(), value, false, cap)
                ),
                false,
                eval.variable("node")
        );
        return _ -> ledger.executeAtomic(transfer).success()
                ? ActionResult.CONTINUE
                : ActionResult.fail("SKY_BANK_CREDIT_FAILED", null);
    }

    private @Nullable Island resolveTargetIsland(EvalContext eval, Player player) {
        UUID playerId = player.getUniqueId();
        boolean sawExplicitForeignKey = false;
        Object rawKey = eval.rawVariable("scope_key");
        if (rawKey instanceof UUID keyUuid) {
            Island byKey = scopes.activeIsland(keyUuid);
            if (byKey != null) return byKey;
            if (!keyUuid.equals(playerId)) {
                sawExplicitForeignKey = true;
            }
        }
        String scopeId = eval.variable("scope_id");
        UUID parsed = SkyIslandScopeProvider.parseIslandId(scopeId);
        if (parsed != null) {
            Island byId = scopes.activeIsland(parsed);
            if (byId != null) return byId;
            if (!parsed.equals(playerId)) {
                sawExplicitForeignKey = true;
            }
        }
        if (sawExplicitForeignKey || "ISLAND".equalsIgnoreCase(eval.variable("scope_type"))) {
            return null;
        }
        return scopes.memberIsland(playerId);
    }

    // ---------- Numeric Helpers (zero Integer.parseInt) ----------

    private static double resolveCoord(EvalContext eval, String key) {
        double numeric = eval.numericVariable(key);
        if (Double.isFinite(numeric)) return numeric;
        Object raw = eval.rawVariable(key);
        if (raw instanceof Number number) {
            double val = number.doubleValue();
            return Double.isFinite(val) ? val : Double.NaN;
        }
        if (raw instanceof String text) {
            return parseFiniteNumber(text);
        }
        return Double.NaN;
    }

    private static double parseFiniteNumber(String raw) {
        if (raw == null) return Double.NaN;
        int start = 0;
        int end = raw.length();
        while (start < end && raw.charAt(start) <= ' ') start++;
        while (end > start && raw.charAt(end - 1) <= ' ') end--;
        if (start >= end) return Double.NaN;

        boolean negative = false;
        char first = raw.charAt(start);
        if (first == '-') {
            negative = true;
            start++;
        } else if (first == '+') {
            start++;
        }
        if (start >= end) return Double.NaN;

        double intPart = 0.0;
        double fracPart = 0.0;
        double fracScale = 1.0;
        boolean seenDot = false;
        boolean seenDigit = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                seenDigit = true;
                int digit = c - '0';
                if (!seenDot) {
                    intPart = intPart * 10.0 + digit;
                } else {
                    fracScale *= 10.0;
                    fracPart += digit / fracScale;
                }
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                return Double.NaN;
            }
        }
        if (!seenDigit) return Double.NaN;
        double result = negative ? -(intPart + fracPart) : (intPart + fracPart);
        return Double.isFinite(result) ? result : Double.NaN;
    }

    private static BigDecimal normalizeDecimal(long minor, int scale) {
        if (minor == 0L) return BigDecimal.ZERO;
        BigDecimal bd = BigDecimal.valueOf(minor, scale).stripTrailingZeros();
        return bd.scale() < 0 ? bd.setScale(0, RoundingMode.UNNECESSARY) : bd;
    }
}
