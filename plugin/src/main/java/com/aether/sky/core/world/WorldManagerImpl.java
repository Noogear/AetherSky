package com.aether.sky.core.world;

import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldProvisioner;
import com.aether.sky.api.world.WorldSpec;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.core.config.CoreConfig;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;

import org.bukkit.block.Biome;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * World provisioner and registry honoring Folia's multi-world limitation gracefully:
 * dynamic world creation works on Paper, while Folia binds pre-configured worlds from {@code bukkit.yml}.
 */
public final class WorldManagerImpl implements WorldManager, WorldProvisioner, Listener {

    private final AetherScheduler scheduler;
    private final ComponentLogger logger;
    private final VoidChunkGenerator voidGenerator = new VoidChunkGenerator();
    private final Map<String, String> worldToGameMode = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> gameModeToWorlds = new ConcurrentHashMap<>();
    private final Map<String, Map<World.Environment, String>> gameModeEnvToWorld = new ConcurrentHashMap<>();
    private volatile Supplier<CoreConfig.IslandDefaultsSection> islandDefaults = () -> CoreConfig.IslandDefaultsSection.DEFAULTS;

    public WorldManagerImpl(Plugin plugin) {
        this.scheduler = new AetherScheduler(plugin);
        this.logger = plugin.getComponentLogger();
    }

    public void setIslandDefaults(@Nullable Supplier<CoreConfig.IslandDefaultsSection> islandDefaults) {
        this.islandDefaults = islandDefaults != null ? islandDefaults : () -> CoreConfig.IslandDefaultsSection.DEFAULTS;
    }

    public VoidChunkGenerator voidChunkGenerator() {
        return voidGenerator;
    }

    @Override
    public WorldProvisioner provisioner() {
        return this;
    }

    @Override
    public void registerGameModeWorld(String worldName, String gameModeId) {
        worldToGameMode.put(worldName.toLowerCase(java.util.Locale.ROOT), gameModeId);
        gameModeToWorlds.computeIfAbsent(gameModeId, k -> ConcurrentHashMap.newKeySet()).add(worldName);
    }

    @Override
    public void registerGameModeWorld(String worldName, String gameModeId, World.Environment environment) {
        registerGameModeWorld(worldName, gameModeId);
        gameModeEnvToWorld.computeIfAbsent(gameModeId, k -> new ConcurrentHashMap<>()).put(environment, worldName);
    }

    @Override
    public boolean isIslandWorld(String worldName) {
        return worldToGameMode.containsKey(worldName.toLowerCase(java.util.Locale.ROOT));
    }

    @Override
    public Optional<String> gameModeForWorld(String worldName) {
        return Optional.ofNullable(worldToGameMode.get(worldName.toLowerCase(java.util.Locale.ROOT)));
    }

    @Override
    public Collection<String> worldsForGameMode(String gameModeId) {
        Set<String> set = gameModeToWorlds.get(gameModeId);
        return set == null ? java.util.List.of() : Collections.unmodifiableSet(set);
    }

    @Override
    public Optional<String> worldForGameMode(String gameModeId, World.Environment environment) {
        Map<World.Environment, String> envs = gameModeEnvToWorld.get(gameModeId);
        return envs == null ? Optional.empty() : Optional.ofNullable(envs.get(environment));
    }

    @Override
    public boolean supportsDynamicWorlds() {
        return !PaperRuntime.isFolia() || FoliaWorldForkBridge.isSupportedFork();
    }

