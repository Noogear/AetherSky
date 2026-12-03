package com.aether.sky.core.protection;

import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.core.config.ProtectionRulesConfig;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Thread-safe, declarative {@link ProtectionRuleRegistry} implementation backed by copy-on-write
 * pre-compiled {@link EnumMap} lookup tables for lock-free O(1) event evaluation without runtime string matching.
 */
public final class ProtectionRuleRegistryImpl implements ProtectionRuleRegistry {

    private final Map<Tag<Material>, IslandPermission> tagInteract = new LinkedHashMap<>();
    private final Map<Material, IslandPermission> explicitInteract = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configInteractOverrides = new EnumMap<>(Material.class);
    private final Set<Material> configDisabledInteract = EnumSet.noneOf(Material.class);
    private final Map<Tag<Material>, IslandPermission> configInteractTagOverrides = new LinkedHashMap<>();
    private final Set<Tag<Material>> configDisabledInteractTags = new java.util.LinkedHashSet<>();

    private final Map<Tag<Material>, IslandPermission> tagProjectile = new LinkedHashMap<>();
    private final Map<Material, IslandPermission> explicitProjectile = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configProjectileOverrides = new EnumMap<>(Material.class);
    private final Set<Material> configDisabledProjectile = EnumSet.noneOf(Material.class);
    private final Map<Tag<Material>, IslandPermission> configProjectileTagOverrides = new LinkedHashMap<>();
    private final Set<Tag<Material>> configDisabledProjectileTags = new java.util.LinkedHashSet<>();

    private final Map<Tag<Material>, IslandPermission> tagBreak = new LinkedHashMap<>();
    private final Map<Material, IslandPermission> explicitBreak = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configBreakOverrides = new EnumMap<>(Material.class);
    private final Set<Material> configDisabledBreak = EnumSet.noneOf(Material.class);
    private final Map<Tag<Material>, IslandPermission> configBreakTagOverrides = new LinkedHashMap<>();
    private final Set<Tag<Material>> configDisabledBreakTags = new java.util.LinkedHashSet<>();

    private final Map<Material, IslandPermission> explicitItemUse = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configItemUseOverrides = new EnumMap<>(Material.class);
    private final Set<Material> configDisabledItemUse = EnumSet.noneOf(Material.class);

    private final Map<Material, IslandPermission> explicitBucket = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configBucketOverrides = new EnumMap<>(Material.class);

    private final Map<Material, IslandPermission> explicitPhysical = new EnumMap<>(Material.class);
    private final Map<Material, IslandPermission> configPhysicalOverrides = new EnumMap<>(Material.class);
    private final Set<Material> explicitPhysicalTrample = EnumSet.noneOf(Material.class);
    private final Set<Material> configPhysicalTrampleOverrides = EnumSet.noneOf(Material.class);
    private final Set<Material> configDisabledPhysical = EnumSet.noneOf(Material.class);

    private volatile EnumMap<Material, IslandPermission> compiledInteract = new EnumMap<>(Material.class);
    private volatile EnumMap<Material, IslandPermission> compiledProjectile = new EnumMap<>(Material.class);
    private volatile EnumMap<Material, IslandPermission> compiledBreak = new EnumMap<>(Material.class);
    private volatile EnumMap<Material, IslandPermission> compiledItemUse = new EnumMap<>(Material.class);
    private volatile EnumMap<Material, IslandPermission> compiledBucket = new EnumMap<>(Material.class);
    private volatile EnumMap<Material, IslandPermission> compiledPhysical = new EnumMap<>(Material.class);
    private volatile Set<Material> compiledPhysicalTrample = EnumSet.of(Material.FARMLAND);

    public ProtectionRuleRegistryImpl() {
        seedDefaults();
    }

