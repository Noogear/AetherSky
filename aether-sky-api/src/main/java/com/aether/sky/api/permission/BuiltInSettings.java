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
    public static final IslandSetting MONSTER_DAMAGE_PLAYER = setting("monster_damage_player", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting VISITOR_ALLOW = setting("visitor_allow", BuiltInFlagGroups.VISITORS, true);
    public static final IslandSetting VISITOR_PICKUP = setting("visitor_pickup", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting RAID_TRIGGER = setting("raid_trigger", BuiltInFlagGroups.VISITORS, false);

    // ==================== MOB SPAWNING ====================
    public static final IslandSetting MOB_SPAWN_HOSTILE = setting("mob_spawn_hostile", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting HOSTILE_NATURAL_SPAWN = child("hostile_natural_spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_HOSTILE, true);
    public static final IslandSetting HOSTILE_SPAWNER_SPAWN = child("hostile_spawner_spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_HOSTILE, true);

    public static final IslandSetting MOB_SPAWN_PASSIVE = setting("mob_spawn_passive", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting PASSIVE_NATURAL_SPAWN = child("passive_natural_spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_PASSIVE, true);
    public static final IslandSetting PASSIVE_BREED_SPAWN = child("passive_breed_spawn", BuiltInFlagGroups.ENVIRONMENT, MOB_SPAWN_PASSIVE, true);

    // ==================== EXPLOSIONS ====================
    public static final IslandSetting EXPLOSION_BLOCK_DAMAGE = setting("explosion_block_damage", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting TNT_EXPLOSION = child("tnt_explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting CREEPER_EXPLOSION = child("creeper_explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting WITHER_EXPLOSION = child("wither_explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting GHAST_EXPLOSION = child("ghast_explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting BED_ANCHOR_EXPLOSION = child("bed_anchor_explosion", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);
    public static final IslandSetting EXPLOSION_ENTITY_DAMAGE = child("explosion_entity_damage", BuiltInFlagGroups.ENVIRONMENT, EXPLOSION_BLOCK_DAMAGE, false);

    // ==================== MOB GRIEFING ====================
    public static final IslandSetting MOB_GRIEFING = setting("mob_griefing", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting ENDERMAN_GRIEF = child("enderman_grief", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting WITHER_GRIEF = child("wither_grief", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting VILLAGER_FARMING = child("villager_farming", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting SHEEP_EAT_GRASS = child("sheep_eat_grass", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);
    public static final IslandSetting SILVERFISH_INFEST = child("silverfish_infest", BuiltInFlagGroups.ENVIRONMENT, MOB_GRIEFING, false);

    // ==================== FIRE ====================
    public static final IslandSetting FIRE_SPREAD = setting("fire_spread", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting FIRE_BURN = child("fire_burn", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);
    public static final IslandSetting LIGHTNING_FIRE = child("lightning_fire", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);
    public static final IslandSetting LAVA_FIRE = child("lava_fire", BuiltInFlagGroups.ENVIRONMENT, FIRE_SPREAD, false);

    // ==================== WORLD PHYSICS & GROWTH ====================
    public static final IslandSetting LEAF_DECAY = setting("leaf_decay", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting CROP_TRAMPLE = setting("crop_trample", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting CROP_GROWTH = setting("crop_growth", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting TREE_GROWTH = setting("tree_growth", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting WATER_FLOW = setting("water_flow", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting LAVA_FLOW = setting("lava_flow", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting PISTON_USE = setting("piston_use", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting ICE_SNOW_FORM = setting("ice_snow_form", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting ICE_SNOW_MELT = setting("ice_snow_melt", BuiltInFlagGroups.ENVIRONMENT, true);

    // ==================== PLAYER ENVIRONMENT ====================
    public static final IslandSetting HUNGER_LOSS = setting("hunger_loss", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting FALL_DAMAGE = setting("fall_damage", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting TIME_LOCK_DAY = setting("time_lock_day", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting TIME_LOCK_NIGHT = setting("time_lock_night", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting WEATHER_LOCK_CLEAR = setting("weather_lock_clear", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting WEATHER_LOCK_RAIN = setting("weather_lock_rain", BuiltInFlagGroups.ENVIRONMENT, false);
    public static final IslandSetting VISITOR_INVINCIBLE = setting("visitor_invincible", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting VISITOR_KEEP_INVENTORY = setting("visitor_keep_inventory", BuiltInFlagGroups.VISITORS, false);
    public static final IslandSetting OFFLINE_REDSTONE = setting("offline_redstone", BuiltInFlagGroups.ENVIRONMENT, true);
    public static final IslandSetting OFFLINE_GROWTH = setting("offline_growth", BuiltInFlagGroups.ENVIRONMENT, true);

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
