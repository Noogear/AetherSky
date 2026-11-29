package com.aether.sky.core.spi;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandModifierService;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe default implementation of {@link IslandModifierService} allowing addons to register
 * multiplicative rates and additive quota bonuses.
 */
public final class DefaultIslandModifierService implements IslandModifierService {

    private final Map<String, ModifierProvider> providers = new ConcurrentHashMap<>();

    @Override
    public void registerProvider(String providerId, ModifierProvider provider) {
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(provider, "provider");
        providers.put(providerId, provider);
    }

    @Override
    public void unregisterProvider(String providerId) {
        if (providerId != null) {
            providers.remove(providerId);
        }
    }

    public int providerCount() {
        return providers.size();
    }

    @Override
    public double resolveMultiplier(Island island, String modifierKey, double baseValue) {
        double value = baseValue;
        for (ModifierProvider p : providers.values()) {
            double mult = p.multiplier(island, modifierKey);
            if (Double.isFinite(mult) && mult > 0.0) {
                value *= mult;
            }
        }
        return value;
    }

    @Override
    public int resolveBonus(Island island, String modifierKey) {
        int bonus = 0;
        for (ModifierProvider p : providers.values()) {
            bonus += p.additiveBonus(island, modifierKey);
        }
        return bonus;
    }
}
