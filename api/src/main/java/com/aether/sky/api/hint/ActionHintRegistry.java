package com.aether.sky.api.hint;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pre-execution hint &amp; cost preview SPI allowing policy addons (economy, limits, blueprints)
 * to expose costs, remaining cooldowns, quota usage, and eligibility lines to UI menus and info
 * commands before the player actually triggers an action.
 */
public interface ActionHintRegistry {

    NamespacedKey CREATE_ISLAND = new NamespacedKey("aethersky", "create_island");
    NamespacedKey RESET_ISLAND = new NamespacedKey("aethersky", "reset_island");
    NamespacedKey EXPAND_RADIUS = new NamespacedKey("aethersky", "expand_radius");
    NamespacedKey SET_BIOME = new NamespacedKey("aethersky", "set_biome");
    NamespacedKey SET_HOME = new NamespacedKey("aethersky", "set_home");
    NamespacedKey SET_WARP = new NamespacedKey("aethersky", "set_warp");
    NamespacedKey VOID_RESCUE = new NamespacedKey("aethersky", "void_rescue");

    record ActionContext(
            NamespacedKey actionKey,
            Player player,
            @Nullable Island island,
            @Nullable GameModeAddon gameMode,
            Map<String, Object> params
    ) {
        public ActionContext {
            Objects.requireNonNull(actionKey, "actionKey");
            Objects.requireNonNull(player, "player");
            params = (params == null || params.isEmpty())
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(params));
        }

        public static ActionContext of(
                NamespacedKey actionKey,
                Player player,
                @Nullable Island island,
                @Nullable GameModeAddon gameMode
        ) {
            return new ActionContext(actionKey, player, island, gameMode, Map.of());
        }
    }

    record ActionHint(
            String providerAddonId,
            @Nullable Double monetaryCost,
            @Nullable String formattedCost,
            @Nullable Duration remainingCooldown,
            @Nullable Component statusLine,
            boolean blocked
    ) {
        public ActionHint {
            providerAddonId = (providerAddonId == null || providerAddonId.isBlank()) ? "core" : providerAddonId.trim();
        }
    }

    @FunctionalInterface
    interface HintProvider {
        @Nullable ActionHint evaluate(ActionContext context);
    }

    ActionHintRegistry NOOP = new ActionHintRegistry() {
        @Override
        public AutoCloseable register(NamespacedKey actionKey, String ownerAddonId, HintProvider provider) {
            return () -> {
            };
        }

        @Override
        public int unregisterAll(String ownerAddonId) {
            return 0;
        }

        @Override
        public List<ActionHint> collect(ActionContext context) {
            return List.of();
        }
    };

    AutoCloseable register(NamespacedKey actionKey, String ownerAddonId, HintProvider provider);

    int unregisterAll(String ownerAddonId);

    List<ActionHint> collect(ActionContext context);
}
