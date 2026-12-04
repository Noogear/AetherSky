package com.aether.sky.hook.compat;

import com.aether.common.format.NumberFormatConfig;
import com.aether.common.format.NumberFormatUtil;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.visual.BorderColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lock-free core {@code %aethersky_*%} and relational {@code %rel_aethersky_*%} placeholder resolver
 * backed exclusively by AetherSky's in-memory caches and routed through {@code ModularPlaceholderBridge}.
 */
public final class CoreRootPlaceholders
        implements PlaceholderRegistry.PlaceholderResolver, PlaceholderRegistry.RelationalPlaceholderResolver {

    private static final List<String> DOCUMENTED_PLACEHOLDERS = List.of(
            "%aethersky_has_island%",
            "%aethersky_island_id%",
            "%aethersky_island_name%",
            "%aethersky_island_description%",
            "%aethersky_island_owner%",
            "%aethersky_island_gamemode%",
            "%aethersky_island_members%",
            "%aethersky_island_members_formatted%",
            "%aethersky_island_online_members%",
            "%aethersky_island_coops_count%",
            "%aethersky_island_bans_count%",
            "%aethersky_island_radius%",
            "%aethersky_island_radius_formatted%",
            "%aethersky_island_min_radius%",
            "%aethersky_island_max_radius%",
            "%aethersky_island_diameter%",
            "%aethersky_island_diameter_formatted%",
            "%aethersky_island_max_diameter%",
            "%aethersky_island_center_x%",
            "%aethersky_island_center_y%",
            "%aethersky_island_center_z%",
            "%aethersky_island_locked%",
            "%aethersky_island_visitors_count%",
            "%aethersky_island_role%",
            "%aethersky_current_island_owner%",
            "%aethersky_current_island_name%",
            "%aethersky_island_total_count%",
            "%aethersky_island_total_count_formatted%",
            "%aethersky_player_border_color%",
            "%aethersky_player_border_enabled%",
            "%rel_aethersky_same_island%",
            "%rel_aethersky_relation%",
            "%rel_aethersky_relation_color%",
            "%rel_aethersky_role%",
            "%rel_aethersky_can_pvp%"
    );

    public static List<String> documentedPlaceholders() {
        return DOCUMENTED_PLACEHOLDERS;
    }

    private final AetherSkyProvider api;

    public CoreRootPlaceholders(AetherSkyProvider api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public @Nullable String resolve(@Nullable OfflinePlayer player, @Nullable Island island, String params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        String key = normalizeKey(params);
        if (key.isEmpty()) {
            return null;
        }
        SpatialIndex spatial = api.spatial();
        if ("island_total_count".equals(key)) {
            return String.valueOf(spatial.activeIslandCount());
        }
        if ("island_total_count_formatted".equals(key)) {
            return formatInt(spatial.activeIslandCount());
        }
        if (player == null) {
            return "";
        }

        UUID playerId = player.getUniqueId();
        Player online = player.getPlayer();

        return switch (key) {
            case "has_island" -> boolLabel(resolveLocale(online, playerId), island != null);
            case "island_id" -> island != null ? island.id().toString() : noneLabel(online, playerId);
            case "island_name" -> {
                if (island == null) {
                    yield noneLabel(online, playerId);
                }
                String n = island.identity().name();
                yield (n != null && !n.isBlank()) ? n : api.players().resolveName(island.owner());
            }
            case "island_description" -> {
                if (island == null) {
                    yield noneLabel(online, playerId);
                }
                String d = island.identity().description();
                yield (d != null && !d.isBlank()) ? d : noneLabel(online, playerId);
            }
            case "island_owner" -> island != null ? api.players().resolveName(island.owner()) : noneLabel(online, playerId);
            case "island_gamemode" -> island != null ? island.gameModeId() : noneLabel(online, playerId);
            case "island_members", "island_members_count" ->
                    island != null ? String.valueOf(island.membership().members().size() + 1) : "0";
            case "island_members_formatted" ->
                    formatInt(island != null ? island.membership().members().size() + 1 : 0);
            case "island_online_members" -> island != null ? String.valueOf(countOnlineMembers(island)) : "0";
            case "island_coops_count" -> island != null ? String.valueOf(island.membership().coops().size()) : "0";
            case "island_bans_count" -> island != null ? String.valueOf(island.membership().banned().size()) : "0";
            case "island_radius" -> island != null ? String.valueOf(island.geometry().protectionRadius()) : "0";
            case "island_radius_formatted" ->
                    formatInt(island != null ? island.geometry().protectionRadius() : 0);
            case "island_min_radius" ->
                    island != null ? String.valueOf(api.geometry().radiusBounds(island).min()) : "0";
            case "island_max_radius" -> island != null ? String.valueOf(island.geometry().maxRadius()) : "0";
            case "island_diameter", "island_size" ->
                    island != null ? String.valueOf(island.geometry().protectionRadius() * 2 + 1) : "0";
            case "island_diameter_formatted" ->
                    formatInt(island != null ? island.geometry().protectionRadius() * 2 + 1 : 0);
            case "island_max_diameter" ->
                    island != null ? String.valueOf(island.geometry().maxRadius() * 2 + 1) : "0";
            case "island_center_x" -> island != null ? String.valueOf(island.geometry().centerX()) : "0";
            case "island_center_y" -> island != null ? String.valueOf(island.geometry().centerY()) : "0";
            case "island_center_z" -> island != null ? String.valueOf(island.geometry().centerZ()) : "0";
            case "island_locked" -> boolLabel(
                    resolveLocale(online, playerId),
                    island != null && !island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)
            );
            case "island_visitors_count" ->
                    island != null ? String.valueOf(spatial.countVisitorsOnIsland(island)) : "0";
            case "island_role" -> {
                Locale loc = resolveLocale(online, playerId);
                if (island == null) {
                    yield label(loc, "papi.none", "");
                }
                if (island.owner().equals(playerId)) {
                    yield label(loc, "papi.role-owner", "Owner");
                }
                yield island.membership().member(playerId)
                        .flatMap(m -> m.roleId() != null ? island.membership().role(m.roleId()) : Optional.empty())
                        .map(r -> r.name())
                        .orElseGet(() -> label(loc, "papi.role-member", "Member"));
            }
            case "location_owner", "current_island_owner" -> {
                Island here = resolveStandingIsland(spatial, online, playerId);
                yield here != null ? api.players().resolveName(here.owner()) : noneLabel(online, playerId);
            }
            case "current_island_name" -> {
                Island here = resolveStandingIsland(spatial, online, playerId);
                if (here == null) {
                    yield noneLabel(online, playerId);
                }
                String n = here.identity().name();
                yield (n != null && !n.isBlank()) ? n : api.players().resolveName(here.owner());
            }
            case "player_border_color" -> {
                var meta = api.players().meta(playerId);
                boolean borderEnabled = meta.getOrDefault(PlayerMetaKeys.BORDER_ENABLED, true);
                BorderColor borderColor = borderEnabled
                        ? meta.getOrDefault(PlayerMetaKeys.BORDER_COLOR, BorderColor.BLUE)
                        : BorderColor.OFF;
                yield borderColor.name();
            }
            case "player_border_enabled" -> {
                boolean borderEnabled = api.players().meta(playerId)
                        .getOrDefault(PlayerMetaKeys.BORDER_ENABLED, true);
                yield boolLabel(resolveLocale(online, playerId), borderEnabled);
            }
            default -> null;
        };
    }

    @Override
    public @Nullable String resolve(
            Player viewer,
            Player target,
            @Nullable Island targetIsland,
            String params
    ) {
        if (viewer == null || target == null || params == null || params.isEmpty()) {
            return null;
        }
        String key = normalizeKey(params);
        if (key.isEmpty()) {
            return null;
        }
        UUID viewerId = viewer.getUniqueId();
        UUID targetId = target.getUniqueId();
        SpatialIndex spatial = api.spatial();
        Island effectiveIsland = targetIsland != null
                ? targetIsland
                : resolveStandingIsland(spatial, target, targetId);
        boolean self = viewerId.equals(targetId);
        boolean sameIsland = self || (effectiveIsland != null
                && (effectiveIsland.owner().equals(viewerId)
                || effectiveIsland.membership().member(viewerId).isPresent()));

        return switch (key) {
            case "same_island" -> boolLabel(resolveLocale(viewer, viewerId), sameIsland);
            case "relation" -> {
                Locale loc = resolveLocale(viewer, viewerId);
                if (self) yield label(loc, "papi.rel-self", "self");
                if (effectiveIsland == null) yield label(loc, "papi.rel-visitor", "visitor");
                if (effectiveIsland.membership().isBanned(viewerId)) yield label(loc, "papi.rel-banned", "banned");
                if (sameIsland) yield label(loc, "papi.rel-member", "member");
                if (effectiveIsland.membership().isActiveCoop(viewerId)) yield label(loc, "papi.rel-coop", "coop");
                yield label(loc, "papi.rel-visitor", "visitor");
            }
            case "relation_color" -> {
                Locale loc = resolveLocale(viewer, viewerId);
                if (self || sameIsland) yield label(loc, "papi.rel-color-member", "&a");
                if (effectiveIsland != null && effectiveIsland.membership().isBanned(viewerId)) {
                    yield label(loc, "papi.rel-color-banned", "&c");
                }
                if (effectiveIsland != null && effectiveIsland.membership().isActiveCoop(viewerId)) {
                    yield label(loc, "papi.rel-color-coop", "&b");
                }
                yield label(loc, "papi.rel-color-visitor", "&7");
            }
            case "role" -> {
                Locale loc = resolveLocale(viewer, viewerId);
                if (effectiveIsland == null) yield label(loc, "papi.none", "");
                if (effectiveIsland.owner().equals(viewerId)) yield label(loc, "papi.role-owner", "Owner");
                if (effectiveIsland.membership().isBanned(viewerId)) yield label(loc, "papi.rel-banned", "Banned");
                var mem = effectiveIsland.membership().member(viewerId);
                if (mem.isPresent()) {
                    yield mem.get().roleId() != null
                            ? effectiveIsland.membership().role(mem.get().roleId()).map(r -> r.name()).orElse(label(loc, "papi.role-member", "Member"))
                            : label(loc, "papi.role-member", "Member");
                }
                if (effectiveIsland.membership().isActiveCoop(viewerId)) yield label(loc, "papi.rel-coop", "Coop");
                yield label(loc, "papi.rel-visitor", "Visitor");
            }
            case "can_pvp" -> {
                Island standing = resolveStandingIsland(spatial, target, targetId);
                if (standing == null) {
                    standing = effectiveIsland;
                }
                boolean allowed = standing != null && standing.permissions().getSetting(BuiltInSettings.PVP);
                yield boolLabel(resolveLocale(viewer, viewerId), allowed);
            }
            default -> null;
        };
    }

    private static @Nullable Island resolveStandingIsland(
            SpatialIndex spatial,
            @Nullable Player online,
            UUID playerId
    ) {
        Optional<Island> tracked = spatial.getCurrentIslandOf(playerId);
        if (tracked.isPresent()) {
            return tracked.get();
        }
        if (online != null && isSafeToReadLocation(online)) {
            return spatial.getIslandAt(online.getLocation()).orElse(null);
        }
        return null;
    }

    private static boolean isSafeToReadLocation(Player player) {
        if (Bukkit.getServer() == null) {
            return true;
        }
        try {
            return Bukkit.isOwnedByCurrentRegion(player);
        } catch (Throwable ignored) {
            return Bukkit.isPrimaryThread();
        }
    }

    private static String normalizeKey(String raw) {
        int len = raw.length();
        int start = 0;
        int end = len;
        while (start < end && raw.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && raw.charAt(end - 1) <= ' ') {
            end--;
        }
        if (start == end) {
            return "";
        }
        boolean needsLower = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if ((c >= 'A' && c <= 'Z') || c > 127) {
                needsLower = true;
                break;
            }
        }
        if (!needsLower) {
            return (start == 0 && end == len) ? raw : raw.substring(start, end);
        }
        String trimmed = (start == 0 && end == len) ? raw : raw.substring(start, end);
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private String formatInt(double value) {
        return NumberFormatUtil.format(value, NumberFormatConfig.DEFAULT);
    }

    private Locale resolveLocale(@Nullable Player online, UUID playerId) {
        return resolveLocale(online, api.players().getOrDefault(playerId));
    }

    private String noneLabel(@Nullable Player online, UUID playerId) {
        return label(resolveLocale(online, playerId), "papi.none", "");
    }

    private Locale resolveLocale(@Nullable Player online, PlayerProfile profile) {
        String custom = profile.preferredLocale();
        if (custom != null && !custom.isBlank()) {
            Locale parsed = Locale.forLanguageTag(custom.replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return online != null ? online.locale() : api.messages().defaultLocale();
    }

    private String boolLabel(Locale loc, boolean value) {
        return label(loc, value ? "papi.bool-true" : "papi.bool-false", String.valueOf(value));
    }

    private String label(Locale loc, String key, String fallback) {
        var msgs = api.messages();
        if (msgs != null && msgs.hasKey(loc, key)) {
            String raw = msgs.raw(loc, key);
            if (raw != null) {
                return raw;
            }
        }
        return fallback;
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
}
