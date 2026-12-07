package com.aether.sky.addon.warps;

import com.aether.config.annotation.*;
import java.util.List;
import java.util.Map;

@Header({"AS-Warps v2 | Island warp directory, access, fees and promotions"})
@Version(value = 2, key = "config-version", autoBackup = true)
public record WarpsConfig(
        @Range(min = 0, max = 100) @Default("3") int maxWarpsPerIsland,
        @Default("true") boolean allowPublicWarps,
        GlobalShortcut globalShortcut, ActivityFilter activityFilter, Directory directory,
        Economy economy, Sponsor sponsor, Signs signs
) {
    public WarpsConfig {
        globalShortcut = globalShortcut != null ? globalShortcut : GlobalShortcut.DEFAULTS;
        activityFilter = activityFilter != null ? activityFilter : ActivityFilter.DEFAULTS;
        directory = directory != null ? directory : Directory.DEFAULTS;
        economy = economy != null ? economy : Economy.DEFAULTS;
        sponsor = sponsor != null ? sponsor : Sponsor.DEFAULTS;
        signs = signs != null ? signs : Signs.DEFAULTS;
    }

    public record GlobalShortcut(@Default("true") boolean enabled, @Default("pwarp") String primary,
                                 List<String> aliases) {
        static final GlobalShortcut DEFAULTS = new GlobalShortcut(true, "pwarp", List.of("pw"));

        public GlobalShortcut {
            primary = primary == null || primary.isBlank() ? "pwarp" : primary;
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }
    }

    public record ActivityFilter(
            @Range(min = 0, max = 3650) @Default("14") int inactiveHideDays,
            @Default("true") boolean hideLockedFromPublic,
            @Default("true") boolean showRestrictedInPublic) {
        static final ActivityFilter DEFAULTS = new ActivityFilter(14, true, true);
    }

    public record Directory(
            @Range(min = 0, max = 1000) @Default("5") int popularityFavoriteWeight,
            @Range(min = 0, max = 10000) @Default("10") int onlineOwnerBonus,
            @Default("false") boolean deduplicateSponsored,
            @Range(min = 0, max = 10080) @Default("60") int visitCooldownMinutes,
            @Range(min = 10, max = 160) @Default("60") int maxDescriptionLength,
            @Default("true") boolean allowHandIcon, List<String> blockedIconMaterials,
            Map<String, CategorySpec> categories) {
        static final Directory DEFAULTS = new Directory(5, 10, false, 60, 60, true,
                List.of("AIR", "BARRIER", "BEDROCK", "COMMAND_BLOCK"),
                Map.of("general", new CategorySpec("ENDER_PEARL", "")));

        public Directory {
            blockedIconMaterials = blockedIconMaterials == null ? List.of() : List.copyOf(blockedIconMaterials);
            categories = categories == null ? Map.of() : Map.copyOf(categories);
        }
    }

    public record CategorySpec(@Default("ENDER_PEARL") String icon, @Default("") String permission) {
        public CategorySpec {
            icon = icon == null || icon.isBlank() ? "ENDER_PEARL" : icon;
            permission = permission == null ? "" : permission;
        }
    }

    public record Economy(
            @Range(min = 0, max = 1_000_000_000) @Default("0") double createWarpCost,
            @Range(min = 0, max = 1_000_000_000) @Default("0") double renameWarpCost,
            @Range(min = 0, max = 1_000_000_000) @Default("0") double moveWarpCost,
            @Range(min = 0, max = 1_000_000_000) @Default("0") double setIconCost,
            @Range(min = 0, max = 1_000_000_000) @Default("0") double setDescCost,
            VisitFee visitFee) {
        static final Economy DEFAULTS = new Economy(0, 0, 0, 0, 0, VisitFee.DEFAULTS);

        public Economy {
            visitFee = visitFee != null ? visitFee : VisitFee.DEFAULTS;
        }
    }

    public record VisitFee(
            @Default("true") boolean enabled,
            @Range(min = 0, max = 1_000_000_000) @Default("100000") double maxCost,
            @Range(min = 0, max = 1) @Default("0.05") double taxRate,
            @Default("true") boolean depositToIslandBank) {
        static final VisitFee DEFAULTS = new VisitFee(true, 100000, 0.05, true);
    }

    public record Sponsor(
            @Default("true") boolean enabled,
            @Range(min = 1, max = 7) @Default("3") int maxActiveSlots,
            @Range(min = 1, max = 720) @Default("72") int maxTotalHoursPerWarp, List<SponsorTier> tiers) {
        static final Sponsor DEFAULTS = new Sponsor(true, 3, 72, List.of());

        public Sponsor {
            tiers = tiers == null ? List.of() : List.copyOf(tiers);
        }
    }

    public record SponsorTier(String id, @Range(min = 1, max = 43200) int durationMinutes,
                              @Range(min = 0, max = 1_000_000_000) double cost) {
        public SponsorTier {
            id = id == null ? "" : id;
        }
    }

    public record Signs(@Default("true") boolean enabled, @Default("[Warp]") String headerTrigger) {
        static final Signs DEFAULTS = new Signs(true, "[Warp]");

        public Signs {
            headerTrigger = headerTrigger == null || headerTrigger.isBlank() ? "[Warp]" : headerTrigger;
        }
    }
}
