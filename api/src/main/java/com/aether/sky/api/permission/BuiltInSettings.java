package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;

import java.util.List;

/**
 * Built-in hierarchical island environment settings shipped with AetherSky core.
 */
public final class BuiltInSettings {

    private static final String NS = "aethersky";

    // ==================== COMBAT & VISITORS ====================
    public static final IslandSetting PVP = setting("pvp", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting MONSTER_DAMAGE_PLAYER = setting("monster-damage-player", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting VISITOR_ALLOW = setting("visitor-allow", BuiltInFlagGroups.VISITORS, true);
    public static final IslandSetting VISITOR_PICKUP = setting("visitor-pickup", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting RAID_TRIGGER = setting("raid-trigger", BuiltInFlagGroups.VISITORS, false);

    // ==================== MOB SPAWNING ====================
    public static final IslandSetting MOB_SPAWN_HOSTILE = setting("mob-spawn-hostile", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting HOSTILE_NATURAL_SPAWN = child("hostile-natural-spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_HOSTILE, true);
    public static final IslandSetting HOSTILE_SPAWNER_SPAWN = child("hostile-spawner-spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_HOSTILE, true);

    public static final IslandSetting MOB_SPAWN_PASSIVE = setting("mob-spawn-passive", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting PASSIVE_NATURAL_SPAWN = child("passive-natural-spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_PASSIVE, true);
    public static final IslandSetting PASSIVE_BREED_SPAWN = child("passive-breed-spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_PASSIVE, true);

    // ==================== EXPLOSIONS ====================
    public static final IslandSetting EXPLOSION_BLOCK_DAMAGE = setting("explosion-block-damage", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting TNT_EXPLOSION = child("tnt-explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting CREEPER_EXPLOSION = child("creeper-explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting WITHER_EXPLOSION = child("wither-explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting GHAST_EXPLOSION = child("ghast-explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting BED_ANCHOR_EXPLOSION = child("bed-anchor-explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting EXPLOSION_ENTITY_DAMAGE = child("explosion-entity-damage", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);

    // ==================== MOB GRIEFING ====================
    public static final IslandSetting MOB_GRIEFING = setting("mob-griefing", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting ENDERMAN_GRIEF = child("enderman-grief", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting WITHER_GRIEF = child("wither-grief", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting VILLAGER_FARMING = child("villager-farming", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting SHEEP_EAT_GRASS = child("sheep-eat-grass", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting SILVERFISH_INFEST = child("silverfish-infest", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);

    // ==================== FIRE ====================
    public static final IslandSetting FIRE_SPREAD = setting("fire-spread", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting FIRE_BURN = child("fire-burn", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);
    public static final IslandSetting LIGHTNING_FIRE = child("lightning-fire", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);
    public static final IslandSetting LAVA_FIRE = child("lava-fire", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);

    // ==================== WORLD PHYSICS & GROWTH ====================
    public static final IslandSetting LEAF_DECAY = setting("leaf-decay", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting CROP_TRAMPLE = setting("crop-trample", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting CROP_GROWTH = setting("crop-growth", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting TREE_GROWTH = setting("tree-growth", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting WATER_FLOW = setting("water-flow", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting LAVA_FLOW = setting("lava-flow", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting PISTON_USE = setting("piston-use", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting ICE_SNOW_FORM = setting("ice-snow-form", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting ICE_SNOW_MELT = setting("ice-snow-melt", BuiltInFlagGroups.ENVIRONMENT, true);

    // ==================== PLAYER ENVIRONMENT ====================
    public static final IslandSetting HUNGER_LOSS = setting("hunger-loss", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting FALL_DAMAGE = setting("fall-damage", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting TIME_LOCK_DAY = setting("time-lock-day", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting TIME_LOCK_NIGHT = setting("time-lock-night", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting WEATHER_LOCK_CLEAR = setting("weather-lock-clear", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting WEATHER_LOCK_RAIN = setting("weather-lock-rain", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting VISITOR_INVINCIBLE = setting("visitor-invincible", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting VISITOR_KEEP_INVENTORY = setting("visitor-keep-inventory", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting OFFLINE_REDSTONE = setting("offline-redstone", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting OFFLINE_GROWTH = setting("offline-growth", BuiltInFlagGroups.ENVIRONMENT, true);

    private BuiltInSettings() {
    }

    private static IslandSetting setting(String key, FlagGroup group, boolean defaultValue) {
        return IslandSetting.of(new NamespacedKey(NS, key), group, defaultValue);
    }

    private static IslandSetting child(String key, FlagGroup group, IslandSetting parent, boolean defaultValue) {
        return IslandSetting.childOf(new NamespacedKey(NS, key), group, parent, defaultValue);
    }

    public static List<IslandSetting> all() {
        return List.of(
                PVP, MONSTER_DAMAGE_PLAYER, VISITOR_ALLOW, VISITOR_PICKUP, RAID_TRIGGER,
                VISITOR_INVINCIBLE, VISITOR_KEEP_INVENTORY,
                MOB_SPAWN_HOSTILE, HOSTILE_NATURAL_SPAWN, HOSTILE_SPAWNER_SPAWN,
                MOB_SPAWN_PASSIVE, PASSIVE_NATURAL_SPAWN, PASSIVE_BREED_SPAWN,
                EXPLOSION_BLOCK_DAMAGE, TNT_EXPLOSION, CREEPER_EXPLOSION, WITHER_EXPLOSION,
                GHAST_EXPLOSION, BED_ANCHOR_EXPLOSION, EXPLOSION_ENTITY_DAMAGE,
                MOB_GRIEFING, ENDERMAN_GRIEF, WITHER_GRIEF, VILLAGER_FARMING, SHEEP_EAT_GRASS, SILVERFISH_INFEST,
                FIRE_SPREAD, FIRE_BURN, LIGHTNING_FIRE, LAVA_FIRE,
                LEAF_DECAY, CROP_TRAMPLE, CROP_GROWTH, TREE_GROWTH,
                WATER_FLOW, LAVA_FLOW, PISTON_USE, ICE_SNOW_FORM, ICE_SNOW_MELT,
                HUNGER_LOSS, FALL_DAMAGE,
                TIME_LOCK_DAY, TIME_LOCK_NIGHT, WEATHER_LOCK_CLEAR, WEATHER_LOCK_RAIN,
                OFFLINE_REDSTONE, OFFLINE_GROWTH
        );
    }
}
