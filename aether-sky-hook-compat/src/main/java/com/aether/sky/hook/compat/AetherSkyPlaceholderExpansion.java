package com.aether.sky.hook.compat;

import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.player.PlayerProfile;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Lock-free PlaceholderAPI expansion reading exclusively from AetherSky's in-memory caches.
 */
public final class AetherSkyPlaceholderExpansion extends PlaceholderExpansion {

    private final String pluginVersion;

    public AetherSkyPlaceholderExpansion(String pluginVersion) {
        this.pluginVersion = pluginVersion;
    }

    public static void registerExpansion(String pluginVersion) {
        new AetherSkyPlaceholderExpansion(pluginVersion).register();
    }

    @Override
    public @NotNull String getIdentifier() {
        return "aethersky";
    }

    @Override
    public @NotNull String getAuthor() {
        return "AetherSky";
    }

    @Override
    public @NotNull String getVersion() {
        return pluginVersion;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null || !AetherSkyAPI.isAvailable()) {
            return "";
        }
        var spatial = AetherSkyAPI.spatial();
        var players = AetherSkyAPI.players();
        Optional<Island> ownIsland = spatial.getIslandsByMember(player.getUniqueId()).stream().findFirst();
        Player online = player.getPlayer();
        Optional<Island> hereIsland = online != null ? spatial.getIslandAt(online.getLocation()) : Optional.empty();
        PlayerProfile profile = players.getOrDefault(player.getUniqueId());

        return switch (params.toLowerCase()) {
            case "has_island" -> String.valueOf(ownIsland.isPresent());
            case "island_id" -> ownIsland.map(i -> i.id().toString()).orElse("");
            case "island_name" -> ownIsland.map(i -> {
                String n = i.identity().name();
                return n != null && !n.isBlank() ? n : players.resolveName(i.owner());
            }).orElse("");
            case "island_description" -> ownIsland.map(i -> {
                String d = i.identity().description();
                return d != null ? d : "";
            }).orElse("");
            case "island_owner" -> ownIsland.map(i -> players.resolveName(i.owner())).orElse("");
            case "island_gamemode" -> ownIsland.map(Island::gameModeId).orElse("");
            case "island_members", "island_members_count" -> ownIsland.map(i -> String.valueOf(i.membership().members().size() + 1)).orElse("0");
            case "island_online_members" -> ownIsland.map(i -> String.valueOf(countOnlineMembers(i))).orElse("0");
            case "island_coops_count" -> ownIsland.map(i -> String.valueOf(i.membership().coops().size())).orElse("0");
            case "island_bans_count" -> ownIsland.map(i -> String.valueOf(i.membership().banned().size())).orElse("0");
            case "island_warps_count" -> ownIsland.map(i -> String.valueOf(AetherSkyAPI.islands().getWarps(i).size())).orElse("0");
            case "island_radius" -> ownIsland.map(i -> String.valueOf(i.geometry().protectionRadius())).orElse("0");
            case "island_min_radius" -> ownIsland.map(i -> String.valueOf(AetherSkyAPI.islands().radiusBounds(i).min())).orElse("0");
            case "island_max_radius" -> ownIsland.map(i -> String.valueOf(i.geometry().maxRadius())).orElse("0");
            case "island_diameter", "island_size" -> ownIsland.map(i -> String.valueOf(i.geometry().protectionRadius() * 2 + 1)).orElse("0");
            case "island_max_diameter" -> ownIsland.map(i -> String.valueOf(i.geometry().maxRadius() * 2 + 1)).orElse("0");
            case "island_center_x" -> ownIsland.map(i -> String.valueOf(i.geometry().centerX())).orElse("0");
            case "island_center_y" -> ownIsland.map(i -> String.valueOf(i.geometry().centerY())).orElse("0");
            case "island_center_z" -> ownIsland.map(i -> String.valueOf(i.geometry().centerZ())).orElse("0");
            case "island_locked" -> ownIsland.map(i -> String.valueOf(!i.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW))).orElse("false");
            case "island_visitors_count" -> ownIsland.map(i -> String.valueOf(countVisitors(spatial, i))).orElse("0");
            case "island_role" -> ownIsland.map(i -> {
                if (i.owner().equals(player.getUniqueId())) {
                    return "Owner";
                }
                return i.membership().member(player.getUniqueId())
                        .flatMap(m -> m.roleId() != null ? i.membership().role(m.roleId()) : Optional.empty())
                        .map(r -> r.name())
                        .orElse("Member");
            }).orElse("");
            case "location_owner", "current_island_owner" -> hereIsland.map(i -> players.resolveName(i.owner())).orElse("");
            case "current_island_name" -> hereIsland.map(i -> {
                String n = i.identity().name();
                return n != null && !n.isBlank() ? n : players.resolveName(i.owner());
            }).orElse("");
            case "player_border_color" -> profile.effectiveBorderColor().name();
            case "player_border_enabled" -> String.valueOf(profile.borderEnabled());
            case "player_fly_enabled" -> String.valueOf(profile.flyEnabled());
            case "player_resets" -> String.valueOf(profile.resetCount());
            case "island_total_count" -> String.valueOf(spatial.allActiveIslands().size());
            default -> null;
        };
    }

    private static int countOnlineMembers(Island island) {
        int count = Bukkit.getPlayer(island.owner()) != null ? 1 : 0;
        for (IslandMember m : island.membership().members()) {
            if (Bukkit.getPlayer(m.playerId()) != null) {
                count++;
            }
        }
        return count;
    }

    private static int countVisitors(com.aether.sky.api.island.SpatialIndex spatial, Island island) {
        int count = 0;
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (!island.membership().isTrusted(op.getUniqueId())
                    && spatial.getIslandAt(op.getLocation()).map(h -> h.id().equals(island.id())).orElse(false)) {
                count++;
            }
        }
        return count;
    }
}
