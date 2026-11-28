package com.aether.sky.api.addon;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.world.WorldSpec;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Specialized {@link AetherAddon} defining a Skyblock game mode (e.g. Classic Skyblock, OneBlock, AcidIsland).
 */
public abstract class GameModeAddon extends AetherAddon {

    public abstract String gameModeId();

    public abstract WorldSpec primaryWorldSpec();

    public List<WorldSpec> extraWorldSpecs() {
        return List.of();
    }

    public abstract int islandSpacing();

    public abstract int defaultProtectionRadius();

    public abstract int maxProtectionRadius();

    /**
     * Default Y coordinate for newly created islands in this game mode,
     * or {@link Integer#MIN_VALUE} to inherit {@code islandDefaults.defaultCenterY} from core config.
     */
    public int defaultIslandY() {
        return Integer.MIN_VALUE;
    }

    public abstract Path defaultSchematic();

    public Map<String, Path> availableSchematics() {
        return Map.of("default", defaultSchematic());
    }

    public @Nullable Path dimensionSchematic(World.Environment environment) {
        return environment == World.Environment.NORMAL ? defaultSchematic() : null;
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
