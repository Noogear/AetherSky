package com.aether.sky.core.config;

import com.aether.config.annotation.Version;
import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Version(value = 2, key = "config-version")
public record PricingConfig(
        Map<Material, Long> pricesScaled,
        Map<String, Long> customPricesScaled
) {
    public PricingConfig {
        pricesScaled = pricesScaled == null ? Map.of() : Map.copyOf(pricesScaled);
        pricesScaled.forEach((material, price) -> {
            if (material.isAir() || price < 0) throw new IllegalArgumentException("Invalid price for " + material);
        });
        if (customPricesScaled == null || customPricesScaled.isEmpty()) {
            customPricesScaled = Map.of();
        } else {
            Map<String, Long> normalized = new LinkedHashMap<>();
            customPricesScaled.forEach((key, price) -> {
                if (key == null || key.isBlank() || price == null || price < 0) {
                    throw new IllegalArgumentException("Invalid custom item price for " + key);
                }
                normalized.put(key.trim().toLowerCase(Locale.ROOT), price);
            });
            customPricesScaled = Map.copyOf(normalized);
        }
    }
}
