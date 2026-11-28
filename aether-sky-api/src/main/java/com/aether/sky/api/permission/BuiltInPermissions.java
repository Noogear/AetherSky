package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;

import java.util.List;

/**
 * Built-in hierarchical player permissions shipped with AetherSky core.
 * Coarse parent permissions remain valid for templates and legacy overrides,
 * while fine-grained child permissions allow per-block, per-container, per-entity, and per-item control.
 */
public final class BuiltInPermissions {

    private static final String NS = "aethersky";

    // ==================== BLOCKS ====================
    public static final IslandPermission BLOCK_BREAK = perm("block_break", BuiltInFlagGroups.BLOCKS, false, true);
    public static final IslandPermission BREAK_SPAWNER = child("break_spawner", BuiltInFlagGroups.BLOCKS, BLOCK_BREAK, false, true);
    public static final IslandPermission BREAK_HOPPER = child("break_hopper", BuiltInFlagGroups.BLOCKS, BLOCK_BREAK, false, true);
    public static final IslandPermission HARVEST_CROP = child("harvest_crop", BuiltInFlagGroups.BLOCKS, BLOCK_BREAK, false, true);

    public static final IslandPermission BLOCK_PLACE = perm("block_place", BuiltInFlagGroups.BLOCKS, false, true);
    public static final IslandPermission IGNITE = child("ignite", BuiltInFlagGroups.BLOCKS, BLOCK_PLACE, false, true);
    public static final IslandPermission FROST_WALKER = child("frost_walker", BuiltInFlagGroups.BLOCKS, BLOCK_PLACE, false, true);
    public static final IslandPermission FERTILIZE = child("fertilize", BuiltInFlagGroups.BLOCKS, BLOCK_PLACE, false, true);
    public static final IslandPermission SPAWN_EGG = child("spawn_egg", BuiltInFlagGroups.BLOCKS, BLOCK_PLACE, false, true);

    public static final IslandPermission BUCKET_USE = perm("bucket_use", BuiltInFlagGroups.BLOCKS, false, true);
    public static final IslandPermission BUCKET_WATER = child("bucket_water", BuiltInFlagGroups.BLOCKS, BUCKET_USE, false, true);
    public static final IslandPermission BUCKET_LAVA = child("bucket_lava", BuiltInFlagGroups.BLOCKS, BUCKET_USE, false, true);
    public static final IslandPermission BUCKET_ENTITY = child("bucket_entity", BuiltInFlagGroups.BLOCKS, BUCKET_USE, false, true);
    public static final IslandPermission MILKING = child("milking", BuiltInFlagGroups.BLOCKS, BUCKET_USE, false, true);

