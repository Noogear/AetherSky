package com.aether.sky.ui;

import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Thin adapter delegating chest GUI item rendering and click sounds to {@link GuiItems}.
 */
final class UiItems {

    private UiItems() {
    }

    static Component mm(String miniMessage) {
        return GuiItems.mm(miniMessage);
    }

    static Component mm(String miniMessage, TagResolver... resolvers) {
        return GuiItems.mm(miniMessage, resolvers);
    }

    static Component plain(String text, NamedTextColor color) {
        return GuiItems.plain(text, color);
    }

    static ItemStack filler(Material material) {
        return GuiItems.filler(material);
    }

    static ItemStack button(Material material, Component name, Component... lore) {
        return GuiItems.button(material, name, lore);
    }

    static ItemStack button(Material material, Component name, List<Component> lore, boolean glowing) {
        return GuiItems.button(material, name, lore, glowing);
    }

    static ItemStack iconButton(
            @Nullable String iconSpec,
            Material fallback,
            Component name,
            List<Component> lore,
            boolean glowing
    ) {
        return GuiItems.iconButton(iconSpec, fallback, name, lore, glowing);
    }

    static ItemStack playerHead(UUID playerId, Component name, List<Component> lore) {
        return GuiItems.playerHead(playerId, name, lore);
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
        return GuiItems.fromSpec(
                toSpec(cfg),
                fallbackMaterial,
                fallbackName,
                fallbackLore,
                fallbackGlow,
                headOwner != null ? Bukkit.getOfflinePlayer(headOwner) : null,
                resolvers
        );
    }

    static void playClickSound(Player player, @Nullable MenuItemConfig cfg) {
        GuiItems.playClickSound(player, cfg != null ? cfg.clickSound() : null);
    }

    private static @Nullable GuiItemSpec toSpec(@Nullable MenuItemConfig cfg) {
        if (cfg == null) {
            return null;
        }
        return new GuiItemSpec(
                cfg.material(),
                cfg.amount(),
                cfg.name(),
                cfg.lore(),
                cfg.glow(),
                cfg.hideTooltip(),
                cfg.itemModel(),
                cfg.customModelData(),
                cfg.head(),
                cfg.color(),
                cfg.itemFlags(),
                cfg.clickSound()
        );
    }
}
