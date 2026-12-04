package com.aether.sky.addon.warps;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Warps} island and public warps.
 */
@Header({
        "AS-Warps Configuration",
        "Island warps, public warp directory, per-island warp quotas, and warp creation economy settings"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record WarpsConfig(
        @Comment({"Default maximum warps per island (overrideable via aethersky.limit.warps.<n>, 0 = unlimited)."})
        @Range(min = 0, max = 100)
        @Default("3") int maxWarpsPerIsland,

        @Comment({"Allow players to publish island warps to the cross-island public directory."})
        @Default("true") boolean allowPublicWarps,

        @Comment({"Vault economy cost to create a new island warp (0.0 disables fee; updating an existing warp is free)."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double createWarpCost,

        @Comment({"Who pays for creating a new island warp: ACTOR or OWNER."})
        @Default("ACTOR") ChargeTarget chargeTarget,

        @Comment({"Permission node exempting players from warp creation fees."})
        @Default("aethersky.economy.bypass") String bypassPermission
) {
    public enum ChargeTarget {
        ACTOR,
        OWNER
    }

    public static final WarpsConfig DEFAULTS = new WarpsConfig(
            3,
            true,
            0.0,
            ChargeTarget.ACTOR,
            "aethersky.economy.bypass"
    );

    public WarpsConfig {
        createWarpCost = Math.max(0.0, createWarpCost);
        chargeTarget = chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
        bypassPermission = bypassPermission != null && !bypassPermission.isBlank()
                ? bypassPermission.trim()
                : "aethersky.economy.bypass";
    }

    public WarpsConfig(int maxWarpsPerIsland, boolean allowPublicWarps) {
        this(maxWarpsPerIsland, allowPublicWarps, 0.0, ChargeTarget.ACTOR, "aethersky.economy.bypass");
    }

    public ChargeTarget effectiveChargeTarget() {
        return chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
    }

    public String effectiveBypassPermission() {
        return bypassPermission != null && !bypassPermission.isBlank()
                ? bypassPermission.trim()
                : "aethersky.economy.bypass";
    }
}
