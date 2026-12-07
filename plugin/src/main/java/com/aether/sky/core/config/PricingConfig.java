package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import com.aether.item.ItemComponents;
import com.aether.item.LocalItemPriceTable;
import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Header({
        "AetherSky 物品统一基准收购价配置（供自动售卖箱与售卖型仆从共享）",
        "价格单位为缩放后的整数“分”（100 = 1.00，例如 50 = 0.50，4500 = 45.00）。"
})
@Version(value = 2, key = "config-version")
public record PricingConfig(
        @Comment({"原版物品基准收购价（原版物品材质名: 价格整数，100 = 1.00，例如 COBBLESTONE: 50 表示 0.50）。"})
        Map<Material, Long> pricesScaled,
        @Comment({
                "自定义物品基准收购价（单位同样为分，100 = 1.00）。",
                "支持 CraftEngine / ItemsAdder / Nexo / Oraxen 自定义物品前缀（对应 ce:/ia:/nexo:/oraxen:，",
                "例如 'craftengine:ruby': 25000。"
        })
        Map<String, Long> customPricesScaled
) {
    public PricingConfig {
        pricesScaled = pricesScaled == null ? Map.of() : Map.copyOf(pricesScaled);
        pricesScaled.forEach((material, price) -> {
            if (ItemComponents.isAir(material) || price < 0) throw new IllegalArgumentException("Invalid price for " + material);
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

    public LocalItemPriceTable compile() {
        return LocalItemPriceTable.compileScaled(pricesScaled, customPricesScaled);
    }
}
