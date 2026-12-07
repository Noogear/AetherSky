package com.aether.sky.hook.compat;

import com.aether.common.format.NumberFormatConfig;
import com.aether.common.format.NumberFormatUtil;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.visual.BorderColor;
import com.aether.text.placeholder.registry.CachePolicy;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CoreRootPlaceholders {
    private final AetherSkyProvider api;
    private final ConcurrentHashMap<Locale, LocalizedLabels> localizations = new ConcurrentHashMap<>();

    public CoreRootPlaceholders(AetherSkyProvider api) {
        this.api = Objects.requireNonNull(api);
    }

    public void register(PlaceholderRegistry registry) {
        var keys = registry.contextKeys();
        registry.module("", "core")
                .defaultTag("core")
                .global("island_total_count", CachePolicy.none(), c -> String.valueOf(api.spatial().activeIslandCount()))
                .global("island_total_count_formatted", CachePolicy.global(1_000), c -> formatInt(api.spatial().activeIslandCount()))
                .player("has_island", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return boolLabel(c.get(keys.LOCALE), island != null);
                })
                .player("island_id", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? island.id().toString() : noneLabel(c.get(keys.LOCALE));
                })
                .scoped("island_name", keys.ISLAND_ID, CachePolicy.group(3_000), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    if (island == null) {
                        return noneLabel(c.get(keys.LOCALE));
                    }
                    String n = island.identity().name();
                    return (n != null && !n.isBlank()) ? n : api.players().resolveName(island.owner());
                })
                .player("island_description", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    if (island == null) {
                        return noneLabel(c.get(keys.LOCALE));
                    }
                    String d = island.identity().description();
                    return (d != null && !d.isBlank()) ? d : noneLabel(c.get(keys.LOCALE));
                })
                .player("island_owner", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? api.players().resolveName(island.owner()) : noneLabel(c.get(keys.LOCALE));
                })
                .player("island_gamemode", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? island.gameModeId() : noneLabel(c.get(keys.LOCALE));
                })
                .player("island_members", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.membership().members().size() + 1) : "0";
                })
                .player("island_members_count", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.membership().members().size() + 1) : "0";
                })
                .scoped("island_members_formatted", keys.ISLAND_ID, CachePolicy.group(3_000), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return formatInt(island != null ? island.membership().members().size() + 1 : 0);
                })
                .player("island_online_members", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(countOnlineMembers(island)) : "0";
                })
                .player("island_coops_count", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.membership().coops().size()) : "0";
                })
                .player("island_bans_count", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.membership().banned().size()) : "0";
                })
                .player("island_chunks_area", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf((long) island.geometry().sizeChunks() * island.geometry().sizeChunks()) : "0";
                })
                .player("island_size_chunks", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().sizeChunks()) : "0";
                })
                .player("island_min_size_chunks", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(api.geometry().sizeBounds(island).minChunks()) : "0";
                })
                .player("island_max_size_chunks", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().maxSizeChunks()) : "0";
                })
                .player("island_size", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().sizeBlocks()) : "0";
                })
                .scoped("island_size_formatted", keys.ISLAND_ID, CachePolicy.group(3_000), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return formatInt(island != null ? island.geometry().sizeBlocks() : 0);
                })
                .player("island_max_size", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().maxSizeBlocks()) : "0";
                })
                .player("island_center_x", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().centerX()) : "0";
                })
                .player("island_center_y", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().centerY()) : "0";
                })
                .player("island_center_z", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(island.geometry().centerZ()) : "0";
                })
                .player("island_locked", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return boolLabel(
                                        c.get(keys.LOCALE),
                                        island != null && !island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)
                                );
                })
                .player("island_visitors_count", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    return island != null ? String.valueOf(api.spatial().countVisitorsOnIsland(island)) : "0";
                })
                .player("island_role", keys.ISLAND_ID, CachePolicy.player(1_000), c -> {
                    if (c.player() == null) return "";
                    Island island = c.get(keys.ISLAND);
                    UUID playerId = c.player().getUniqueId();
                    Locale loc = c.get(keys.LOCALE);
                    if (island == null) {
                        return Objects.requireNonNullElse(labels(loc).none(), "");
                    }
                    if (island.owner().equals(playerId)) {
                        return Objects.requireNonNullElse(labels(loc).roleOwner(), "Owner");
                    }
                    return island.membership().member(playerId)
                            .flatMap(m -> m.roleId() != null ? island.membership().role(m.roleId()) : Optional.empty())
                            .map(r -> r.name())
                            .orElseGet(() -> Objects.requireNonNullElse(labels(loc).roleMember(), "Member"));
                })
                .player("location_owner", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island here = c.get(keys.STANDING_ISLAND);
                    return here != null ? api.players().resolveName(here.owner()) : noneLabel(c.get(keys.LOCALE));
                })
                .player("current_island_owner", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island here = c.get(keys.STANDING_ISLAND);
                    return here != null ? api.players().resolveName(here.owner()) : noneLabel(c.get(keys.LOCALE));
                })
                .player("current_island_name", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    Island here = c.get(keys.STANDING_ISLAND);
                    if (here == null) {
                        return noneLabel(c.get(keys.LOCALE));
                    }
                    String n = here.identity().name();
                    return (n != null && !n.isBlank()) ? n : api.players().resolveName(here.owner());
                })
                .player("player_border_color", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID playerId = c.player().getUniqueId();
                    var meta = api.players().meta(playerId);
                    boolean borderEnabled = meta.getOrDefault(PlayerMetaKeys.BORDER_ENABLED, true);
                    BorderColor borderColor = borderEnabled
                            ? meta.getOrDefault(PlayerMetaKeys.BORDER_COLOR, BorderColor.BLUE)
                            : BorderColor.OFF;
                    return borderColor.name();
                })
                .player("player_border_enabled", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID playerId = c.player().getUniqueId();
                    boolean borderEnabled = api.players().meta(playerId)
                            .getOrDefault(PlayerMetaKeys.BORDER_ENABLED, true);
                    return boolLabel(c.get(keys.LOCALE), borderEnabled);
                })
                .relational("same_island", keys.RELATION_ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    Island effectiveIsland = c.get(keys.RELATION_ISLAND);
                    UUID viewerId = c.viewer().getUniqueId();
                    boolean self = viewerId.equals(c.player().getUniqueId());
                    boolean sameIsland = self || effectiveIsland != null && (effectiveIsland.owner().equals(viewerId)
                            || effectiveIsland.membership().member(viewerId).isPresent());
                    return boolLabel(c.get(keys.VIEWER_LOCALE), sameIsland);
                })
                .relational("relation", keys.RELATION_ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    Island effectiveIsland = c.get(keys.RELATION_ISLAND);
                    UUID viewerId = c.viewer().getUniqueId();
                    boolean self = viewerId.equals(c.player().getUniqueId());
                    boolean sameIsland = self || effectiveIsland != null && (effectiveIsland.owner().equals(viewerId)
                            || effectiveIsland.membership().member(viewerId).isPresent());
                    Locale loc = c.get(keys.VIEWER_LOCALE);
                    if (self) return Objects.requireNonNullElse(labels(loc).relSelf(), "self");
                    if (effectiveIsland == null) return Objects.requireNonNullElse(labels(loc).relVisitor(), "visitor");
                    if (effectiveIsland.membership().isBanned(viewerId)) return Objects.requireNonNullElse(labels(loc).relBanned(), "banned");
                    if (sameIsland) return Objects.requireNonNullElse(labels(loc).relMember(), "member");
                    if (effectiveIsland.membership().isActiveCoop(viewerId)) return Objects.requireNonNullElse(labels(loc).relCoop(), "coop");
                    return Objects.requireNonNullElse(labels(loc).relVisitor(), "visitor");
                })
                .relational("relation_color", keys.RELATION_ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    Island effectiveIsland = c.get(keys.RELATION_ISLAND);
                    UUID viewerId = c.viewer().getUniqueId();
                    boolean self = viewerId.equals(c.player().getUniqueId());
                    boolean sameIsland = self || effectiveIsland != null && (effectiveIsland.owner().equals(viewerId)
                            || effectiveIsland.membership().member(viewerId).isPresent());
                    Locale loc = c.get(keys.VIEWER_LOCALE);
                    if (self || sameIsland) return Objects.requireNonNullElse(labels(loc).relColorMember(), "&a");
                    if (effectiveIsland != null && effectiveIsland.membership().isBanned(viewerId)) {
                        return Objects.requireNonNullElse(labels(loc).relColorBanned(), "&c");
                    }
                    if (effectiveIsland != null && effectiveIsland.membership().isActiveCoop(viewerId)) {
                        return Objects.requireNonNullElse(labels(loc).relColorCoop(), "&b");
                    }
                    return Objects.requireNonNullElse(labels(loc).relColorVisitor(), "&7");
                })
                .relational("role", keys.RELATION_ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    Island effectiveIsland = c.get(keys.RELATION_ISLAND);
                    UUID viewerId = c.viewer().getUniqueId();
                    Locale loc = c.get(keys.VIEWER_LOCALE);
                    if (effectiveIsland == null) return Objects.requireNonNullElse(labels(loc).none(), "");
                    if (effectiveIsland.owner().equals(viewerId)) return Objects.requireNonNullElse(labels(loc).roleOwner(), "Owner");
                    if (effectiveIsland.membership().isBanned(viewerId)) return Objects.requireNonNullElse(labels(loc).relBanned(), "Banned");
                    var mem = effectiveIsland.membership().member(viewerId);
                    if (mem.isPresent()) {
                        return mem.get().roleId() != null
                                ? effectiveIsland.membership().role(mem.get().roleId()).map(r -> r.name()).orElse(Objects.requireNonNullElse(labels(loc).roleMember(), "Member"))
                                : Objects.requireNonNullElse(labels(loc).roleMember(), "Member");
                    }
                    if (effectiveIsland.membership().isActiveCoop(viewerId)) return Objects.requireNonNullElse(labels(loc).relCoop(), "Coop");
                    return Objects.requireNonNullElse(labels(loc).relVisitor(), "Visitor");
                })
                .relational("can_pvp", CachePolicy.none(), c -> {
                    Island effectiveIsland = c.get(keys.RELATION_ISLAND);
                    Island standing = c.get(keys.STANDING_ISLAND);
                    if (standing == null) {
                        standing = effectiveIsland;
                    }
                    boolean allowed = standing != null && standing.permissions().getSetting(BuiltInSettings.PVP);
                    return boolLabel(c.get(keys.VIEWER_LOCALE), allowed);
                })
                .register();
    }

    public void clearLabels() {
        localizations.clear();
    }

    private static String formatInt(double value) {
        return NumberFormatUtil.format(value, NumberFormatConfig.DEFAULT);
    }

    private String noneLabel(Locale locale) {
        return Objects.requireNonNullElse(labels(locale).none(), "");
    }

    private String boolLabel(Locale locale, boolean value) {
        var labels = labels(locale);
        return value ? Objects.requireNonNullElse(labels.boolTrue(), "true")
                : Objects.requireNonNullElse(labels.boolFalse(), "false");
    }

    private LocalizedLabels labels(@Nullable Locale locale) {
        Locale effective = locale != null ? locale : Locale.US;
        return localizations.computeIfAbsent(effective, key -> {
            var messages = api.messages();
            return new LocalizedLabels(
                    messages == null ? null : messages.rawOrNull(key, "papi.none"),
                    messages == null ? null : messages.rawOrNull(key, "papi.role-owner"),
                    messages == null ? null : messages.rawOrNull(key, "papi.role-member"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-self"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-visitor"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-banned"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-member"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-coop"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-color-member"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-color-banned"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-color-coop"),
                    messages == null ? null : messages.rawOrNull(key, "papi.rel-color-visitor"),
                    messages == null ? null : messages.rawOrNull(key, "papi.bool-true"),
                    messages == null ? null : messages.rawOrNull(key, "papi.bool-false")
            );
        });
    }

    private record LocalizedLabels(
            @Nullable String none,
            @Nullable String roleOwner,
            @Nullable String roleMember,
            @Nullable String relSelf,
            @Nullable String relVisitor,
            @Nullable String relBanned,
            @Nullable String relMember,
            @Nullable String relCoop,
            @Nullable String relColorMember,
            @Nullable String relColorBanned,
            @Nullable String relColorCoop,
            @Nullable String relColorVisitor,
            @Nullable String boolTrue,
            @Nullable String boolFalse
    ) { }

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