    @SuppressWarnings("deprecation")
    private synchronized void seedDefaults() {
        boolean serverAvailable = Bukkit.getServer() != null;
        for (Material mat : Material.values()) {
            String name = mat.name();
            if (name.startsWith("LEGACY_")) {
                continue;
            }
            IslandPermission interactRule = classifyDefaultInteract(mat, name, serverAvailable);
            if (interactRule != null) {
                explicitInteract.put(mat, interactRule);
            }

            IslandPermission projectileRule = classifyDefaultProjectile(mat, name);
            if (projectileRule != null) {
                explicitProjectile.put(mat, projectileRule);
            }

            IslandPermission breakRule = classifyDefaultBreak(mat);
            if (breakRule != null) {
                explicitBreak.put(mat, breakRule);
            }

            IslandPermission itemUseRule = classifyDefaultItemUse(mat, name);
            if (itemUseRule != null) {
                explicitItemUse.put(mat, itemUseRule);
            }

            IslandPermission bucketRule = classifyDefaultBucket(mat);
            if (bucketRule != null) {
                explicitBucket.put(mat, bucketRule);
            }
        }
        explicitPhysicalTrample.add(Material.FARMLAND);
        explicitPhysical.put(Material.TURTLE_EGG, BuiltInPermissions.BLOCK_BREAK);
        explicitPhysical.put(Material.SNIFFER_EGG, BuiltInPermissions.BLOCK_BREAK);
        if (serverAvailable) {
            seedBukkitTagsSafely();
        }
        rebuildInteract();
        rebuildProjectile();
        rebuildBreak();
        rebuildItemUse();
        rebuildBucket();
        rebuildPhysical();
    }

    private void seedBukkitTagsSafely() {
        tagInteract.put(Tag.BUTTONS, BuiltInPermissions.BUTTON);
        tagInteract.put(Tag.PRESSURE_PLATES, BuiltInPermissions.PRESSURE_PLATE);
        tagInteract.put(Tag.DOORS, BuiltInPermissions.DOOR);
        tagInteract.put(Tag.TRAPDOORS, BuiltInPermissions.TRAPDOOR);
        tagInteract.put(Tag.FENCE_GATES, BuiltInPermissions.FENCE_GATE);
        tagInteract.put(Tag.BEDS, BuiltInPermissions.BED);
        tagInteract.put(Tag.CANDLES, BuiltInPermissions.CANDLE_CAKE);
        tagInteract.put(Tag.CANDLE_CAKES, BuiltInPermissions.CANDLE_CAKE);
        tagInteract.put(Tag.CAULDRONS, BuiltInPermissions.CAULDRON_COMPOSTER);
        tagInteract.put(Tag.SHULKER_BOXES, BuiltInPermissions.SHULKER_BOX);
        tagInteract.put(Tag.ANVIL, BuiltInPermissions.ANVIL);

        tagProjectile.put(Tag.BUTTONS, BuiltInPermissions.BUTTON);
        tagProjectile.put(Tag.DOORS, BuiltInPermissions.DOOR);
        tagProjectile.put(Tag.TRAPDOORS, BuiltInPermissions.TRAPDOOR);
        tagProjectile.put(Tag.FENCE_GATES, BuiltInPermissions.FENCE_GATE);
    }

    @Override
    public synchronized void registerInteractBlock(Material material, IslandPermission permission) {
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(permission, "permission");
        explicitInteract.put(material, permission);
        rebuildInteract();
    }

    @Override
    public synchronized void registerInteractTag(Tag<Material> tag, IslandPermission permission) {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(permission, "permission");
        tagInteract.put(tag, permission);
        rebuildInteract();
    }

    @Override
    public synchronized void registerProjectileHit(Material material, IslandPermission permission) {
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(permission, "permission");
        explicitProjectile.put(material, permission);
        rebuildProjectile();
    }

    @Override
    public synchronized void registerProjectileTag(Tag<Material> tag, IslandPermission permission) {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(permission, "permission");
        tagProjectile.put(tag, permission);
        rebuildProjectile();
    }

    @Override
    public synchronized void unregisterInteractBlock(Material material) {
        Objects.requireNonNull(material, "material");
        explicitInteract.remove(material);
        rebuildInteract();
    }

    @Override
    public synchronized void unregisterProjectileHit(Material material) {
        Objects.requireNonNull(material, "material");
        explicitProjectile.remove(material);
        rebuildProjectile();
    }

    @Override
    public @Nullable IslandPermission resolveInteract(Material material) {
        return compiledInteract.get(material);
    }

    @Override
    public @Nullable IslandPermission resolveProjectileHit(Material material) {
        return compiledProjectile.get(material);
    }

    @Override
    public @Nullable IslandPermission resolveBreak(Material material) {
        if (material == null) {
            return BuiltInPermissions.BLOCK_BREAK;
        }
        return compiledBreak.getOrDefault(material, BuiltInPermissions.BLOCK_BREAK);
    }

