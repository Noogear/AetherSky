package com.aether.sky.addon.visuals;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import com.aether.config.paper.PaperCodecs;
import com.aether.hologram.HologramDisplayOptions;

import java.util.Locale;

/**
 * Configuration record for {@code AS-Visuals} PacketEvents holograms, NPCs, borders, and display overlays.
 */
@Header({
        "AS-Visuals Configuration",
        "PacketEvents holograms, island NPCs, client borders, and Text/Block display overlays"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record VisualsConfig(
        @Comment({"Enable packet-based island holograms (requires PacketEvents)."})
        @Default("true") boolean hologramsEnabled,

        @Comment({"Maximum custom holograms allowed per island."})
        @Range(min = 0, max = 100)
        @Default("5") int maxHologramsPerIsland,

        @Comment({"View distance in blocks for packet-based holograms."})
        @Range(min = 8, max = 128)
        @Default("48.0") double hologramViewDistance,

        @Comment({"Periodic refresh interval in ticks for island holograms containing dynamic PlaceholderAPI tokens (0 disables periodic refresh)."})
        @Range(min = 0, max = 1200)
        @Default("20") int hologramPlaceholderRefreshTicks,

        @Comment({"Line separator string used when creating multi-line holograms via commands."})
        @Default("|") String hologramLineDelimiter,

        @Comment({"Enable packet-based island NPCs (requires PacketEvents)."})
        @Default("true") boolean npcsEnabled,

        @Comment({"Maximum custom NPCs allowed per island."})
        @Range(min = 0, max = 50)
        @Default("3") int maxNpcsPerIsland,

        @Comment({"View distance in blocks for packet-based NPCs."})
        @Range(min = 8, max = 128)
        @Default("48.0") double npcViewDistance,

        @Comment({"Default player command dispatched when clicking an NPC without an explicit command."})
        @Default("is panel") String npcDefaultClickCommand,

        @Comment({"Spawn a default guide NPC on newly created islands when PacketEvents is active."})
        @Default("false") boolean defaultIslandNpcEnabled,

        @Default("<gold><bold>Island Guide</bold></gold>") String defaultIslandNpcName,
        @Default("") String defaultIslandNpcSkin,
        @Default("2.5") double defaultIslandNpcOffsetX,
        @Default("1.0") double defaultIslandNpcOffsetY,
        @Default("0.5") double defaultIslandNpcOffsetZ,
        @Default("is panel") String defaultIslandNpcCommand,

        @Comment({"Fallback PacketEvents EntityType spawned when an NPC has no player skin (e.g. VILLAGER, WANDERING_TRADER, ALLAY)."})
        @Default("VILLAGER") String npcDefaultEntityType,

        @Comment({"Default skin strategy for player /is island npc spawn without explicit skin: OWNER or NONE."})
        @Default("OWNER") String npcDefaultSkinMode,

        @Comment({"Hologram billboard mode: FIXED, VERTICAL, HORIZONTAL, or CENTER."})
        @Default("CENTER") String hologramBillboard,

        @Comment({"Hologram background ARGB hex color (#40000000), 'transparent', or 'default'."})
        @Default("#40000000") String hologramBackgroundColor,

        @Range(min = -128, max = 127)
        @Default("-1") byte hologramTextOpacity,

        @Range(min = 40, max = 512)
        @Default("220") int hologramLineWidth,

        @Default("true") boolean hologramShadow,
        @Default("false") boolean hologramSeeThrough,

        @Range(min = 0.1, max = 5.0)
        @Default("1.0") float hologramScale,

        @Range(min = 0, max = 20)
        @Default("2") int hologramInterpolationDuration,

        @Comment({"Client world-border warning distance in blocks (0 disables red tint edge warning)."})
        @Range(min = 0, max = 64)
        @Default("0") int borderWarningDistance,

        @Comment({"Client world-border warning time in seconds (0 disables)."})
        @Range(min = 0, max = 300)
        @Default("0") int borderWarningTime
) {

    public static final VisualsConfig DEFAULTS = new VisualsConfig(
            true, 5, 48.0, 20, "|",
            true, 3, 48.0, "is panel",
            false, "<gold><bold>Island Guide</bold></gold>", "", 2.5, 1.0, 0.5, "is panel",
            "VILLAGER", "OWNER", "CENTER", "#40000000", (byte) -1, 220, true, false, 1.0f, 2,
            0, 0
    );

    public String effectiveHologramLineDelimiter() {
        return hologramLineDelimiter != null && !hologramLineDelimiter.isEmpty() ? hologramLineDelimiter : "|";
    }

    public HologramDisplayOptions toHologramDisplayOptions() {
        byte billboard = switch (hologramBillboard != null ? hologramBillboard.trim().toUpperCase(Locale.ROOT) : "CENTER") {
            case "FIXED" -> (byte) 0;
            case "VERTICAL" -> (byte) 1;
            case "HORIZONTAL" -> (byte) 2;
            default -> (byte) 3;
        };
        int bgArgb = PaperCodecs.decodeArgbColor(hologramBackgroundColor, HologramDisplayOptions.DEFAULT_BACKGROUND);
        boolean useDefaultBg = hologramBackgroundColor != null && hologramBackgroundColor.trim().equalsIgnoreCase("default");
        float s = Float.isFinite(hologramScale) ? Math.max(0.1f, hologramScale) : 1.0f;
        int width = Math.max(40, Math.min(512, hologramLineWidth));
        int interp = Math.max(0, Math.min(20, hologramInterpolationDuration));
        return new HologramDisplayOptions(
                billboard, s, s, s, width, bgArgb, hologramTextOpacity,
                hologramShadow, hologramSeeThrough, useDefaultBg, (byte) 0,
                1.0f, HologramDisplayOptions.FULL_BRIGHT, interp, interp
        );
    }
}
