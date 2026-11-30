package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;

import java.util.List;

/**
 * Built-in flag groups shipped with AetherSky core.
 */
public final class BuiltInFlagGroups {

    private static final String NS = "aethersky";

    public static final FlagGroup BLOCKS = builtIn("blocks", "group.blocks", 10);
    public static final FlagGroup CONTAINERS = builtIn("containers", "group.containers", 15);
    public static final FlagGroup INTERACTION = builtIn("interaction", "group.interaction", 20);
    public static final FlagGroup REDSTONE = builtIn("redstone", "group.redstone", 25);
    public static final FlagGroup ENTITIES = builtIn("entities", "group.entities", 30);
    public static final FlagGroup COMBAT = builtIn("combat", "group.combat", 40);
    public static final FlagGroup MOVEMENT_ITEMS = builtIn("movement-items", "group.movement-items", 50);
    public static final FlagGroup MANAGEMENT = builtIn("management", "group.management", 60);
    public static final FlagGroup ENVIRONMENT = builtIn("environment", "group.environment", 70);
    public static final FlagGroup VISITORS = builtIn("visitors", "group.visitors", 80);
    public static final FlagGroup MISC = builtIn("misc", "group.misc", 100);

    private BuiltInFlagGroups() {
    }

    private static FlagGroup builtIn(String key, String displayKey, int order) {
        return new FlagGroup(new NamespacedKey(NS, key), displayKey, order, true);
    }

    public static List<FlagGroup> all() {
        return List.of(
                BLOCKS, CONTAINERS, INTERACTION, REDSTONE, ENTITIES,
                COMBAT, MOVEMENT_ITEMS, MANAGEMENT, ENVIRONMENT, VISITORS, MISC
        );
    }
}