    @Override
    public @Nullable IslandPermission resolveItemUse(Material material) {
        return material != null ? compiledItemUse.get(material) : null;
    }

    @Override
    public @Nullable IslandPermission resolveBucket(Material bucket, Material clickedBlock) {
        if (bucket != null) {
            IslandPermission byBucket = compiledBucket.get(bucket);
            if (byBucket != null) {
                return byBucket;
            }
        }
        if (clickedBlock != null) {
            IslandPermission byBlock = compiledBucket.get(clickedBlock);
            if (byBlock != null) {
                return byBlock;
            }
        }
        return BuiltInPermissions.BUCKET_USE;
    }

    @Override
    public @Nullable IslandPermission resolvePhysical(Material material) {
        return material != null ? compiledPhysical.get(material) : null;
    }

    @Override
    public boolean isPhysicalSettingTrample(Material material) {
        return material != null && compiledPhysicalTrample.contains(material);
    }

    @Override
    public Map<Material, IslandPermission> interactSnapshot() {
        return Collections.unmodifiableMap(new EnumMap<>(compiledInteract));
    }

    @Override
    public Map<Material, IslandPermission> projectileSnapshot() {
        return Collections.unmodifiableMap(new EnumMap<>(compiledProjectile));
    }

    /**
     * Replaces config-level YAML overrides from {@code protection-rules.yml} while preserving
     * built-in defaults and runtime addon registrations.
     */
    public synchronized void applyConfigOverrides(
            ProtectionRulesConfig config,
            PermissionRegistry registry,
            @Nullable ComponentLogger logger
    ) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(registry, "registry");
        configInteractOverrides.clear();
        configDisabledInteract.clear();
        configInteractTagOverrides.clear();
        configDisabledInteractTags.clear();
        configProjectileOverrides.clear();
        configDisabledProjectile.clear();
        configProjectileTagOverrides.clear();
        configDisabledProjectileTags.clear();
        configBreakOverrides.clear();
        configDisabledBreak.clear();
        configBreakTagOverrides.clear();
        configDisabledBreakTags.clear();
        configItemUseOverrides.clear();
        configDisabledItemUse.clear();
        configBucketOverrides.clear();
        configPhysicalOverrides.clear();
        configPhysicalTrampleOverrides.clear();
        configDisabledPhysical.clear();

        if (config.interactBlocks() != null) {
            for (Map.Entry<String, String> entry : config.interactBlocks().entrySet()) {
                applyRuleEntry(entry.getKey(), entry.getValue(), registry,
                        configInteractOverrides, configDisabledInteract, logger);
            }
        }
        if (config.disabledInteractBlocks() != null) {
            for (String rawMat : config.disabledInteractBlocks()) {
                Material mat = parseMaterial(rawMat);
                if (mat != null) {
                    configDisabledInteract.add(mat);
                } else if (logger != null) {
                    logger.warn("Unknown material '{}' in protection-rules.yml disabledInteractBlocks", rawMat);
                }
            }
        }
        if (config.interactTags() != null) {
            for (Map.Entry<String, String> entry : config.interactTags().entrySet()) {
                applyTagEntry(entry.getKey(), entry.getValue(), registry,
                        configInteractTagOverrides, configDisabledInteractTags, logger);
            }
        }
        if (config.disabledInteractTags() != null) {
            for (String rawTag : config.disabledInteractTags()) {
                Tag<Material> tag = parseBlockTag(rawTag);
                if (tag != null) {
                    configDisabledInteractTags.add(tag);
                } else if (logger != null) {
                    logger.warn("Unknown block tag '{}' in protection-rules.yml disabledInteractTags", rawTag);
                }
            }
        }

