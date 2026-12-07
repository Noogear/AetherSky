package com.aether.sky.addon.biomes;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandDirtyChunks;
import com.aether.sky.api.world.WorldEditEngine;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Core biome orchestration service for {@code AS-Biomes}:
 * <ul>
 *   <li>Supports {@link BiomeScope#ISLAND}, {@link BiomeScope#CHUNK}, and {@link BiomeScope#RANGE} mutations.</li>
 *   <li>Strictly isolates {@link BiomeChangeCause#PLAYER}, {@link BiomeChangeCause#ADMIN}, and
 *       {@link BiomeChangeCause#SYSTEM_BLUEPRINT} so system/admin operations never charge players or trigger cooldowns.</li>
 *   <li>Enforces per-island concurrency locks, cooldowns, permissions, catalog filters, economy charges + rollback refunds,
 *       persisted island biome metadata, and audit logging.</li>
 * </ul>
 */
public final class BiomeService implements Listener {

    private static final String COOLDOWN_KEY = "as_biomes:change";
    private static final String ATTR_BLUEPRINT_BUNDLE = "blueprint:bundle";

    private final AetherSkyProvider api;
    private final Supplier<BiomesConfig> configSupplier;
    private final Function<NamespacedKey, @Nullable Biome> biomeResolver;
    private final @Nullable Predicate<NamespacedKey> keyValidator;
    private final Function<String, @Nullable World> worldLookup;
    private volatile BiomeCatalog catalog;
    private final Set<String> inFlightKeys = ConcurrentHashMap.newKeySet();

    public BiomeService(AetherSkyProvider api, Supplier<BiomesConfig> configSupplier) {
        this(api, configSupplier,
                BiomeCatalog::resolveBiome,
                null,
                name -> Bukkit.getServer() != null ? Bukkit.getWorld(name) : null);
    }

    BiomeService(
            AetherSkyProvider api,
            Supplier<BiomesConfig> configSupplier,
            Function<NamespacedKey, @Nullable Biome> biomeResolver,
            @Nullable Predicate<NamespacedKey> keyValidator,
            Function<String, @Nullable World> worldLookup
    ) {
        this.api = Objects.requireNonNull(api, "api");
        this.configSupplier = configSupplier != null ? configSupplier : () -> BiomesConfig.DEFAULTS;
        this.biomeResolver = Objects.requireNonNull(biomeResolver, "biomeResolver");
        this.keyValidator = keyValidator;
        this.worldLookup = Objects.requireNonNull(worldLookup, "worldLookup");
        this.catalog = BiomeCatalog.fromConfig(this.configSupplier.get());
    }

    public void reloadCatalog() {
        this.catalog = BiomeCatalog.fromConfig(configSupplier.get());
    }

    public BiomeCatalog catalog() {
        return catalog;
    }

    public BiomesConfig config() {
        BiomesConfig cfg = configSupplier.get();
        return cfg != null ? cfg : BiomesConfig.DEFAULTS;
    }

    public String activeBackendId() {
        return api.worldEdit().engineId();
    }

    public Optional<String> recordedIslandBiome(Island island, World.Environment environment) {
        return island.meta().get(BiomesFlags.metaKeyFor(environment));
    }

    public boolean canChangeBiome(Player player, Island island) {
        return player != null && island != null && player.hasPermission(BiomesFlags.PERM_USE)
                && (island.owner().equals(player.getUniqueId()) || api.isBypassing(player)
                || island.permissions().hasPermission(player.getUniqueId(), BiomesFlags.CHANGE_BIOME));
    }

    public boolean canUseScope(Player player, BiomeScope scope) {
        if (player == null) {
            return false;
        }
        String node = switch (scope) {
            case ISLAND -> BiomesFlags.PERM_SCOPE_ISLAND;
            case CHUNK -> BiomesFlags.PERM_SCOPE_CHUNK;
            case RANGE -> BiomesFlags.PERM_SCOPE_RANGE;
        };
        return player.hasPermission(node);
    }

    public long remainingCooldownSeconds(Player player) {
        if (player == null || player.hasPermission(BiomesFlags.PERM_BYPASS_COOLDOWN)) {
            return 0L;
        }
        return api.cooldowns().remainingSeconds(player.getUniqueId(), COOLDOWN_KEY);
    }

    private EconomyService.ChargeRequest chargeRequest(Island island, @Nullable UUID actor, double cost) {
        return new EconomyService.ChargeRequest("as_biomes:change", island, actor, null,
                MoneyMath.toScaled(Math.max(0, cost)), null, false, true, BiomesFlags.PERM_BYPASS_COST);
    }

    public EconomyService.ChargeResult previewCost(Player player, Island island,
                                                    @Nullable BiomeCatalog.CatalogEntry entry, BiomeScope scope) {
        return api.economy().preview(chargeRequest(island, player.getUniqueId(),
                catalog.computeCost(config(), entry, scope)));
    }

    public String formatMoney(double amount) {
        return api.economy().formatScaled(MoneyMath.toScaled(amount));
    }

    /**
     * Player-initiated biome change supporting ISLAND, CHUNK, and RANGE scopes.
     */
    public CompletableFuture<BiomeChangeResult> changeBiomeAsPlayer(
            Player actor,
            Island island,
            NamespacedKey biomeKey,
            BiomeScope scope,
            int rangeRadius
    ) {
        if (!canChangeBiome(actor, island) || !canUseScope(actor, scope)) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(BiomeChangeResult.Status.NO_PERMISSION, null));
        }
        BiomesConfig cfg = config();
        if (scope == BiomeScope.RANGE && (rangeRadius < 1 || rangeRadius > cfg.maxRangeRadius())) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.INVALID_RADIUS, biomeKey, scope, "1-" + cfg.maxRangeRadius()));
        }

        World targetWorld = resolveTargetWorldForPlayer(actor, island, scope);
        if (targetWorld == null) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.OUT_OF_BOUNDS, biomeKey, scope, null));
        }

        BiomeBounds bounds = computeBounds(island, targetWorld, scope, actor.getLocation(), rangeRadius);
        if (bounds == null) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.OUT_OF_BOUNDS, biomeKey, scope, null));
        }

        return executeBiomeChange(
                island, targetWorld, bounds, biomeKey, scope,
                BiomeChangeCause.PLAYER, actor, actor.getUniqueId()
        );
    }

    /**
     * Admin-initiated biome change (bypasses fees, cooldowns, and catalog whitelist).
     */
    public CompletableFuture<BiomeChangeResult> changeBiomeAsAdmin(
            @Nullable Player adminActor,
            Island island,
            World.Environment environment,
            NamespacedKey biomeKey,
            BiomeScope scope,
            @Nullable Location anchor,
            int rangeRadius
    ) {
        World world = resolveDimensionWorld(island, environment);
        if (world == null) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.WORLD_UNAVAILABLE, biomeKey, scope, environment.name()));
        }
        Location ref = anchor != null ? anchor : new Location(world, island.geometry().centerX(), island.geometry().centerY(), island.geometry().centerZ());
        BiomeBounds bounds = computeBounds(island, world, scope, ref, Math.max(1, rangeRadius));
        if (bounds == null) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.OUT_OF_BOUNDS, biomeKey, scope, null));
        }
        return executeBiomeChange(
                island, world, bounds, biomeKey, scope,
                BiomeChangeCause.ADMIN, adminActor, adminActor != null ? adminActor.getUniqueId() : null
        );
    }

    /**
     * System-driven biome application (e.g., blueprint defaultBiome after create/reset):
     * completely free, no cooldown, no player sound/particle spam, and no economy interception.
     */
    public CompletableFuture<BiomeChangeResult> applySystemDefaultBiome(
            Island island,
            World.Environment environment,
            NamespacedKey biomeKey
    ) {
        World world = resolveDimensionWorld(island, environment);
        if (world == null) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.WORLD_UNAVAILABLE, biomeKey, BiomeScope.ISLAND, environment.name()));
        }
        BiomeBounds bounds = BiomeBounds.forIsland(island, world);
        return executeBiomeChange(
                island, world, bounds, biomeKey, BiomeScope.ISLAND,
                BiomeChangeCause.SYSTEM_BLUEPRINT, null, null
        );
    }

    private CompletableFuture<BiomeChangeResult> executeBiomeChange(
            Island island,
            World world,
            BiomeBounds bounds,
            NamespacedKey requestedKey,
            BiomeScope scope,
            BiomeChangeCause cause,
            @Nullable Player actorPlayer,
            @Nullable UUID actorId
    ) {
        BiomesConfig cfg = config();
        BiomeCatalog currentCatalog = this.catalog;
        BiomeCatalog.CatalogEntry entry = currentCatalog.find(requestedKey).orElse(null);
        Biome resolvedBiome = entry != null && entry.biome() != null ? entry.biome() : biomeResolver.apply(requestedKey);
        boolean validBiome = resolvedBiome != null || (keyValidator != null && keyValidator.test(requestedKey));
        if (!validBiome) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.UNKNOWN_BIOME, requestedKey, scope, BiomeCatalog.formatKey(requestedKey)));
        }

        World.Environment env = world.getEnvironment();
        if (cause.enforcesCatalogRestrictions()) {
            boolean bypassWhitelist = actorPlayer != null && actorPlayer.hasPermission(BiomesFlags.ADMIN_BYPASS);
            if (cfg.enforceCatalogWhitelist() && !bypassWhitelist && entry == null) {
                return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                        BiomeChangeResult.Status.BIOME_NOT_ALLOWED, requestedKey, scope, BiomeCatalog.formatKey(requestedKey)));
            }
            if (entry != null && !entry.supportsEnvironment(env) && !bypassWhitelist) {
                return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                        BiomeChangeResult.Status.DIMENSION_MISMATCH, requestedKey, scope, env.name()));
            }
            if (entry != null && actorPlayer != null && !entry.hasPermission(actorPlayer)) {
                return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                        BiomeChangeResult.Status.NO_PERMISSION, requestedKey, scope, entry.permission()));
            }
        }

        if (cause.enforcesCooldown() && actorPlayer != null && cfg.cooldownSeconds() > 0) {
            long rem = remainingCooldownSeconds(actorPlayer);
            if (rem > 0L) {
                return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                        BiomeChangeResult.Status.COOLDOWN, requestedKey, scope, String.valueOf(rem)));
            }
        }

        String lockKey = island.id() + ":" + env.name();
        if (!inFlightKeys.add(lockKey)) {
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.IN_PROGRESS, requestedKey, scope, null));
        }

        double calculatedCost = cause.chargesEconomy()
                ? catalog.computeCost(cfg, entry, scope)
                : 0.0;

        boolean isAsync = Bukkit.getServer() != null && !Bukkit.isPrimaryThread();
        BiomePreChangeEvent preEvent = new BiomePreChangeEvent(
                island, env, scope, bounds, cause, actorId, resolvedBiome, requestedKey, calculatedCost, isAsync
        );
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().callEvent(preEvent);
        }
        if (preEvent.isCancelled()) {
            inFlightKeys.remove(lockKey);
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(
                    BiomeChangeResult.Status.CANCELLED, preEvent.biomeKey(), scope, preEvent.cancelReason()));
        }

        Biome effectiveBiome = preEvent.biome();
        NamespacedKey effectiveKey = preEvent.biomeKey();
        double finalCost = cause.chargesEconomy() ? preEvent.cost() : 0.0;

        EconomyService eco = api.economy();
        var charge = cause.chargesEconomy()
                ? eco.charge(chargeRequest(island, actorId, finalCost))
                : new EconomyService.ChargeResult(EconomyService.ChargeStatus.FREE, null, "");
        if (!charge.isOk()) {
            inFlightKeys.remove(lockKey);
            var status = switch (charge.status()) {
                case ECONOMY_UNAVAILABLE -> BiomeChangeResult.Status.ECONOMY_UNAVAILABLE;
                case BANK_NO_PERMISSION -> BiomeChangeResult.Status.BANK_NO_PERMISSION;
                case INSUFFICIENT_FUNDS -> BiomeChangeResult.Status.INSUFFICIENT_FUNDS;
                default -> BiomeChangeResult.Status.ERROR;
            };
            return CompletableFuture.completedFuture(BiomeChangeResult.fail(status, effectiveKey, scope, charge.formattedRequired()));
        }

        CompletableFuture<WorldEditEngine.BiomeFillResult> mutationFuture;
        IslandDirtyChunks.Mutation mutation = null;
        try {
            // Record the intended footprint before the first write, including partially failed mutations.
            var dirty = island.dirtyChunks();
            mutation = dirty.beginMutation();
            dirty.markBiomeDirty(world.getName());
            for (long[] chunk : bounds.chunkCoords()) {
                dirty.markDirty(world.getName(), (int) chunk[0], (int) chunk[1]);
            }
            boolean onlyLoaded = scope == BiomeScope.ISLAND && cfg.skipUnloadedChunks();
            boolean generate = !onlyLoaded && (scope != BiomeScope.ISLAND || cfg.generateUnloadedChunks());
            mutationFuture = api.worldEdit().fillBiomes(world, new WorldEditEngine.BiomeFillOptions(
                    bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ(),
                    effectiveBiome, onlyLoaded, generate, cfg.seamlessClientRefresh()));
        } catch (Throwable syncErr) {
            mutationFuture = CompletableFuture.failedFuture(syncErr);
        }

        IslandDirtyChunks.Mutation retained = mutation;
        return mutationFuture.handle((stats, err) -> {
            inFlightKeys.remove(lockKey);
            if (err != null) {
                if (charge.receipt() != null) eco.refund(charge.receipt(), "biome-change-failed");
                return BiomeChangeResult.fail(BiomeChangeResult.Status.ERROR, effectiveKey, scope,
                        err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName());
            }

            if (scope == BiomeScope.ISLAND) {
                island.meta().set(BiomesFlags.metaKeyFor(env), effectiveKey.asString());
                invalidateBiomePlaceholders(island.id());
            }

            if (cause.enforcesCooldown() && actorPlayer != null && cfg.cooldownSeconds() > 0
                    && !actorPlayer.hasPermission(BiomesFlags.PERM_BYPASS_COOLDOWN)) {
                api.cooldowns().setCooldown(actorPlayer.getUniqueId(), COOLDOWN_KEY, Duration.ofSeconds(cfg.cooldownSeconds()));
            }

            if (cause.recordsAudit()) {
                String detail = effectiveKey.asString() + " [" + scope.name().toLowerCase(Locale.ROOT)
                        + ", " + env.name().toLowerCase(Locale.ROOT) + ", " + stats.backendId() + "]";
                api.auditLog().recordCustom(island.id(), BiomesFlags.AUDIT_BIOME_CHANGE, actorId, null, detail);
            }

            if (cause.playsPlayerFeedback() && actorPlayer != null) {
                playFeedback(actorPlayer, cfg);
            }

            if (Bukkit.getServer() != null) {
                Plugin plugin = api.plugin();
                if (plugin != null && plugin.isEnabled()) {
                    api.executors().io().execute(() -> Bukkit.getPluginManager().callEvent(new BiomePostChangeEvent(
                            island, env, scope, bounds, cause, actorId, effectiveKey,
                            stats.backendId(), stats.affectedChunks().size(), stats.elapsedMillis(), true
                    )));
                }
            }

            return BiomeChangeResult.ok(effectiveKey, scope, stats.backendId(), stats.affectedChunks().size(), stats.elapsedMillis());
        }).whenComplete((result, error) -> {
            if (retained != null) {
                retained.close();
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandPostCreate(IslandPostCreateEvent event) {
        applyBlueprintDefaultIfNeeded(event.island(), event.attribute(ATTR_BLUEPRINT_BUNDLE, BlueprintBundle.class).orElse(null), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandPostReset(IslandPostResetEvent event) {
        Island island = event.island();
        island.meta().remove(BiomesFlags.BIOME_NORMAL);
        island.meta().remove(BiomesFlags.BIOME_NETHER);
        island.meta().remove(BiomesFlags.BIOME_END);
        invalidateBiomePlaceholders(island.id());
        applyBlueprintDefaultIfNeeded(island, event.attribute(ATTR_BLUEPRINT_BUNDLE, BlueprintBundle.class).orElse(null), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandPostDelete(IslandPostDeleteEvent event) {
        Island island = event.island();
        island.meta().remove(BiomesFlags.BIOME_NORMAL);
        island.meta().remove(BiomesFlags.BIOME_NETHER);
        island.meta().remove(BiomesFlags.BIOME_END);
        invalidateBiomePlaceholders(island.id());
    }

    private void applyBlueprintDefaultIfNeeded(Island island, @Nullable BlueprintBundle bundle, boolean isReset) {
        BiomesConfig cfg = config();
        if (!cfg.applyBlueprintDefaultBiome() || bundle == null) {
            return;
        }
        String rawBiome = bundle.defaultBiome();
        if (rawBiome == null || rawBiome.isBlank()) {
            return;
        }
        NamespacedKey key = BiomeCatalog.parseKey(rawBiome);
        if (key == null) {
            return;
        }
        // On fresh create, if the world generator already created the world with this exact biome,
        // avoid an unnecessary full-island biome pass (and avoid clobbering schematic-embedded biomes).
        if (!isReset && bundle.pasteOptions() != null && bundle.pasteOptions().copyBiomes()) {
            var gmOpt = api.addons().activeGameMode();
            if (gmOpt.isPresent()) {
                NamespacedKey worldDefault = BiomeCatalog.parseKey(gmOpt.get().primaryWorldSpec().defaultBiome());
                if (key.equals(worldDefault)) {
                    island.meta().set(BiomesFlags.BIOME_NORMAL, key.asString());
                    invalidateBiomePlaceholders(island.id());
                    return;
                }
            }
        }
        applySystemDefaultBiome(island, World.Environment.NORMAL, key);
    }

    private @Nullable World resolveTargetWorldForPlayer(Player actor, Island island, BiomeScope scope) {
        Location loc = actor.getLocation();
        World current = loc.getWorld();
        if (current != null && isIslandDimensionWorld(island, current.getName())) {
            if (scope == BiomeScope.ISLAND || island.geometry().contains(loc.getBlockX(), loc.getBlockZ())) {
                return current;
            }
            return null;
        }
        if (scope == BiomeScope.ISLAND) {
            return worldLookup.apply(island.geometry().primaryWorld());
        }
        return null;
    }

    private void invalidateBiomePlaceholders(UUID islandId) {
        var placeholders = api.placeholders();
        if (placeholders != null) {
            placeholders.invalidateIsland(islandId, "biomes");
        }
    }

    public @Nullable World resolveDimensionWorld(Island island, World.Environment environment) {
        if (environment == World.Environment.NORMAL) {
            return worldLookup.apply(island.geometry().primaryWorld());
        }
        String name = api.worlds().worldForGameMode(island.gameModeId(), environment).orElse(null);
        return name != null ? worldLookup.apply(name) : null;
    }

    public boolean isIslandDimensionWorld(Island island, String worldName) {
        if (worldName == null) {
            return false;
        }
        if (worldName.equals(island.geometry().primaryWorld())) {
            return true;
        }
        return api.worlds().worldsForGameMode(island.gameModeId()).contains(worldName);
    }

    private static @Nullable BiomeBounds computeBounds(
            Island island,
            World world,
            BiomeScope scope,
            Location anchor,
            int rangeRadius
    ) {
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;
        return switch (scope) {
            case ISLAND -> BiomeBounds.forIsland(island.geometry(), minY, maxY);
            case CHUNK -> BiomeBounds.forChunkClipped(
                    island.geometry(), anchor.getBlockX() >> 4, anchor.getBlockZ() >> 4, minY, maxY);
            case RANGE -> BiomeBounds.forRangeClipped(
                    island.geometry(), anchor.getBlockX(), anchor.getBlockZ(), rangeRadius, minY, maxY);
        };
    }


    private void playFeedback(Player player, BiomesConfig cfg) {
        Plugin plugin = api.plugin();
        if (plugin == null || !plugin.isEnabled() || player.getScheduler() == null) {
            return;
        }
        player.getScheduler().run(plugin, task -> {
            if (!player.isOnline()) {
                return;
            }
            if (cfg.changeSound() != null) {
                cfg.changeSound().play(player);
            }
            if (cfg.changeParticle() != null) {
                cfg.changeParticle().spawn(player, player.getLocation());
            }
        }, null);
    }
}
