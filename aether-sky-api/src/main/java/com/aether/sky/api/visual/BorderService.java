package com.aether.sky.api.visual;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;

public interface BorderService {

    void applyBorder(Player player, Island island, BorderColor color);

    void clearBorder(Player player);
}