        if (config.projectileHits() != null) {
            for (Map.Entry<String, String> entry : config.projectileHits().entrySet()) {
                applyRuleEntry(entry.getKey(), entry.getValue(), registry,
                        configProjectileOverrides, configDisabledProjectile, logger);
            }
        }
        if (config.disabledProjectileHits() != null) {
            for (String rawMat : config.disabledProjectileHits()) {
                Material mat = parseMaterial(rawMat);
                if (mat != null) {
                    configDisabledProjectile.add(mat);
                } else if (logger != null) {
                    logger.warn("Unknown material '{}' in protection-rules.yml disabledProjectileHits", rawMat);
                }
            }
        }
        if (config.projectileTags() != null) {
            for (Map.Entry<String, String> entry : config.projectileTags().entrySet()) {
                applyTagEntry(entry.getKey(), entry.getValue(), registry,
                        configProjectileTagOverrides, configDisabledProjectileTags, logger);
            }
        }
        if (config.disabledProjectileTags() != null) {
            for (String rawTag : config.disabledProjectileTags()) {
                Tag<Material> tag = parseBlockTag(rawTag);
                if (tag != null) {
                    configDisabledProjectileTags.add(tag);
                } else if (logger != null) {
                    logger.warn("Unknown block tag '{}' in protection-rules.yml disabledProjectileTags", rawTag);
                }
            }
        }

        rebuildInteract();
        rebuildProjectile();

        if (config.breakBlocks() != null) {
            for (Map.Entry<String, String> entry : config.breakBlocks().entrySet()) {
                applyRuleEntry(entry.getKey(), entry.getValue(), registry,
                        configBreakOverrides, configDisabledBreak, logger);
            }
        }
        if (config.disabledBreakBlocks() != null) {
            for (String rawMat : config.disabledBreakBlocks()) {
                Material mat = parseMaterial(rawMat);
                if (mat != null) {
                    configDisabledBreak.add(mat);
                } else if (logger != null) {
                    logger.warn("Unknown material '{}' in protection-rules.yml disabledBreakBlocks", rawMat);
                }
            }
        }
        if (config.breakTags() != null) {
            for (Map.Entry<String, String> entry : config.breakTags().entrySet()) {
                applyTagEntry(entry.getKey(), entry.getValue(), registry,
                        configBreakTagOverrides, configDisabledBreakTags, logger);
            }
        }
        if (config.disabledBreakTags() != null) {
            for (String rawTag : config.disabledBreakTags()) {
                Tag<Material> tag = parseBlockTag(rawTag);
                if (tag != null) {
                    configDisabledBreakTags.add(tag);
                } else if (logger != null) {
                    logger.warn("Unknown block tag '{}' in protection-rules.yml disabledBreakTags", rawTag);
                }
            }
        }
        if (config.itemUseRules() != null) {
            for (Map.Entry<String, String> entry : config.itemUseRules().entrySet()) {
                applyRuleEntry(entry.getKey(), entry.getValue(), registry,
                        configItemUseOverrides, configDisabledItemUse, logger);
            }
        }
        if (config.disabledItemUse() != null) {
            for (String rawMat : config.disabledItemUse()) {
                Material mat = parseMaterial(rawMat);
                if (mat != null) {
                    configDisabledItemUse.add(mat);
                } else if (logger != null) {
                    logger.warn("Unknown material '{}' in protection-rules.yml disabledItemUse", rawMat);
                }
            }
        }
        if (config.bucketRules() != null) {
            Set<Material> ignored = EnumSet.noneOf(Material.class);
            for (Map.Entry<String, String> entry : config.bucketRules().entrySet()) {
                applyRuleEntry(entry.getKey(), entry.getValue(), registry,
                        configBucketOverrides, ignored, logger);
            }
        }
        if (config.physicalRules() != null) {
            for (Map.Entry<String, String> entry : config.physicalRules().entrySet()) {
                String rawVal = entry.getValue();
                if (rawVal != null && rawVal.trim().toLowerCase(Locale.ROOT).startsWith("setting:")) {
                    Material mat = parseMaterial(entry.getKey());
                    String settingKey = rawVal.trim().substring("setting:".length()).trim().toLowerCase(Locale.ROOT);
                    if (mat != null && ("crop-trample".equals(settingKey) || "crop_trample".equals(settingKey))) {
                        configPhysicalTrampleOverrides.add(mat);
                    } else if (logger != null) {
                        logger.warn("Unsupported physical setting rule '{}' for '{}' in protection-rules.yml",
                                rawVal, entry.getKey());
                    }
                    continue;
                }
                applyRuleEntry(entry.getKey(), rawVal, registry,
                        configPhysicalOverrides, configDisabledPhysical, logger);
            }
        }

