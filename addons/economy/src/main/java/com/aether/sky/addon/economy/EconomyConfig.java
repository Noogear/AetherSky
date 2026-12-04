package com.aether.sky.addon.economy;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Economy} Vault charges and cost previews.
 */
@Header({
        "AS-Economy Configuration",
        "Vault-backed economy charges and ActionHint cost previews for AetherSky"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record EconomyConfig(
        @Comment({"Enable Vault economy charges when Vault and an economy provider are present."})
        @Default("true") boolean enabled,

        @Comment({"Who pays for paid island operations (setHome, setWarp, setBiome, expandRadius, reset): ACTOR or OWNER."})
        @Default("ACTOR") ChargeTarget chargeTarget,

        @Comment({"Base cost to create a new island (added on top of blueprint bundle cost)."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double createIslandCost,

        @Comment({"Base cost to reset an island (added on top of blueprint bundle cost)."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double resetIslandCost,

        @Comment({"Cost to change an island biome."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double changeBiomeCost,

        @Comment({"Cost per block when expanding island protection radius."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double expandRadiusCostPerBlock,

        @Comment({"Cost to create a new island warp."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double createWarpCost,

        @Comment({"Cost to create a new named home (beyond default)."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double createHomeCost,

        @Comment({"Economy fee charged upon void rescue (0.0 disables fee)."})
        @Range(min = 0, max = 1_000_000)
        @Default("0.0") double voidRescueCost,

        @Comment({"Permission node exempting players from economy charges."})
        @Default("aethersky.economy.bypass") String bypassPermission,

        @Comment({"Fallback currency symbol when Vault formatting is unavailable."})
        @Default("$") String currencySymbol,

        @Comment({"Fallback DecimalFormat pattern used when Vault format is unavailable."})
        @Default("#,##0.##") String numberFormat
) {

    public enum ChargeTarget {
        ACTOR,
        OWNER
    }

    public static final EconomyConfig DEFAULTS = new EconomyConfig(
            true,
            ChargeTarget.ACTOR,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            "aethersky.economy.bypass",
            "$",
            "#,##0.##"
    );

    public ChargeTarget effectiveChargeTarget() {
        return chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
    }

    public String effectiveBypassPermission() {
        return bypassPermission != null && !bypassPermission.isBlank()
                ? bypassPermission.trim()
                : "aethersky.economy.bypass";
    }

    public String effectiveCurrencySymbol() {
        return currencySymbol != null ? currencySymbol : "$";
    }

    public String effectiveNumberFormat() {
        return numberFormat != null && !numberFormat.isBlank() ? numberFormat.trim() : "#,##0.##";
    }
}
