package com.aether.sky.addon.biomes;

import com.aether.runtime.PaperMaterials;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Unified biome key resolver (supporting both vanilla and custom datapack namespaces)
 * and curated catalog lookup for permissions, dimension filters, pricing, icons, and display names.
 */
public final class BiomeCatalog {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    public record CatalogEntry(
            NamespacedKey key,
            @Nullable Biome biome,
            String displayNameRaw,
            List<String> description,
            Material icon,
            double baseCostOverride,
            @Nullable String permission,
            Set<World.Environment> allowedEnvironments
    ) {
        public boolean supportsEnvironment(World.Environment environment) {
            return allowedEnvironments.isEmpty() || allowedEnvironments.contains(environment);
        }

        public String shortOrFullKey() {
            return NamespacedKey.MINECRAFT.equals(key.namespace()) ? key.value() : key.asString();
        }

        public Component displayComponent() {
            if (displayNameRaw != null && !displayNameRaw.isBlank()) {
                return MM.deserialize(displayNameRaw);
            }
            if (biome != null) {
                return Component.translatable(biome.translationKey());
            }
            return Component.translatable("biome." + key.namespace() + "." + key.value());
        }

        public boolean hasPermission(Player player) {
            if (permission == null || permission.isBlank()) {
                return true;
            }
            return player.hasPermission(BiomesFlags.ADMIN_BYPASS) || player.hasPermission(permission.trim());
        }
    }

    private final Map<NamespacedKey, CatalogEntry> entriesByKey;
    private final List<CatalogEntry> orderedEntries;

    private BiomeCatalog(Map<NamespacedKey, CatalogEntry> entriesByKey, List<CatalogEntry> orderedEntries) {
        this.entriesByKey = Collections.unmodifiableMap(entriesByKey);
        this.orderedEntries = Collections.unmodifiableList(orderedEntries);
    }

    public static BiomeCatalog fromConfig(BiomesConfig config) {
        Map<NamespacedKey, CatalogEntry> byKey = new LinkedHashMap<>();
        List<CatalogEntry> ordered = new ArrayList<>();
        Map<String, BiomesConfig.BiomeEntryConfig> raw = config != null && config.biomes() != null
                ? config.biomes()
                : BiomesConfig.defaultCatalog();

        for (Map.Entry<String, BiomesConfig.BiomeEntryConfig> e : raw.entrySet()) {
            NamespacedKey key = parseKey(e.getKey());
            if (key == null || e.getValue() == null) {
                continue;
            }
            BiomesConfig.BiomeEntryConfig cfg = e.getValue();
            Biome resolvedBiome = resolveBiome(key);
            if (Bukkit.getServer() != null && resolvedBiome == null) {
                continue;
            }
            Material icon = resolveIcon(cfg.icon());
            Set<World.Environment> envs = parseEnvironments(cfg.environments());
            CatalogEntry entry = new CatalogEntry(
                    key,
                    resolvedBiome,
                    cfg.displayName(),
                    cfg.description(),
                    icon,
                    cfg.cost(),
                    cfg.permission() != null && !cfg.permission().isBlank() ? cfg.permission().trim() : null,
                    envs
            );
            byKey.put(key, entry);
            ordered.add(entry);
        }
        return new BiomeCatalog(byKey, ordered);
    }

    public List<CatalogEntry> allEntries() {
        return orderedEntries;
    }

    public List<CatalogEntry> entriesForEnvironment(@Nullable World.Environment environment) {
        if (environment == null) {
            return orderedEntries;
        }
        List<CatalogEntry> filtered = new ArrayList<>(orderedEntries.size());
        for (CatalogEntry entry : orderedEntries) {
            if (entry.supportsEnvironment(environment)) {
                filtered.add(entry);
            }
        }
        return Collections.unmodifiableList(filtered);
    }

    public Optional<CatalogEntry> find(NamespacedKey key) {
        return key == null ? Optional.empty() : Optional.ofNullable(entriesByKey.get(key));
    }

    public double computeCost(BiomesConfig config, @Nullable CatalogEntry entry, BiomeScope scope) {
        if (config == null) {
            return 0.0;
        }
        double base;
        if (entry != null && entry.baseCostOverride() >= 0.0) {
            base = entry.baseCostOverride();
        } else {
            base = Math.max(0.0, config.defaultCost());
        }
        double total = base * config.multiplierFor(scope);
        return Math.max(0.0, Math.round(total * 100.0) / 100.0);
    }

    public static @Nullable NamespacedKey parseKey(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
    }

    @SuppressWarnings("UnstableApiUsage")
    public static @Nullable Biome resolveBiome(@Nullable NamespacedKey key) {
        if (key == null || Bukkit.getServer() == null) {
            return null;
        }
        try {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static @Nullable Biome resolveBiome(@Nullable String raw) {
        return resolveBiome(parseKey(raw));
    }

    @SuppressWarnings("UnstableApiUsage")
    public static List<String> allRegistrySuggestions() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        try {
            var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
            List<String> out = new ArrayList<>();
            for (Biome biome : reg) {
                NamespacedKey key = reg.getKey(biome);
                if (key == null) {
                    continue;
                }
                if (NamespacedKey.MINECRAFT.equals(key.namespace())) {
                    out.add(key.value());
                } else {
                    out.add(key.asString());
                }
            }
            return out;
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    public static String formatKey(@Nullable NamespacedKey key) {
        if (key == null) {
            return "-";
        }
        return NamespacedKey.MINECRAFT.equals(key.namespace()) ? key.value() : key.asString();
    }

    public static Component localizedName(@Nullable Biome biome, @Nullable NamespacedKey key) {
        if (biome != null) {
            return Component.translatable(biome.translationKey());
        }
        if (key != null) {
            return Component.translatable("biome." + key.namespace() + "." + key.value());
        }
        return Component.text("-");
    }

    private static Material resolveIcon(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return Material.GRASS_BLOCK;
        }
        Material mat = PaperMaterials.find(raw.trim().toUpperCase(Locale.ROOT));
        return mat != null ? mat : Material.GRASS_BLOCK;
    }

    private static Set<World.Environment> parseEnvironments(@Nullable List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        EnumSet<World.Environment> set = EnumSet.noneOf(World.Environment.class);
        for (String item : raw) {
            if (item == null || item.isBlank()) {
                continue;
            }
            switch (item.trim().toUpperCase(Locale.ROOT)) {
                case "NORMAL", "OVERWORLD" -> set.add(World.Environment.NORMAL);
                case "NETHER", "THE_NETHER" -> set.add(World.Environment.NETHER);
                case "THE_END", "END" -> set.add(World.Environment.THE_END);
                default -> {
                }
            }
        }
        return Collections.unmodifiableSet(set);
    }
}