        rebuildBreak();
        rebuildItemUse();
        rebuildBucket();
        rebuildPhysical();
    }

    private static void applyTagEntry(
            String rawTag,
            String rawPermission,
            PermissionRegistry registry,
            Map<Tag<Material>, IslandPermission> overrides,
            Set<Tag<Material>> disabled,
            @Nullable ComponentLogger logger
    ) {
        Tag<Material> tag = parseBlockTag(rawTag);
        if (tag == null) {
            if (logger != null) {
                logger.warn("Unknown block tag '{}' in protection-rules.yml", rawTag);
            }
            return;
        }
        if (rawPermission == null) {
            return;
        }
        String normPerm = rawPermission.trim().toLowerCase(Locale.ROOT);
        if ("none".equals(normPerm) || "off".equals(normPerm) || "disabled".equals(normPerm)) {
            disabled.add(tag);
            return;
        }
        Optional<IslandPermission> resolved = registry.getPermission(normPerm);
        if (resolved.isEmpty()) {
            if (logger != null) {
                logger.warn("Unknown permission '{}' for tag '{}' in protection-rules.yml", rawPermission, rawTag);
            }
            return;
        }
        overrides.put(tag, resolved.get());
    }

    private static @Nullable Tag<Material> parseBlockTag(@Nullable String raw) {
        if (raw == null || raw.isBlank() || Bukkit.getServer() == null) {
            return null;
        }
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("#")) {
            cleaned = cleaned.substring(1);
        }
        org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(cleaned);
        if (key == null) {
            return null;
        }
        return Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
    }

    private static void applyRuleEntry(
            String rawMaterial,
            String rawPermission,
            PermissionRegistry registry,
            Map<Material, IslandPermission> overrides,
            Set<Material> disabled,
            @Nullable ComponentLogger logger
    ) {
        Material mat = parseMaterial(rawMaterial);
        if (mat == null) {
            if (logger != null) {
                logger.warn("Unknown material '{}' in protection-rules.yml", rawMaterial);
            }
            return;
        }
        if (rawPermission == null) {
            return;
        }
        String normPerm = rawPermission.trim().toLowerCase(Locale.ROOT);
        if ("none".equals(normPerm) || "off".equals(normPerm) || "disabled".equals(normPerm)) {
            disabled.add(mat);
            return;
        }
        Optional<IslandPermission> resolved = registry.getPermission(normPerm);
        if (resolved.isEmpty()) {
            if (logger != null) {
                logger.warn("Unknown permission '{}' for material '{}' in protection-rules.yml", rawPermission, rawMaterial);
            }
            return;
        }
        overrides.put(mat, resolved.get());
    }

    private static @Nullable Material parseMaterial(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return Material.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            return Material.matchMaterial(raw.trim());
        }
    }

    private void rebuildInteract() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        if (Bukkit.getServer() != null) {
            for (var entry : tagInteract.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
        }
        next.putAll(explicitInteract);
        if (Bukkit.getServer() != null) {
            for (var entry : configInteractTagOverrides.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
            for (Tag<Material> disabledTag : configDisabledInteractTags) {
                for (Material mat : disabledTag.getValues()) {
                    next.remove(mat);
                }
            }
        }
        next.putAll(configInteractOverrides);
        configDisabledInteract.forEach(next::remove);
        this.compiledInteract = next;
    }

    private void rebuildProjectile() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        if (Bukkit.getServer() != null) {
            for (var entry : tagProjectile.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
        }
        next.putAll(explicitProjectile);
        if (Bukkit.getServer() != null) {
            for (var entry : configProjectileTagOverrides.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
            for (Tag<Material> disabledTag : configDisabledProjectileTags) {
                for (Material mat : disabledTag.getValues()) {
                    next.remove(mat);
                }
            }
        }
        next.putAll(configProjectileOverrides);
        configDisabledProjectile.forEach(next::remove);
        this.compiledProjectile = next;
    }

    private void rebuildBreak() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        if (Bukkit.getServer() != null) {
            for (var entry : tagBreak.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
        }
        next.putAll(explicitBreak);
        if (Bukkit.getServer() != null) {
            for (var entry : configBreakTagOverrides.entrySet()) {
                for (Material mat : entry.getKey().getValues()) {
                    next.put(mat, entry.getValue());
                }
            }
            for (Tag<Material> disabledTag : configDisabledBreakTags) {
                for (Material mat : disabledTag.getValues()) {
                    next.remove(mat);
                }
            }
        }
        next.putAll(configBreakOverrides);
        configDisabledBreak.forEach(next::remove);
        this.compiledBreak = next;
    }

    private void rebuildItemUse() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        next.putAll(explicitItemUse);
        next.putAll(configItemUseOverrides);
        configDisabledItemUse.forEach(next::remove);
        this.compiledItemUse = next;
    }

    private void rebuildBucket() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        next.putAll(explicitBucket);
        next.putAll(configBucketOverrides);
        this.compiledBucket = next;
    }

    private void rebuildPhysical() {
        EnumMap<Material, IslandPermission> next = new EnumMap<>(Material.class);
        next.putAll(explicitPhysical);
        next.putAll(configPhysicalOverrides);
        configDisabledPhysical.forEach(next::remove);
        this.compiledPhysical = next;

        Set<Material> trampleSet = EnumSet.noneOf(Material.class);
        trampleSet.addAll(explicitPhysicalTrample);
        trampleSet.addAll(configPhysicalTrampleOverrides);
        trampleSet.removeAll(configDisabledPhysical);
        trampleSet.removeAll(configPhysicalOverrides.keySet());
        this.compiledPhysicalTrample = Collections.unmodifiableSet(trampleSet);
    }

    private static @Nullable IslandPermission classifyDefaultBreak(Material mat) {
        if (mat == Material.SPAWNER || mat == Material.TRIAL_SPAWNER) {
            return BuiltInPermissions.BREAK_SPAWNER;
        }
        if (mat == Material.HOPPER) {
            return BuiltInPermissions.BREAK_HOPPER;
        }
        if (mat == Material.WHEAT || mat == Material.CARROTS || mat == Material.POTATOES
                || mat == Material.BEETROOTS || mat == Material.NETHER_WART || mat == Material.COCOA
                || mat == Material.SWEET_BERRY_BUSH || mat == Material.MELON || mat == Material.PUMPKIN
                || mat == Material.SUGAR_CANE || mat == Material.BAMBOO || mat == Material.TORCHFLOWER_CROP
                || mat == Material.PITCHER_CROP || mat == Material.CAVE_VINES || mat == Material.CAVE_VINES_PLANT) {
            return BuiltInPermissions.HARVEST_CROP;
        }
        return null;
    }

    private static @Nullable IslandPermission classifyDefaultItemUse(Material mat, String name) {
        if (name.endsWith("_SPAWN_EGG")) {
            return BuiltInPermissions.SPAWN_EGG;
        }
        if (mat == Material.FLINT_AND_STEEL || mat == Material.FIRE_CHARGE) {
            return BuiltInPermissions.IGNITE;
        }
        return null;
    }

    private static @Nullable IslandPermission classifyDefaultBucket(Material mat) {
        if (mat == Material.WATER_BUCKET || mat == Material.WATER || mat == Material.BUBBLE_COLUMN
                || mat == Material.KELP || mat == Material.KELP_PLANT
                || mat == Material.SEAGRASS || mat == Material.TALL_SEAGRASS) {
            return BuiltInPermissions.BUCKET_WATER;
        }
        if (mat == Material.LAVA_BUCKET || mat == Material.LAVA) {
            return BuiltInPermissions.BUCKET_LAVA;
        }
        return null;
    }

    private static @Nullable IslandPermission classifyDefaultInteract(Material type, String name, boolean serverAvailable) {
        // Containers
        if (type == Material.CHEST || type == Material.TRAPPED_CHEST || name.endsWith("COPPER_CHEST")) {
            return BuiltInPermissions.CHEST;
        }
        if (type == Material.BARREL) {
            return BuiltInPermissions.BARREL;
        }
        if (name.endsWith("SHULKER_BOX")) {
            return BuiltInPermissions.SHULKER_BOX;
        }
        if (type == Material.FURNACE || type == Material.BLAST_FURNACE || type == Material.SMOKER) {
            return BuiltInPermissions.FURNACE;
        }
        if (type == Material.HOPPER) {
            return BuiltInPermissions.HOPPER;
        }
        if (type == Material.DISPENSER || type == Material.DROPPER || type == Material.CRAFTER) {
            return BuiltInPermissions.DISPENSER_DROPPER;
        }
        if (type == Material.BREWING_STAND) {
            return BuiltInPermissions.BREWING_STAND;
        }
        if (type == Material.BEACON) {
            return BuiltInPermissions.BEACON;
        }
        if (type == Material.CHISELED_BOOKSHELF || type == Material.DECORATED_POT
                || "SHELF".equals(name) || name.endsWith("_SHELF")) {
            return BuiltInPermissions.CHISELED_BOOKSHELF;
        }
        if (type == Material.ENDER_CHEST) {
            return BuiltInPermissions.ENDER_CHEST;
        }

        // Redstone
        if (name.endsWith("_BUTTON")) {
            return BuiltInPermissions.BUTTON;
        }
        if (type == Material.LEVER) {
            return BuiltInPermissions.LEVER;
        }
        if (name.endsWith("_PRESSURE_PLATE") || type == Material.TRIPWIRE || type == Material.TRIPWIRE_HOOK) {
            return BuiltInPermissions.PRESSURE_PLATE;
        }
        if (type == Material.REPEATER || type == Material.COMPARATOR || type == Material.DAYLIGHT_DETECTOR
                || type == Material.REDSTONE_WIRE || type == Material.TARGET || type == Material.BELL
                || name.endsWith("COPPER_BULB")) {
            return BuiltInPermissions.REDSTONE_COMPONENTS;
        }
        if (type == Material.NOTE_BLOCK || type == Material.JUKEBOX) {
            return BuiltInPermissions.NOTE_JUKEBOX;
        }

        // Access & Utilities
        if (name.endsWith("_TRAPDOOR")) {
            return BuiltInPermissions.TRAPDOOR;
        }
        if (name.endsWith("_DOOR")) {
            return BuiltInPermissions.DOOR;
        }
        if (name.endsWith("_FENCE_GATE")) {
            return BuiltInPermissions.FENCE_GATE;
        }
        if (type == Material.CRAFTING_TABLE || type == Material.CARTOGRAPHY_TABLE
                || type == Material.GRINDSTONE || type == Material.LOOM
                || type == Material.SMITHING_TABLE || type == Material.STONECUTTER) {
            return BuiltInPermissions.WORKSTATION;
        }
        if (type == Material.ANVIL || type == Material.CHIPPED_ANVIL || type == Material.DAMAGED_ANVIL) {
            return BuiltInPermissions.ANVIL;
        }
        if (type == Material.ENCHANTING_TABLE) {
            return BuiltInPermissions.ENCHANTING;
        }
        if (name.endsWith("_BED") || type == Material.RESPAWN_ANCHOR) {
            return BuiltInPermissions.BED;
        }
        if (type == Material.FLOWER_POT || name.startsWith("POTTED_")) {
            return BuiltInPermissions.FLOWER_POT;
        }
        if (type == Material.LECTERN) {
            return BuiltInPermissions.LECTERN;
        }
        if (name.endsWith("_CANDLE") || name.endsWith("_CANDLE_CAKE") || type == Material.CAKE) {
            return BuiltInPermissions.CANDLE_CAKE;
        }
        if (type == Material.CAULDRON || name.endsWith("_CAULDRON") || type == Material.COMPOSTER
                || type == Material.BEEHIVE || type == Material.BEE_NEST) {
            return BuiltInPermissions.CAULDRON_COMPOSTER;
        }
        if (type == Material.DRAGON_EGG) {
            return BuiltInPermissions.DRAGON_EGG;
        }

        if (serverAvailable && type.isBlock() && type.isInteractable()) {
            return BuiltInPermissions.INTERACT_BLOCK;
        }
        return null;
    }

    private static @Nullable IslandPermission classifyDefaultProjectile(Material type, String name) {
        if (type == Material.TNT || type == Material.CHORUS_FLOWER || type == Material.DECORATED_POT) {
            return BuiltInPermissions.BLOCK_BREAK;
        }
        if (name.endsWith("_BUTTON")) {
            return BuiltInPermissions.BUTTON;
        }
        if (name.endsWith("_TRAPDOOR")) {
            return BuiltInPermissions.TRAPDOOR;
        }
        if (name.endsWith("_DOOR")) {
            return BuiltInPermissions.DOOR;
        }
        if (name.endsWith("_FENCE_GATE")) {
            return BuiltInPermissions.FENCE_GATE;
        }
        if (type == Material.LEVER) {
            return BuiltInPermissions.LEVER;
        }
        if (name.endsWith("COPPER_BULB") || type == Material.TARGET || type == Material.BELL) {
            return BuiltInPermissions.REDSTONE_COMPONENTS;
        }
        return null;
    }
}
