package com.aether.sky.api.protection;

import com.aether.sky.api.permission.IslandPermission;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Declarative registry mapping Bukkit {@link Material} and {@link Tag} rules to
 * {@link IslandPermission} checks with pre-compiled O(1) lookup tables on hot event paths.
 */
public interface ProtectionRuleRegistry {

    /**
     * Registers or overrides the permission required to interact with a specific block material.
     */
    void registerInteractBlock(Material material, IslandPermission permission);

    /**
     * Registers or overrides the permission required to interact with all materials in a Bukkit {@link Tag}.
     */
    void registerInteractTag(Tag<Material> tag, IslandPermission permission);

    /**
     * Registers or overrides the permission required when a player projectile hits a specific block material.
     */
    void registerProjectileHit(Material material, IslandPermission permission);

    /**
     * Registers or overrides the permission required when a player projectile hits any material in a Bukkit {@link Tag}.
     */
    void registerProjectileTag(Tag<Material> tag, IslandPermission permission);

    void unregisterInteractBlock(Material material);

    void unregisterProjectileHit(Material material);

    @Nullable IslandPermission resolveInteract(Material material);

    @Nullable IslandPermission resolveProjectileHit(Material material);

    default @Nullable IslandPermission resolveBreak(Material material) {
        return null;
    }

    default @Nullable IslandPermission resolveItemUse(Material material) {
        return null;
    }

    default @Nullable IslandPermission resolveBucket(Material bucket, Material clickedBlock) {
        return null;
    }

    default @Nullable IslandPermission resolvePhysical(Material material) {
        return null;
    }

    default boolean isPhysicalSettingTrample(Material material) {
        return material == Material.FARMLAND;
    }

    Map<Material, IslandPermission> interactSnapshot();

    Map<Material, IslandPermission> projectileSnapshot();
}
