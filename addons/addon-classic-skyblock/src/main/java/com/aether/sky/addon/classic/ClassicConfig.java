package com.aether.sky.addon.classic;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import org.bukkit.World;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Header({
        "Classic Skyblock GameMode Addon Configuration"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ClassicConfig(
        @Comment({"Primary Skyblock world name."})
        @Default("skyblock_world") String worldName,

        @Default("NORMAL") World.Environment environment,

        @Comment({"Distance between island centers in blocks."})
        @Range(min = 128, max = 4096)
        @Default("512") int islandSpacing,

        @Comment({"Center Y coordinate at which newly created classic islands are pasted."})
        @Range(min = -32, max = 280)
        @Default("100") int islandCenterY,

        @Range(min = 16, max = 512)
        @Default("64") int defaultProtectionRadius,

        @Range(min = 32, max = 1024)
        @Default("200") int maxProtectionRadius,

        @Comment({"Maximum total team size including the island owner."})
        @Range(min = 1, max = 100)
        @Default("8") int maxMembers,

        @Comment({"Maximum number of named homes (/is sethome <name>) per island."})
        @Range(min = 1, max = 50)
        @Default("5") int maxHomes,

        @Comment({"Expiration time in seconds for pending /is invite requests."})
        @Range(min = 10, max = 600)
        @Default("60") int inviteExpireSeconds,

        @Comment({"Cooldown in seconds between /is create attempts (0 disables cooldown)."})
        @Range(min = 0, max = 86400)
        @Default("300") int createCooldownSeconds,

        @Comment({"Cooldown in seconds between /is reset attempts (0 disables cooldown)."})
        @Range(min = 0, max = 86400)
        @Default("300") int resetCooldownSeconds,

        @Comment({"Automatically teleport the owner to their new island when /is create completes."})
        @Default("true") boolean teleportOnCreate,

        @Comment({"Automatically teleport the owner to their island home when /is reset completes."})
        @Default("true") boolean teleportOnReset,

        @Comment({"Automatically teleport the invited player to the island when running /is accept."})
        @Default("true") boolean teleportOnAccept,

        @Comment({"Default schematic filename inside plugins/AetherSky/addons/classic-skyblock/schematics/."})
        @Default("classic_island.schem") String defaultSchematic,

        @Comment({"Additional named schematics available for /is create <schematic> (key: filename)."})
        Map<String, String> schematics,

        @Comment({"Spawn a PacketEvents TextDisplay welcome hologram above newly created islands when available."})
        @Default("true") boolean welcomeHologramEnabled,

        @Comment({"Vertical offset above the island center Y for the welcome hologram."})
        @Default("3.0") double welcomeHologramOffsetY,

        @Comment({"Custom MiniMessage hologram lines (supports <owner>). Leave empty for default lines."})
        List<String> welcomeHologramLines,

        @Comment({"Additional command aliases registered alongside /is. Leave empty for [island, skyblock]."})
        List<String> commandAliases,

        @Comment({"Enable Skyblock Nether dimension (requires bukkit.yml pre-config on Folia)."})
        @Default("false") boolean netherEnabled,

        @Default("skyblock_world_nether") String netherWorldName,

        @Default("classic_nether.schem") String netherSchematic,

        @Default("nether_wastes") String netherDefaultBiome,

        @Comment({"Enable Skyblock End dimension (requires bukkit.yml pre-config on Folia)."})
        @Default("false") boolean endEnabled,

        @Default("skyblock_world_the_end") String endWorldName,

        @Default("classic_end.schem") String endSchematic,

        @Default("the_end") String endDefaultBiome
) {

    public Map<String, String> effectiveSchematics() {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("default", defaultSchematic);
        if (schematics != null) {
            for (Map.Entry<String, String> e : schematics.entrySet()) {
                if (e.getKey() != null && !e.getKey().isBlank()
                        && e.getValue() != null && !e.getValue().isBlank()) {
                    merged.put(e.getKey().trim(), e.getValue().trim());
                }
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    public List<String> effectiveHologramLines() {
        if (welcomeHologramLines == null || welcomeHologramLines.isEmpty()) {
            return List.of(
                    "<gradient:#55FFFF:#55AAFF><bold><owner>'s Island</bold></gradient>",
                    "<gray>Use <yellow>/is info</yellow> to manage members & templates"
            );
        }
        return welcomeHologramLines;
    }

    public List<String> effectiveCommandAliases() {
        if (commandAliases == null || commandAliases.isEmpty()) {
            return List.of("island", "skyblock");
        }
        return commandAliases;
    }
}