    @Override
    public Optional<World> getWorld(String worldName) {
        return Optional.ofNullable(Bukkit.getWorld(worldName));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldLoad(WorldLoadEvent event) {
        String name = event.getWorld().getName();
        String gm = worldToGameMode.get(name.toLowerCase(java.util.Locale.ROOT));
        if (gm != null) {
            logger.info("Detected Skyblock world '{}' ({}) for game mode '{}'.",
                    name, event.getWorld().getEnvironment(), gm);
            applyWorldDefaults(event.getWorld());
        }
    }

    @Override
    public CompletableFuture<World> ensureWorld(WorldSpec spec) {
        World existing = Bukkit.getWorld(spec.worldName());
        if (existing != null) {
            applyWorldDefaults(existing);
            return CompletableFuture.completedFuture(existing);
        }
        if (PaperRuntime.isFolia()) {
            WorldCreator forkCreator = buildWorldCreator(spec);
            CompletableFuture<World> forkFuture = FoliaWorldForkBridge.tryCreateWorldAsync(forkCreator);
            if (forkFuture != null) {
                logger.info("Creating Skyblock world '{}' via Folia fork dynamic world API.", spec.worldName());
                return forkFuture.whenComplete((w, e) -> {
                    if (w != null) {
                        applyWorldDefaults(w);
                    }
                });
            }
            logger.warn("Folia runtime detected and world '{}' is not loaded. "
                    + "Dynamic Bukkit.createWorld() is disabled on upstream Folia; pre-configure '{}' in bukkit.yml "
                    + "(with 'generator: AetherSky') or use Canvas/Luminol/MoreFoWorld.",
                    spec.worldName(), spec.worldName());
            return CompletableFuture.failedFuture(new UnsupportedOperationException(
                    "World '" + spec.worldName() + "' must be pre-configured in bukkit.yml on Folia."));
        }
        CompletableFuture<World> future = new CompletableFuture<>();
        scheduler.runGlobal(() -> {
            try {
                World already = Bukkit.getWorld(spec.worldName());
                if (already != null) {
                    future.complete(already);
                    return;
                }
                WorldCreator creator = buildWorldCreator(spec);
                World created = Bukkit.createWorld(creator);
                if (created == null) {
                    future.completeExceptionally(new IllegalStateException("Failed to create world " + spec.worldName()));
                } else {
                    applyWorldDefaults(created);
                    future.complete(created);
                }
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public void applyWorldDefaults(@Nullable World world) {
        applyWorldDefaults(world, key -> RegistryAccess.registryAccess().getRegistry(RegistryKey.GAME_RULE).get(key));
    }

    @SuppressWarnings("unchecked")
    void applyWorldDefaults(@Nullable World world, java.util.function.Function<NamespacedKey, @Nullable GameRule<?>> ruleLookup) {
        if (world == null) {
            return;
        }
        CoreConfig.IslandDefaultsSection defaults = islandDefaults.get();
        String diffName = defaults.defaultWorldDifficulty();
        if (diffName != null && !diffName.isBlank() && !"INHERIT".equalsIgnoreCase(diffName.trim())) {
            try {
                world.setDifficulty(Difficulty.valueOf(diffName.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                logger.warn("Unknown world difficulty '{}' in island-defaults.default-world-difficulty", diffName);
            }
        }
        for (Map.Entry<String, String> entry : defaults.effectiveWorldGameRules().entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                continue;
            }
            String rawKey = entry.getKey().trim();
            var key = NamespacedKey.fromString(rawKey.toLowerCase(Locale.ROOT));
            GameRule<?> rule = key != null ? ruleLookup.apply(key) : null;
            if (rule == null) {
                logger.warn("Unknown game rule '{}' in island-defaults.default-world-game-rules "
                        + "(Paper 26.3 uses snake_case keys such as 'fire_spread_radius_around_player' or 'spawn_phantoms')", rawKey);
                continue;
            }
            String val = entry.getValue().trim();
            if (rule.getType() == Boolean.class) {
                world.setGameRule((GameRule<Boolean>) rule, Boolean.parseBoolean(val));
            } else if (rule.getType() == Integer.class) {
                Integer parsed = parseIntegerGameRuleValue(val, rawKey, logger);
                if (parsed != null) {
                    world.setGameRule((GameRule<Integer>) rule, parsed);
                }
            }
        }
    }

    static @Nullable Integer parseIntegerGameRuleValue(String value, String rawKey, ComponentLogger logger) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            logger.warn("Invalid integer value '{}' for game rule '{}' in island-defaults.default-world-game-rules", value, rawKey);
            return null;
        }
    }

    WorldCreator buildWorldCreator(WorldSpec spec) {
        WorldCreator creator = new WorldCreator(spec.worldName())
                .environment(spec.environment())
                .type(WorldType.NORMAL)
                .seed(spec.seed())
                .generateStructures(spec.generateStructures());
        if (spec.voidGenerator()) {
            Biome biome = resolveBiome(spec.defaultBiome());
            creator.generator(biome != null ? new VoidChunkGenerator(biome) : voidGenerator);
        }
        return creator;
    }

    @SuppressWarnings("UnstableApiUsage")
    public static @Nullable Biome resolveBiome(@Nullable String raw) {
        if (raw == null || raw.isBlank() || Bukkit.getServer() == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        try {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
