package com.aether.sky.api.addon;

import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.world.WorldSpec;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Specialized {@link AetherAddon} defining a Skyblock game mode (e.g. Classic Skyblock, OneBlock, CaveBlock).
 */
public abstract class GameModeAddon extends AetherAddon {

    public abstract String gameModeId();

    /**
     * Primary player command label registered by this game mode (e.g. {@code is}, {@code ob}).
     */
    public String primaryCommand() {
        return "is";
    }

    /**
     * Optional aliases for {@link #primaryCommand()} registered when Core's player command skeleton is enabled.
     */
    public List<String> commandAliases() {
        return List.of();
    }

    /**
     * Command description shown in {@code /help} for {@link #primaryCommand()}.
     */
    public String commandDescription() {
        return "AetherSky " + gameModeId() + " island command";
    }

    /**
     * Default maximum total team size (including the island owner) before quota overrides; {@code <= 0} disables the cap.
     */
    public int maxMembers() {
        return 8;
    }

    /**
     * Default maximum number of island homes before quota overrides; {@code <= 0} disables the cap.
     */
    public int maxHomes() {
        return 5;
    }

    /**
     * Default expiration time in seconds for pending island invitations.
     */
    public int inviteExpireSeconds() {
        return 60;
    }

    /**
     * Cooldown in seconds between island creations per player ({@code <= 0} disables cooldown).
     */
    public int createCooldownSeconds() {
        return 0;
    }

    /**
     * Cooldown in seconds between island resets per player ({@code <= 0} disables cooldown).
     */
    public int resetCooldownSeconds() {
        return 0;
    }

    /**
     * Default maximum number of island resets per player before quota overrides ({@code <= 0} disables the cap).
     */
    public int maxResets() {
        return 0;
    }

    /**
     * Whether to automatically teleport the owner to their newly created island.
     */
    public boolean teleportOnCreate() {
        return true;
    }

    /**
     * Whether to automatically teleport the actor back to the island after resetting it.
     */
    public boolean teleportOnReset() {
        return true;
    }

    /**
     * Whether to automatically teleport a player to the island upon accepting an invite.
     */
    public boolean teleportOnAccept() {
        return true;
    }

    /**
     * Whether players may pick a different blueprint when resetting their island.
     */
    public boolean allowBlueprintChoiceOnReset() {
        return true;
    }

    /**
     * Whether Core should automatically register the standard player command skeleton
     * ({@code create}, {@code home}, {@code invite}, {@code coop}, {@code help}, etc.) under
     * {@link #primaryCommand()} using {@link com.aether.sky.api.command.IslandCommandRegistry}.
     */
    public boolean registerCorePlayerCommands() {
        return true;
    }

    public abstract WorldSpec primaryWorldSpec();

    public List<WorldSpec> extraWorldSpecs() {
        return List.of();
    }

    public abstract int spacingChunks();

    public abstract int defaultSizeChunks();

    public abstract int maxSizeChunks();

    /**
     * Minimum island side length in chunks (default 2).
     */
    public int minSizeChunks() {
        return 2;
    }

    /**
     * Default Y coordinate for newly created islands in this game mode,
     * or {@link Integer#MIN_VALUE} to inherit {@code islandDefaults.defaultCenterY} from core config.
     */
    public int defaultIslandY() {
        return Integer.MIN_VALUE;
    }

    /**
     * Whether this game mode uses starter island blueprints/schematics (true by default;
     * game modes like OneBlock or GridSkyblock can return false to opt out).
     */
    public boolean supportsBlueprints() {
        return true;
    }

    /**
     * Opens an optional in-game blueprint management GUI for administrators.
     *
     * @return {@code true} if this game mode handled opening a management UI
     */
    public boolean openBlueprintManager(Player player) {
        return false;
    }

    public @Nullable Path defaultSchematic() {
        return null;
    }

    public Map<String, Path> availableSchematics() {
        if (!supportsBlueprints()) {
            return Map.of();
        }
        Path def = defaultSchematic();
        return def != null ? Map.of("default", def) : Map.of();
    }

    public @Nullable Path dimensionSchematic(World.Environment environment) {
        return environment == World.Environment.NORMAL ? defaultSchematic() : null;
    }

    public Path schematicsDirectory() {
        return context().dataFolder().resolve("schematics");
    }

    public Map<String, BlueprintBundle> blueprintBundles() {
        if (!supportsBlueprints()) {
            return Map.of();
        }
        Map<String, Path> avail = availableSchematics();
        if (avail.isEmpty()) {
            return Map.of();
        }
        Map<String, BlueprintBundle> out = new LinkedHashMap<>();
        for (Map.Entry<String, Path> e : avail.entrySet()) {
            String key = e.getKey();
            String fileName = e.getValue().getFileName().toString();
            Map<World.Environment, String> envMap = new LinkedHashMap<>();
            envMap.put(World.Environment.NORMAL, fileName);
            Path nether = dimensionSchematic(World.Environment.NETHER);
            if (nether != null) {
                envMap.put(World.Environment.NETHER, nether.getFileName().toString());
            }
            Path end = dimensionSchematic(World.Environment.THE_END);
            if (end != null) {
                envMap.put(World.Environment.THE_END, end.getFileName().toString());
            }
            out.put(key, new BlueprintBundle(
                    key, key, List.of(), "GRASS_BLOCK", -1, envMap,
                    false, null, 0.0, 0, true,
                    0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                    com.aether.sky.api.world.SchematicPasteOptions.DEFAULT, List.of(),
                    0, 0, Map.of()
            ));
        }
        return Collections.unmodifiableMap(out);
    }

    public Optional<BlueprintBundle> blueprintBundle(String id) {
        if (id == null || id.isBlank()) {
            return Optional.ofNullable(blueprintBundles().get("default"));
        }
        return Optional.ofNullable(blueprintBundles().get(id));
    }

    public @Nullable Path resolveSchematic(@Nullable String bundleId, World.Environment environment) {
        if (bundleId != null && !bundleId.isBlank()) {
            Optional<BlueprintBundle> bundle = blueprintBundle(bundleId);
            if (bundle.isPresent()) {
                String rel = bundle.get().schematicFor(environment);
                if (rel != null && !rel.isBlank()) {
                    return schematicsDirectory().resolve(rel);
                }
            }
        }
        return dimensionSchematic(environment);
    }

    public List<String> allWorldNames() {
        List<String> names = new ArrayList<>();
        names.add(primaryWorldSpec().worldName());
        for (WorldSpec extra : extraWorldSpecs()) {
            names.add(extra.worldName());
        }
        return Collections.unmodifiableList(names);
    }

    public void onIslandCreated(Island island, @Nullable Player creator) {
    }

    public void onIslandReset(Island island, @Nullable Player actor) {
    }
}
