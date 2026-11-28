package com.aether.sky.ui;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Adventure-friendly ItemStack builder utilities for Sparrow-UI chest menus.
 */
final class UiItems {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private UiItems() {
    }

    static Component mm(String miniMessage) {
        return MM.deserialize(miniMessage).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    static Component mm(String miniMessage, TagResolver... resolvers) {
        return MM.deserialize(miniMessage, resolvers).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    static Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack filler(Material material) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(" "));
            meta.setHideTooltip(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    static ItemStack button(Material material, Component name, Component... lore) {
        return button(material, name, List.of(lore), false);
    }

    static ItemStack button(Material material, Component name, List<Component> lore, boolean glowing) {
        ItemStack stack = new ItemStack(material);
        applyMeta(stack, name, lore, glowing, null);
        return stack;
    }

    /**
     * Builds a rich icon button supporting vanilla {@link Material}, {@code head:<base64>} /
     * {@code base64:<base64>} player-head textures, {@code player:<name>} skulls, and Paper
     * 1.21.4+ {@code MATERIAL|namespace:model_key} or {@code namespace:model_key} item models.
     */
    static ItemStack iconButton(
            @Nullable String iconSpec,
            Material fallback,
            Component name,
            List<Component> lore,
            boolean glowing
    ) {
        String spec = iconSpec != null ? iconSpec.trim() : "";
        if (spec.isEmpty()) {
            return button(fallback, name, lore, glowing);
        }
        if (spec.startsWith("head:") || spec.startsWith("base64:")) {
            String base64 = spec.substring(spec.indexOf(':') + 1).trim();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (!base64.isEmpty() && head.getItemMeta() instanceof SkullMeta skullMeta) {
                PlayerProfile profile = Bukkit.createProfile(
                        UUID.nameUUIDFromBytes(base64.getBytes(StandardCharsets.UTF_8)));
                profile.setProperty(new ProfileProperty("textures", base64));
                skullMeta.setPlayerProfile(profile);
                head.setItemMeta(skullMeta);
            }
            applyMeta(head, name, lore, glowing, null);
            return head;
        }
        if (spec.startsWith("player:")) {
            String playerName = spec.substring("player:".length()).trim();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (!playerName.isEmpty() && head.getItemMeta() instanceof SkullMeta skullMeta) {
                skullMeta.setPlayerProfile(Bukkit.createProfile(playerName));
                head.setItemMeta(skullMeta);
            }
            applyMeta(head, name, lore, glowing, null);
            return head;
        }
        int pipe = spec.indexOf('|');
        if (pipe > 0) {
            String matPart = spec.substring(0, pipe).trim();
            String modelPart = spec.substring(pipe + 1).trim();
            Material mat = Material.matchMaterial(matPart);
            if (mat == null || !mat.isItem()) {
                mat = fallback;
            }
            ItemStack stack = new ItemStack(mat);
            applyMeta(stack, name, lore, glowing, NamespacedKey.fromString(modelPart));
            return stack;
        }
        Material direct = Material.matchMaterial(spec);
        if (direct != null && direct.isItem()) {
            return button(direct, name, lore, glowing);
        }
        if (spec.contains(":")) {
            NamespacedKey modelKey = NamespacedKey.fromString(spec);
            if (modelKey != null) {
                ItemStack stack = new ItemStack(Material.PAPER);
                applyMeta(stack, name, lore, glowing, modelKey);
                return stack;
            }
        }
        return button(fallback, name, lore, glowing);
    }

    private static void applyMeta(
            ItemStack stack,
            Component name,
            List<Component> lore,
            boolean glowing,
            @Nullable NamespacedKey itemModel
    ) {
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.displayName(noItalic(name));
        if (lore != null && !lore.isEmpty()) {
            List<Component> clean = new ArrayList<>(lore.size());
            for (Component c : lore) {
                clean.add(noItalic(c));
            }
            meta.lore(clean);
        }
        if (glowing) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (itemModel != null) {
            meta.setItemModel(itemModel);
        }
        meta.addItemFlags(ItemFlag.values());
        stack.setItemMeta(meta);
    }

    static ItemStack playerHead(UUID playerId, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta raw = stack.getItemMeta();
        if (raw instanceof SkullMeta meta) {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
            meta.setOwningPlayer(offline);
            meta.displayName(noItalic(name));
            if (lore != null && !lore.isEmpty()) {
                List<Component> clean = new ArrayList<>(lore.size());
                for (Component c : lore) {
                    clean.add(noItalic(c));
                }
                meta.lore(clean);
            }
            meta.addItemFlags(ItemFlag.values());
            stack.setItemMeta(meta);
        }
        return stack;
    }

    static ItemStack fromConfig(
            @Nullable MenuItemConfig cfg,
            Material fallbackMaterial,
            @Nullable Component fallbackName,
            @Nullable List<Component> fallbackLore,
            boolean fallbackGlow,
            @Nullable UUID headOwner,
            TagResolver... resolvers
    ) {
        Material mat = fallbackMaterial != null && fallbackMaterial.isItem() ? fallbackMaterial : Material.STONE;
        NamespacedKey parsedPipeModel = null;
        if (cfg != null && cfg.material() != null && !cfg.material().isBlank()) {
            String rawMat = cfg.material().trim();
            int pipe = rawMat.indexOf('|');
            if (pipe > 0) {
                Material m = Material.matchMaterial(rawMat.substring(0, pipe).trim());
                if (m != null && m.isItem()) {
                    mat = m;
                }
                parsedPipeModel = NamespacedKey.fromString(rawMat.substring(pipe + 1).trim());
            } else {
                Material m = Material.matchMaterial(rawMat);
                if (m != null && m.isItem()) {
                    mat = m;
                }
            }
        }
        if (cfg != null && cfg.head() != null && !cfg.head().isBlank() && mat != Material.PLAYER_HEAD) {
            if (cfg.material() == null || cfg.material().isBlank()) {
                mat = Material.PLAYER_HEAD;
            }
        }
        int amount = cfg != null ? cfg.amount() : 1;
        ItemStack stack = new ItemStack(mat, amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        Component resolvedName = cfg != null && cfg.name() != null
                ? mm(cfg.name(), resolvers)
                : fallbackName;
        if (resolvedName != null) {
            meta.displayName(noItalic(resolvedName));
        }
        List<Component> resolvedLore;
        if (cfg != null && cfg.lore() != null && !cfg.lore().isEmpty()) {
            resolvedLore = new ArrayList<>(cfg.lore().size());
            for (String line : cfg.lore()) {
                resolvedLore.add(noItalic(mm(line, resolvers)));
            }
        } else if (fallbackLore != null && !fallbackLore.isEmpty()) {
            resolvedLore = new ArrayList<>(fallbackLore.size());
            for (Component c : fallbackLore) {
                resolvedLore.add(noItalic(c));
            }
        } else {
            resolvedLore = List.of();
        }
        if (!resolvedLore.isEmpty()) {
            meta.lore(resolvedLore);
        }
        if (fallbackGlow || (cfg != null && cfg.glow())) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (cfg != null && cfg.hideTooltip()) {
            meta.setHideTooltip(true);
        }
        NamespacedKey modelKey = parsedPipeModel;
        if (cfg != null && cfg.itemModel() != null && !cfg.itemModel().isBlank()) {
            modelKey = NamespacedKey.fromString(cfg.itemModel().trim());
        }
        if (modelKey != null) {
            meta.setItemModel(modelKey);
        }
        if (cfg != null && cfg.customModelData() != null) {
            CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
            cmd.setFloats(List.of(cfg.customModelData().floatValue()));
            meta.setCustomModelDataComponent(cmd);
        }
        if (meta instanceof SkullMeta skullMeta) {
            applySkullSource(skullMeta, cfg != null ? cfg.head() : null, headOwner);
        }
        if (cfg != null && cfg.color() != null && !cfg.color().isBlank()) {
            Color rgb = parseColor(cfg.color());
            if (rgb != null) {
                if (meta instanceof LeatherArmorMeta leather) {
                    leather.setColor(rgb);
                } else if (meta instanceof PotionMeta potion) {
                    potion.setColor(rgb);
                } else if (meta instanceof MapMeta mapMeta) {
                    mapMeta.setColor(rgb);
                }
            }
        }
        if (cfg != null && cfg.itemFlags() != null && !cfg.itemFlags().isEmpty()) {
            for (String rawFlag : cfg.itemFlags()) {
                try {
                    meta.addItemFlags(ItemFlag.valueOf(rawFlag.trim().toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } else {
            meta.addItemFlags(ItemFlag.values());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    static void playClickSound(Player player, @Nullable MenuItemConfig cfg) {
        if (cfg == null || cfg.clickSound() == null || cfg.clickSound().isBlank()) {
            return;
        }
        try {
            Key key = Key.key(cfg.clickSound().trim().toLowerCase(Locale.ROOT));
            player.playSound(Sound.sound(key, Sound.Source.PLAYER, 0.7f, 1.0f));
        } catch (Throwable ignored) {
        }
    }

    private static void applySkullSource(SkullMeta skullMeta, @Nullable String headSpec, @Nullable UUID fallbackOwner) {
        String spec = headSpec != null ? headSpec.trim() : "";
        if (!spec.isEmpty()) {
            if (spec.startsWith("head:") || spec.startsWith("base64:")) {
                String base64 = spec.substring(spec.indexOf(':') + 1).trim();
                if (!base64.isEmpty()) {
                    PlayerProfile profile = Bukkit.createProfile(
                            UUID.nameUUIDFromBytes(base64.getBytes(StandardCharsets.UTF_8)));
                    profile.setProperty(new ProfileProperty("textures", base64));
                    skullMeta.setPlayerProfile(profile);
                    return;
                }
            } else if (spec.length() > 40 && !spec.contains(" ")) {
                PlayerProfile profile = Bukkit.createProfile(
                        UUID.nameUUIDFromBytes(spec.getBytes(StandardCharsets.UTF_8)));
                profile.setProperty(new ProfileProperty("textures", spec));
                skullMeta.setPlayerProfile(profile);
                return;
            } else if (spec.startsWith("player:")) {
                String playerName = spec.substring("player:".length()).trim();
                if (!playerName.isEmpty()) {
                    skullMeta.setPlayerProfile(Bukkit.createProfile(playerName));
                    return;
                }
            } else if (!spec.equalsIgnoreCase("<owner>")) {
                try {
                    skullMeta.setOwningPlayer(Bukkit.getOfflinePlayer(UUID.fromString(spec)));
                    return;
                } catch (IllegalArgumentException ignored) {
                    skullMeta.setPlayerProfile(Bukkit.createProfile(spec));
                    return;
                }
            }
        }
        if (fallbackOwner != null) {
            skullMeta.setOwningPlayer(Bukkit.getOfflinePlayer(fallbackOwner));
        }
    }

    private static @Nullable Color parseColor(String raw) {
        String s = raw.trim();
        try {
            if (s.startsWith("#")) {
                return Color.fromRGB(Integer.parseInt(s.substring(1), 16) & 0xFFFFFF);
            }
            if (s.contains(",")) {
                String[] parts = s.split(",");
                if (parts.length >= 3) {
                    int r = Math.max(0, Math.min(255, Integer.parseInt(parts[0].trim())));
                    int g = Math.max(0, Math.min(255, Integer.parseInt(parts[1].trim())));
                    int b = Math.max(0, Math.min(255, Integer.parseInt(parts[2].trim())));
                    return Color.fromRGB(r, g, b);
                }
            }
            return Color.fromRGB(Integer.parseInt(s) & 0xFFFFFF);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Component noItalic(Component c) {
        return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
