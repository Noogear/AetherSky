package com.aether.sky.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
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
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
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
            meta.addItemFlags(ItemFlag.values());
            stack.setItemMeta(meta);
        }
        return stack;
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

    private static Component noItalic(Component c) {
        return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
