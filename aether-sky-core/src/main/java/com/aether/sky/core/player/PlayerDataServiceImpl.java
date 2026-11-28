package com.aether.sky.core.player;

import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * In-memory cached and asynchronously persisted player profile and name/UUID cache.
 */
public final class PlayerDataServiceImpl implements PlayerDataService {

    private final HikariStorageEngine storage;
    private final Supplier<CoreConfig.ProtectionSection> protectionConfig;
    private final Map<UUID, PlayerProfile> profiles = new ConcurrentHashMap<>();
    private final Map<String, UUID> nameToUuid = new ConcurrentHashMap<>();

    public PlayerDataServiceImpl(
            HikariStorageEngine storage,
            Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        this.storage = storage;
        this.protectionConfig = protectionConfig;
    }

    public void loadHydrated(Collection<PlayerProfile> loaded) {
        profiles.clear();
        nameToUuid.clear();
        for (PlayerProfile p : loaded) {
            profiles.put(p.playerId(), p);
            if (!p.lastName().isBlank()) {
                nameToUuid.put(p.lastName().toLowerCase(Locale.ROOT), p.playerId());
            }
        }
    }

    public Collection<PlayerProfile> allProfilesSnapshot() {
        return java.util.List.copyOf(profiles.values());
    }

    public void recordJoin(Player player) {
        UUID pid = player.getUniqueId();
        String name = player.getName();
        PlayerProfile updated = profiles.compute(pid, (id, cur) -> {
            if (cur == null) {
                return PlayerProfile.defaults(id, name, protectionConfig.get().defaultBorderColor());
            }
            return new PlayerProfile(
                    id, name, cur.borderColor(), cur.borderEnabled(), cur.flyEnabled(),
                    cur.uiPreference(), cur.preferredLocale(), cur.resetCount(), Instant.now()
            );
        });
        nameToUuid.put(name.toLowerCase(Locale.ROOT), pid);
        storage.upsertPlayerProfile(updated);
    }

    public void recordQuit(UUID playerId) {
        PlayerProfile cur = profiles.get(playerId);
        if (cur != null) {
            PlayerProfile updated = new PlayerProfile(
                    cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(), cur.flyEnabled(),
                    cur.uiPreference(), cur.preferredLocale(), cur.resetCount(), Instant.now()
            );
            profiles.put(playerId, updated);
            storage.upsertPlayerProfile(updated);
        }
    }

    @Override
    public PlayerProfile getOrDefault(UUID playerId) {
        PlayerProfile existing = profiles.get(playerId);
        if (existing != null) {
            return existing;
        }
        String resolvedName = resolveName(playerId);
        return PlayerProfile.defaults(playerId, resolvedName, protectionConfig.get().defaultBorderColor());
    }

    @Override
    public Optional<PlayerProfile> findById(UUID playerId) {
        return Optional.ofNullable(profiles.get(playerId));
    }

    @Override
    public Optional<UUID> resolveUuid(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return Optional.empty();
        }
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayerExact(playerName);
            if (online != null) {
                return Optional.of(online.getUniqueId());
            }
        }
        UUID cached = nameToUuid.get(playerName.toLowerCase(Locale.ROOT));
        if (cached != null) {
            return Optional.of(cached);
        }
        if (Bukkit.getServer() != null) {
            OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(playerName);
            if (offline != null) {
                return Optional.of(offline.getUniqueId());
            }
        }
        return Optional.empty();
    }

    @Override
    public String resolveName(UUID playerId) {
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayer(playerId);
            if (online != null) {
                return online.getName();
            }
        }
        PlayerProfile cached = profiles.get(playerId);
        if (cached != null && !cached.lastName().isBlank()) {
            return cached.lastName();
        }
        if (Bukkit.getServer() != null) {
            String offName = Bukkit.getOfflinePlayer(playerId).getName();
            if (offName != null && !offName.isBlank()) {
                return offName;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    @Override
    public CompletableFuture<PlayerProfile> updateBorder(UUID playerId, BorderColor color, boolean enabled) {
        BorderColor storedColor = color == BorderColor.OFF ? BorderColor.BLUE : color;
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), storedColor, enabled && color != BorderColor.OFF,
                cur.flyEnabled(), cur.uiPreference(), cur.preferredLocale(), cur.resetCount(), cur.lastSeen()
        ));
    }

    @Override
    public CompletableFuture<PlayerProfile> updateFly(UUID playerId, boolean enabled) {
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(),
                enabled, cur.uiPreference(), cur.preferredLocale(), cur.resetCount(), cur.lastSeen()
        ));
    }

    @Override
    public CompletableFuture<PlayerProfile> updateUiPreference(UUID playerId, UiPreference preference) {
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(),
                cur.flyEnabled(), preference, cur.preferredLocale(), cur.resetCount(), cur.lastSeen()
        ));
    }

    @Override
    public CompletableFuture<PlayerProfile> updateLocale(UUID playerId, @Nullable String localeTag) {
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(),
                cur.flyEnabled(), cur.uiPreference(), localeTag, cur.resetCount(), cur.lastSeen()
        ));
    }

    @Override
    public CompletableFuture<Integer> incrementResetCount(UUID playerId) {
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(),
                cur.flyEnabled(), cur.uiPreference(), cur.preferredLocale(), cur.resetCount() + 1, cur.lastSeen()
        )).thenApply(PlayerProfile::resetCount);
    }

    @Override
    public CompletableFuture<Void> setResetCount(UUID playerId, int count) {
        int clamped = Math.max(0, count);
        return mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), cur.borderColor(), cur.borderEnabled(),
                cur.flyEnabled(), cur.uiPreference(), cur.preferredLocale(), clamped, cur.lastSeen()
        )).thenApply(p -> null);
    }

    private CompletableFuture<PlayerProfile> mutateAndPersist(UUID playerId, UnaryOperator<PlayerProfile> updater) {
        PlayerProfile next = profiles.compute(playerId, (id, cur) -> {
            PlayerProfile base = cur != null ? cur
                    : PlayerProfile.defaults(id, resolveName(id), protectionConfig.get().defaultBorderColor());
            return updater.apply(base);
        });
        if (!next.lastName().isBlank()) {
            nameToUuid.put(next.lastName().toLowerCase(Locale.ROOT), playerId);
        }
        return storage.upsertPlayerProfile(next).thenApply(v -> next);
    }

    public Locale effectiveLocale(Player player) {
        PlayerProfile profile = profiles.get(player.getUniqueId());
        if (profile != null && profile.preferredLocale() != null && !profile.preferredLocale().isBlank()) {
            Locale parsed = Locale.forLanguageTag(profile.preferredLocale().replace('_', '-'));
            if (!parsed.getLanguage().isEmpty()) {
                return parsed;
            }
        }
        return player.locale();
    }
}
