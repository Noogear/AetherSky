package com.aether.sky.api.spi;

import com.aether.sky.api.island.Island;

/**
 * Standard SPI pipeline for island multipliers and additive quota bonuses
 * (e.g. crop growth rates, mob spawn rates, member/warp/block limit upgrades).
 */
public interface IslandModifierService {

    interface ModifierProvider {
        default double multiplier(Island island, String modifierKey) {
            return 1.0;
        }

        default int additiveBonus(Island island, String modifierKey) {
            return 0;
        }
    }

    IslandModifierService NOOP = new IslandModifierService() {
        @Override
        public void registerProvider(String providerId, ModifierProvider provider) {
        }

        @Override
        public void unregisterProvider(String providerId) {
        }

        @Override
        public double resolveMultiplier(Island island, String modifierKey, double baseValue) {
            return baseValue;
        }

        @Override
        public int resolveBonus(Island island, String modifierKey) {
            return 0;
        }
    };

    void registerProvider(String providerId, ModifierProvider provider);

    void unregisterProvider(String providerId);

    double resolveMultiplier(Island island, String modifierKey, double baseValue);

    int resolveBonus(Island island, String modifierKey);
}
