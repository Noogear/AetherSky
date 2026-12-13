package com.aether.sky.core.player;

import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.core.platform.PlayerMetaContainerImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Slim in-memory cached and asynchronously persisted player identity, locale, UUID/name cache,
 * and {@link PlayerMetaContainer} store backed by {@code players} and {@code player_meta}.
 */
public final class PlayerDataServiceImpl implements PlayerDataService {

    private final HikariStorageEngine storage;
    private final Map<UUID, PlayerProfile> profiles = new ConcurrentHashMap<>();
    private final Map<String, UUID> nameToUuid = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerMetaContainerImpl> playerMetas = new ConcurrentHashMap<>();

    public PlayerDataServiceImpl(HikariStorageEngine storage) {
        this.storage = storage;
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
        try {
            Map<String, Map<String, String>> allMeta = storage.playerMetaStore().loadAll();
            for (Map.Entry<String, Map<String, String>> entry : allMeta.entrySet()) {
                try {
                    UUID pid = UUID.fromString(entry.getKey());
                    PlayerMetaContainerImpl c = playerMetas.computeIfAbsent(pid,
                            id -> new PlayerMetaContainerImpl(id, storage.playerMetaStore()));
                    c.hydrate(entry.getValue());
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public PlayerMetaContainer meta(UUID playerId) {
        return playerMetas.computeIfAbsent(playerId,
                id -> new PlayerMetaContainerImpl(id, storage.playerMetaStore()));
    }

    public Collection<PlayerProfile> allProfilesSnapshot() {
        return List.copyOf(profiles.values());
    }

    public void recordJoin(Player player) {
        UUID pid = player.getUniqueId();
        String name = player.getName();
        PlayerProfile updated = profiles.compute(pid, (id, cur) -> cur == null
                ? PlayerProfile.defaults(id, name)
                : new PlayerProfile(id, name, cur.preferredLocale(), Instant.now()));
        nameToUuid.put(name.toLowerCase(Locale.ROOT), pid);
        storage.upsertPlayerProfile(updated);
    }

    public void recordQuit(UUID playerId) {
        PlayerProfile cur = profiles.get(playerId);
        if (cur != null) {
            PlayerProfile updated = new PlayerProfile(
                    cur.playerId(), cur.lastName(), cur.preferredLocale(), Instant.now());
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
        return PlayerProfile.defaults(playerId, resolveName(playerId));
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
            var op = com.aether.runtime.PlayerIdentityCache.cachedOfflinePlayer(null, playerId);
            String offName = op != null ? op.getName() : null;
            if (offName != null && !offName.isBlank()) {
                return offName;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    private java.util.function.Consumer<UUID> localeChangeListener = ignored -> {};

    public void setLocaleChangeListener(java.util.function.Consumer<UUID> listener) {
        localeChangeListener = listener;
    }

    @Override
    public CompletableFuture<PlayerProfile> updateLocale(UUID playerId, @Nullable String localeTag) {
        var persisted = mutateAndPersist(playerId, cur -> new PlayerProfile(
                cur.playerId(), cur.lastName(), localeTag, cur.lastSeen()));
        localeChangeListener.accept(playerId);
        return persisted;
    }

    private CompletableFuture<PlayerProfile> mutateAndPersist(UUID playerId, UnaryOperator<PlayerProfile> updater) {
        PlayerProfile next = profiles.compute(playerId, (id, cur) -> {
            PlayerProfile base = cur != null ? cur : PlayerProfile.defaults(id, resolveName(id));
            return updater.apply(base);
        });
        if (!next.lastName().isBlank()) {
            nameToUuid.put(next.lastName().toLowerCase(Locale.ROOT), playerId);
        }
        return storage.upsertPlayerProfile(next).thenApply(v -> next);
    }

    public Locale effectiveLocale(Player player) {
        PlayerProfile profile = profiles.get(player.getUniqueId());
        if (profile != null) {
            Locale parsed = profile.parsedPreferredLocale();
            if (parsed != null) return parsed;
        }
        return player.locale();
    }
}