    // ==================== CONTAINERS ====================
    public static final IslandPermission CONTAINER_OPEN = perm("container_open", BuiltInFlagGroups.CONTAINERS, false, true);
    public static final IslandPermission CHEST = child("chest", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission BARREL = child("barrel", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission SHULKER_BOX = child("shulker_box", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission FURNACE = child("furnace", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission HOPPER = child("hopper", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission DISPENSER_DROPPER = child("dispenser_dropper", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission BREWING_STAND = child("brewing_stand", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission BEACON = child("beacon", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);
    public static final IslandPermission CHISELED_BOOKSHELF = child("chiseled_bookshelf", BuiltInFlagGroups.CONTAINERS, CONTAINER_OPEN, false, true);

    // ==================== INTERACTION ====================
    public static final IslandPermission INTERACT_BLOCK = perm("interact_block", BuiltInFlagGroups.INTERACTION, false, true);
    public static final IslandPermission DOOR = child("door", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission TRAPDOOR = child("trapdoor", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission FENCE_GATE = child("fence_gate", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission WORKSTATION = child("workstation", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission ANVIL = child("anvil", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission ENCHANTING = child("enchanting", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission ENDER_CHEST = child("ender_chest", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission BED = child("bed", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission SIGN_EDIT = child("sign_edit", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission FLOWER_POT = child("flower_pot", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission LECTERN = child("lectern", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission CANDLE_CAKE = child("candle_cake", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission CAULDRON_COMPOSTER = child("cauldron_composter", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);
    public static final IslandPermission DRAGON_EGG = child("dragon_egg", BuiltInFlagGroups.INTERACTION, INTERACT_BLOCK, false, true);

    // ==================== REDSTONE ====================
    public static final IslandPermission REDSTONE = perm("redstone", BuiltInFlagGroups.REDSTONE, false, true);
    public static final IslandPermission BUTTON = child("button", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);
    public static final IslandPermission LEVER = child("lever", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);
    public static final IslandPermission PRESSURE_PLATE = child("pressure_plate", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);
    public static final IslandPermission REDSTONE_COMPONENTS = child("redstone_components", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);
    public static final IslandPermission NOTE_JUKEBOX = child("note_jukebox", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);
    public static final IslandPermission SCULK_TRIGGER = child("sculk_trigger", BuiltInFlagGroups.REDSTONE, REDSTONE, false, true);

    // ==================== ENTITIES & VEHICLES ====================
    public static final IslandPermission INTERACT_ENTITY = perm("interact_entity", BuiltInFlagGroups.ENTITIES, false, true);
    public static final IslandPermission VILLAGER_TRADE = child("villager_trade", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission ARMOR_STAND = child("armor_stand", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission ITEM_FRAME = child("item_frame", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission ANIMAL_BREED = child("animal_breed", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission ANIMAL_TAME = child("animal_tame", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission ANIMAL_SHEAR = child("animal_shear", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission LEASH = child("leash", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission FISHING = child("fishing", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission NAME_TAG = child("name_tag", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission DYE_ENTITY = child("dye_entity", BuiltInFlagGroups.ENTITIES, INTERACT_ENTITY, false, true);
    public static final IslandPermission HANGING_MODIFY = child("hanging_modify", BuiltInFlagGroups.ENTITIES, BLOCK_BREAK, false, true);

    public static final IslandPermission VEHICLE_USE = perm("vehicle_use", BuiltInFlagGroups.ENTITIES, false, true);
    public static final IslandPermission VEHICLE_PLACE = child("vehicle_place", BuiltInFlagGroups.ENTITIES, VEHICLE_USE, false, true);
    public static final IslandPermission VEHICLE_DESTROY = child("vehicle_destroy", BuiltInFlagGroups.ENTITIES, VEHICLE_USE, false, true);
    public static final IslandPermission RIDE_ENTITY = child("ride_entity", BuiltInFlagGroups.ENTITIES, VEHICLE_USE, false, true);

    // ==================== COMBAT ====================
    public static final IslandPermission DAMAGE_PASSIVE = perm("damage_passive", BuiltInFlagGroups.COMBAT, false, true);
    public static final IslandPermission DAMAGE_HOSTILE = perm("damage_hostile", BuiltInFlagGroups.COMBAT, false, true);
    public static final IslandPermission DAMAGE_PLAYER = perm("damage_player", BuiltInFlagGroups.COMBAT, false, false);
    public static final IslandPermission POTION_THROW = child("potion_throw", BuiltInFlagGroups.COMBAT, DAMAGE_PASSIVE, false, true);
    public static final IslandPermission PROJECTILE_THROW = child("projectile_throw", BuiltInFlagGroups.COMBAT, INTERACT_ENTITY, false, true);
    public static final IslandPermission EXP_BOTTLE = child("exp_bottle", BuiltInFlagGroups.COMBAT, INTERACT_BLOCK, false, true);

    // ==================== MOVEMENT & ITEMS ====================
    public static final IslandPermission ITEM_DROP = perm("item_drop", BuiltInFlagGroups.MOVEMENT_ITEMS, false, true);
    public static final IslandPermission ITEM_PICKUP = perm("item_pickup", BuiltInFlagGroups.MOVEMENT_ITEMS, false, true);
    public static final IslandPermission EXPERIENCE_PICKUP = child("experience_pickup", BuiltInFlagGroups.MOVEMENT_ITEMS, ITEM_PICKUP, false, true);
    public static final IslandPermission TELEPORT_HOME = perm("teleport_home", BuiltInFlagGroups.MOVEMENT_ITEMS, true, true);
    public static final IslandPermission ENDER_PEARL = child("ender_pearl", BuiltInFlagGroups.MOVEMENT_ITEMS, TELEPORT_HOME, false, true);
    public static final IslandPermission CHORUS_FRUIT = child("chorus_fruit", BuiltInFlagGroups.MOVEMENT_ITEMS, TELEPORT_HOME, false, true);
    public static final IslandPermission ELYTRA_GLIDE = child("elytra_glide", BuiltInFlagGroups.MOVEMENT_ITEMS, TELEPORT_HOME, true, true);
    public static final IslandPermission PORTAL_USE = child("portal_use", BuiltInFlagGroups.MOVEMENT_ITEMS, TELEPORT_HOME, false, true);
    public static final IslandPermission ISLAND_FLY = perm("island_fly", BuiltInFlagGroups.MOVEMENT_ITEMS, false, true);

    // ==================== MANAGEMENT ====================
    public static final IslandPermission INVITE_MEMBER = perm("invite_member", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission KICK_MEMBER = perm("kick_member", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission BAN_PLAYER = perm("ban_player", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission MANAGE_ROLES = perm("manage_roles", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission MANAGE_TEMPLATES = perm("manage_templates", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission MANAGE_SETTINGS = perm("manage_settings", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission MANAGE_BORDER = perm("manage_border", BuiltInFlagGroups.MANAGEMENT, false, false);
    public static final IslandPermission ADMIN_OVERRIDE = perm("admin_override", BuiltInFlagGroups.MANAGEMENT, false, false);

    private BuiltInPermissions() {
    }

    private static IslandPermission perm(String key, FlagGroup group, boolean defaultGuest, boolean defaultMember) {
        return IslandPermission.of(new NamespacedKey(NS, key), group, defaultGuest, defaultMember);
    }

    private static IslandPermission child(
            String key,
            FlagGroup group,
            IslandPermission parent,
            boolean defaultGuest,
            boolean defaultMember
    ) {
        return IslandPermission.childOf(new NamespacedKey(NS, key), group, parent, defaultGuest, defaultMember);
    }

    public static List<IslandPermission> all() {
        return List.of(
                BLOCK_BREAK, BREAK_SPAWNER, BREAK_HOPPER, HARVEST_CROP,
                BLOCK_PLACE, IGNITE, FROST_WALKER, FERTILIZE, SPAWN_EGG,
                BUCKET_USE, BUCKET_WATER, BUCKET_LAVA, BUCKET_ENTITY, MILKING,
                CONTAINER_OPEN, CHEST, BARREL, SHULKER_BOX, FURNACE, HOPPER, DISPENSER_DROPPER,
                BREWING_STAND, BEACON, CHISELED_BOOKSHELF,
                INTERACT_BLOCK, DOOR, TRAPDOOR, FENCE_GATE, WORKSTATION, ANVIL, ENCHANTING, ENDER_CHEST,
                BED, SIGN_EDIT, FLOWER_POT, LECTERN, CANDLE_CAKE, CAULDRON_COMPOSTER, DRAGON_EGG,
                REDSTONE, BUTTON, LEVER, PRESSURE_PLATE, REDSTONE_COMPONENTS, NOTE_JUKEBOX, SCULK_TRIGGER,
                INTERACT_ENTITY, VILLAGER_TRADE, ARMOR_STAND, ITEM_FRAME, ANIMAL_BREED, ANIMAL_TAME,
                ANIMAL_SHEAR, LEASH, FISHING, NAME_TAG, DYE_ENTITY, HANGING_MODIFY,
                VEHICLE_USE, VEHICLE_PLACE, VEHICLE_DESTROY, RIDE_ENTITY,
                DAMAGE_PASSIVE, DAMAGE_HOSTILE, DAMAGE_PLAYER, POTION_THROW, PROJECTILE_THROW, EXP_BOTTLE,
                ITEM_DROP, ITEM_PICKUP, EXPERIENCE_PICKUP, TELEPORT_HOME, ENDER_PEARL, CHORUS_FRUIT,
                ELYTRA_GLIDE, PORTAL_USE, ISLAND_FLY,
                INVITE_MEMBER, KICK_MEMBER, BAN_PLAYER, MANAGE_ROLES, MANAGE_TEMPLATES,
                MANAGE_SETTINGS, MANAGE_BORDER, ADMIN_OVERRIDE
        );
    }
}
