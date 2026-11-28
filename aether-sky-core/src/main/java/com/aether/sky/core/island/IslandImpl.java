package com.aether.sky.core.island;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandDirtyChunks;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.IslandMetaContainer;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.permission.CompiledIslandPermissions;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Core aggregate root implementation composed of focused, thread-safe sub-components.
 */
public final class IslandImpl implements Island {

    private final IdentityImpl identity;
    private final GeometryImpl geometry;
    private final MembershipImpl membership;
    private final CompiledIslandPermissions permissions;
    private final DirtyChunksImpl dirtyChunks;
    private final MetaContainerImpl meta;
    private final ConcurrentHashMap<String, IslandWarp> warps = new ConcurrentHashMap<>();

    private final long spiralIndex;

    // Raw override bitsets + linked template IDs for recomputation
    private final Map<UUID, TriStateBitSet> roleOverrideBits = new ConcurrentHashMap<>();
    private final Map<UUID, TriStateBitSet> memberOverrideBits = new ConcurrentHashMap<>();
    private volatile TriStateBitSet guestOverrideBits = TriStateBitSet.EMPTY;
    private volatile TriStateBitSet settingOverrideBits = TriStateBitSet.EMPTY;
    private volatile @Nullable UUID guestLinkedTemplateId;
    private volatile @Nullable UUID settingLinkedTemplateId;

    private volatile @Nullable java.util.function.Consumer<IslandMetaChange> metaChangeHook;

    public record IslandMetaChange(UUID islandId, String key, @Nullable String value) {
    }

    public IslandImpl(
            UUID id,
            String gameModeId,
            Instant createdAt,
            IslandStatus status,
            long spiralIndex,
            String primaryWorld,
            int gridX,
            int gridZ,
            int centerX,
            int centerY,
            int centerZ,
            int spacing,
            int protectionRadius,
            int maxRadius,
            UUID owner,
            PermissionRegistryImpl registry
    ) {
        this.spiralIndex = spiralIndex;
        this.identity = new IdentityImpl(id, gameModeId, createdAt, status);
        this.geometry = new GeometryImpl(primaryWorld, gridX, gridZ, centerX, centerY, centerZ, spacing, protectionRadius, maxRadius);
        this.membership = new MembershipImpl(owner);
        this.permissions = new CompiledIslandPermissions(registry, this.membership);
        this.dirtyChunks = new DirtyChunksImpl();
        this.meta = new MetaContainerImpl(id, change -> {
            var hook = this.metaChangeHook;
            if (hook != null) {
                hook.accept(change);
            }
        });
    }

    public void setMetaChangeHook(@Nullable java.util.function.Consumer<IslandMetaChange> hook) {
        this.metaChangeHook = hook;
    }

    public long spiralIndex() {
        return spiralIndex;
    }

    @Override
    public IdentityImpl identity() {
        return identity;
    }

    @Override
    public GeometryImpl geometry() {
        return geometry;
    }

    @Override
    public MembershipImpl membership() {
        return membership;
    }

    @Override
    public CompiledIslandPermissions permissions() {
        return permissions;
    }

    @Override
    public DirtyChunksImpl dirtyChunks() {
        return dirtyChunks;
    }

    @Override
    public MetaContainerImpl meta() {
        return meta;
    }

    public Map<UUID, TriStateBitSet> roleOverrideBitsMap() {
        return roleOverrideBits;
    }

    public Map<UUID, TriStateBitSet> memberOverrideBitsMap() {
        return memberOverrideBits;
    }

    public TriStateBitSet guestOverrideBits() {
        return guestOverrideBits;
    }

    public void setGuestOverrideBits(TriStateBitSet bits) {
        this.guestOverrideBits = bits;
    }

    public TriStateBitSet settingOverrideBits() {
        return settingOverrideBits;
    }

    public void setSettingOverrideBits(TriStateBitSet bits) {
        this.settingOverrideBits = bits;
    }

    @Override
    public @Nullable UUID guestLinkedTemplateId() {
        return guestLinkedTemplateId;
    }

    public void setGuestLinkedTemplateId(@Nullable UUID id) {
        this.guestLinkedTemplateId = id;
    }

    @Override
    public @Nullable UUID settingLinkedTemplateId() {
        return settingLinkedTemplateId;
    }

    public void setSettingLinkedTemplateId(@Nullable UUID id) {
        this.settingLinkedTemplateId = id;
    }

    public Collection<UUID> allLinkedTemplateIds() {
        Set<UUID> ids = new java.util.HashSet<>();
        for (IslandRole role : membership.roles()) {
            if (role.linkedTemplateId() != null) {
                ids.add(role.linkedTemplateId());
            }
        }
        if (guestLinkedTemplateId != null) {
            ids.add(guestLinkedTemplateId);
        }
        if (settingLinkedTemplateId != null) {
            ids.add(settingLinkedTemplateId);
        }
        for (IslandCoop coop : membership.coops()) {
            if (coop.templateId() != null) {
                ids.add(coop.templateId());
            }
        }
        return ids;
    }

    public void recompilePermissions(Function<UUID, @Nullable PermissionTemplateImpl> templateLookup) {
        Map<UUID, TriStateBitSet> compiledRoles = new HashMap<>();
        for (IslandRole role : membership.roles()) {
            TriStateBitSet override = roleOverrideBits.getOrDefault(role.id(), TriStateBitSet.EMPTY);
            TriStateBitSet tplBits = null;
            if (role.linkedTemplateId() != null) {
                PermissionTemplateImpl tpl = templateLookup.apply(role.linkedTemplateId());
                if (tpl != null) {
                    tplBits = tpl.bitSet();
                }
            }
            compiledRoles.put(role.id(), CompiledIslandPermissions.computeEffective(tplBits, override));
        }

        TriStateBitSet guestTpl = null;
        if (guestLinkedTemplateId != null) {
            PermissionTemplateImpl tpl = templateLookup.apply(guestLinkedTemplateId);
            if (tpl != null) {
                guestTpl = tpl.bitSet();
            }
        }
        TriStateBitSet compiledGuest = CompiledIslandPermissions.computeEffective(guestTpl, guestOverrideBits);

        TriStateBitSet settingTpl = null;
        if (settingLinkedTemplateId != null) {
            PermissionTemplateImpl tpl = templateLookup.apply(settingLinkedTemplateId);
            if (tpl != null) {
                settingTpl = tpl.bitSet();
            }
        }
        TriStateBitSet compiledSettings = CompiledIslandPermissions.computeEffective(settingTpl, settingOverrideBits);

        Map<UUID, TriStateBitSet> compiledCoops = new HashMap<>();
        Instant now = Instant.now();
        for (IslandCoop coop : membership.coops()) {
            if (coop.isExpired(now) || coop.templateId() == null) {
                continue;
            }
            PermissionTemplateImpl tpl = templateLookup.apply(coop.templateId());
            if (tpl != null) {
                compiledCoops.put(coop.playerId(), tpl.bitSet());
            }
        }

        permissions.publish(compiledRoles, memberOverrideBits, compiledCoops, compiledGuest, compiledSettings);
    }

    public Collection<IslandWarp> warpsSnapshot() {
        return Collections.unmodifiableCollection(warps.values());
    }

    public Optional<IslandWarp> warp(String name) {
        return Optional.ofNullable(warps.get(name.toLowerCase(java.util.Locale.ROOT)));
    }

    public void putWarp(IslandWarp warp) {
        warps.put(warp.name().toLowerCase(java.util.Locale.ROOT), warp);
    }

    public @Nullable IslandWarp removeWarp(String name) {
        return warps.remove(name.toLowerCase(java.util.Locale.ROOT));
    }

    public void clearWarps() {
        warps.clear();
    }

    public static final class IdentityImpl implements IslandIdentity {
        private final UUID id;
        private final String gameModeId;
        private final Instant createdAt;
        private volatile IslandStatus status;
        private volatile @Nullable String name;
        private volatile @Nullable String description;
        private volatile Instant lastActiveAt;
        private volatile @Nullable Instant deletedAt;

        IdentityImpl(UUID id, String gameModeId, Instant createdAt, IslandStatus status) {
            this.id = id;
            this.gameModeId = gameModeId;
            this.createdAt = createdAt;
            this.status = status;
            this.lastActiveAt = createdAt;
        }

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public String gameModeId() {
            return gameModeId;
        }

        @Override
        public Instant createdAt() {
            return createdAt;
        }

        @Override
        public IslandStatus status() {
            return status;
        }

        public void setStatus(IslandStatus status) {
            this.status = status;
        }

        @Override
        public @Nullable String name() {
            return name;
        }

        public void setName(@Nullable String name) {
            this.name = name;
        }

        @Override
        public @Nullable String description() {
            return description;
        }

        public void setDescription(@Nullable String description) {
            this.description = description;
        }

        @Override
        public Instant lastActiveAt() {
            return lastActiveAt;
        }

        public void setLastActiveAt(Instant lastActiveAt) {
            this.lastActiveAt = lastActiveAt != null ? lastActiveAt : createdAt;
        }

        @Override
        public @Nullable Instant deletedAt() {
            return deletedAt;
        }

        public void setDeletedAt(@Nullable Instant deletedAt) {
            this.deletedAt = deletedAt;
        }
    }

    public static final class GeometryImpl implements IslandGeometry {
        private final String primaryWorld;
        private final int gridX;
        private final int gridZ;
        private final int centerX;
        private final int centerY;
        private final int centerZ;
        private final int spacing;
        private volatile int protectionRadius;
        private volatile int maxRadius;
        private final ConcurrentHashMap<String, IslandPoint> homes = new ConcurrentHashMap<>();

        GeometryImpl(
                String primaryWorld,
                int gridX,
                int gridZ,
                int centerX,
                int centerY,
                int centerZ,
                int spacing,
                int protectionRadius,
                int maxRadius
        ) {
            this.primaryWorld = primaryWorld;
            this.gridX = gridX;
            this.gridZ = gridZ;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.spacing = spacing;
            this.protectionRadius = protectionRadius;
            this.maxRadius = maxRadius;
        }

        @Override
        public String primaryWorld() {
            return primaryWorld;
        }

        @Override
        public int gridX() {
            return gridX;
        }

        @Override
        public int gridZ() {
            return gridZ;
        }

        @Override
        public int centerX() {
            return centerX;
        }

        @Override
        public int centerY() {
            return centerY;
        }

        @Override
        public int centerZ() {
            return centerZ;
        }

        @Override
        public int spacing() {
            return spacing;
        }

        @Override
        public int protectionRadius() {
            return protectionRadius;
        }

        public void setProtectionRadius(int protectionRadius) {
            this.protectionRadius = Math.max(1, Math.min(maxRadius, protectionRadius));
        }

        public void setMaxRadius(int newMax) {
            this.maxRadius = Math.max(1, newMax);
            if (this.protectionRadius > this.maxRadius) {
                this.protectionRadius = this.maxRadius;
            }
        }

        @Override
        public int maxRadius() {
            return maxRadius;
        }

        @Override
        public Map<String, IslandPoint> homes() {
            return Collections.unmodifiableMap(homes);
        }

        @Override
        public Optional<IslandPoint> home(String name) {
            return Optional.ofNullable(homes.get(name));
        }

        public void putHome(String name, IslandPoint point) {
            homes.put(name, point);
        }

        public boolean removeHome(String name) {
            return homes.remove(name) != null;
        }

        public void clearHomes() {
            homes.clear();
        }
    }

    public static final class MembershipImpl implements IslandMembership {
        private volatile UUID owner;
        private final ConcurrentHashMap<UUID, IslandMember> members = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<UUID, IslandCoop> coops = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<UUID, IslandRole> roles = new ConcurrentHashMap<>();
        private final Set<UUID> banned = ConcurrentHashMap.newKeySet();

        MembershipImpl(UUID owner) {
            this.owner = owner;
        }

        @Override
        public UUID owner() {
            return owner;
        }

        public void setOwner(UUID owner) {
            this.owner = owner;
        }

        @Override
        public Collection<IslandMember> members() {
            return Collections.unmodifiableCollection(members.values());
        }

        @Override
        public Optional<IslandMember> member(UUID playerId) {
            return Optional.ofNullable(members.get(playerId));
        }

        public void putMember(IslandMember member) {
            members.put(member.playerId(), member);
        }

        public void removeMember(UUID playerId) {
            members.remove(playerId);
        }

        @Override
        public Collection<IslandRole> roles() {
            return Collections.unmodifiableCollection(roles.values());
        }

        @Override
        public Optional<IslandRole> role(UUID roleId) {
            return Optional.ofNullable(roles.get(roleId));
        }

        @Override
        public Optional<IslandRole> roleByName(String name) {
            for (IslandRole role : roles.values()) {
                if (role.name().equalsIgnoreCase(name)) {
                    return Optional.of(role);
                }
            }
            return Optional.empty();
        }

        public void putRole(IslandRole role) {
            roles.put(role.id(), role);
        }

        public void removeRole(UUID roleId) {
            roles.remove(roleId);
        }

        @Override
        public Set<UUID> banned() {
            return Collections.unmodifiableSet(banned);
        }

        public void addBan(UUID playerId) {
            banned.add(playerId);
        }

        public void removeBan(UUID playerId) {
            banned.remove(playerId);
        }

        @Override
        public Collection<IslandCoop> coops() {
            return Collections.unmodifiableCollection(coops.values());
        }

        @Override
        public Optional<IslandCoop> coop(UUID playerId) {
            return Optional.ofNullable(coops.get(playerId));
        }

        public void putCoop(IslandCoop coop) {
            coops.put(coop.playerId(), coop);
        }

        public @Nullable IslandCoop removeCoop(UUID playerId) {
            return coops.remove(playerId);
        }

        public void clearCoops() {
            coops.clear();
        }
    }

    public static final class DirtyChunksImpl implements IslandDirtyChunks {
        private final ConcurrentHashMap<String, Set<Long>> byWorld = new ConcurrentHashMap<>();

        @Override
        public boolean isDirty(String worldName, int chunkX, int chunkZ) {
            Set<Long> set = byWorld.get(worldName);
            return set != null && set.contains(GridMath.pack(chunkX, chunkZ));
        }

        @Override
        public void markDirty(String worldName, int chunkX, int chunkZ) {
            byWorld.computeIfAbsent(worldName, w -> ConcurrentHashMap.newKeySet())
                    .add(GridMath.pack(chunkX, chunkZ));
        }

        @Override
        public void clearWorld(String worldName) {
            byWorld.remove(worldName);
        }

        @Override
        public void clearAll() {
            byWorld.clear();
        }

        @Override
        public List<Long> snapshotDirtyChunks(String worldName) {
            Set<Long> set = byWorld.get(worldName);
            return set == null || set.isEmpty() ? List.of() : List.copyOf(set);
        }

        public byte[] serialize() {
            if (byWorld.isEmpty()) {
                return new byte[0];
            }
            Map<String, List<Long>> snap = new LinkedHashMap<>();
            int size = 4;
            for (Map.Entry<String, Set<Long>> e : byWorld.entrySet()) {
                List<Long> list = List.copyOf(e.getValue());
                if (list.isEmpty()) {
                    continue;
                }
                snap.put(e.getKey(), list);
                byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
                size += 4 + nameBytes.length + 4 + (list.size() * 8);
            }
            ByteBuffer buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(snap.size());
            for (Map.Entry<String, List<Long>> e : snap.entrySet()) {
                byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
                buf.putInt(nameBytes.length);
                buf.put(nameBytes);
                buf.putInt(e.getValue().size());
                for (long chunkKey : e.getValue()) {
                    buf.putLong(chunkKey);
                }
            }
            return buf.array();
        }

        public void deserialize(byte[] bytes) {
            byWorld.clear();
            if (bytes == null || bytes.length < 4) {
                return;
            }
            ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int worldCount = buf.getInt();
            for (int i = 0; i < worldCount && buf.remaining() >= 8; i++) {
                int len = buf.getInt();
                byte[] nameBytes = new byte[len];
                buf.get(nameBytes);
                String world = new String(nameBytes, StandardCharsets.UTF_8);
                int chunkCount = buf.getInt();
                Set<Long> set = ConcurrentHashMap.newKeySet(chunkCount);
                for (int c = 0; c < chunkCount && buf.remaining() >= 8; c++) {
                    set.add(buf.getLong());
                }
                byWorld.put(world, set);
            }
        }
    }

    public static final class MetaContainerImpl implements IslandMetaContainer {
        private final UUID islandId;
        private final ConcurrentHashMap<String, String> raw = new ConcurrentHashMap<>();
        private final java.util.function.Consumer<IslandMetaChange> onChange;

        MetaContainerImpl(UUID islandId, java.util.function.Consumer<IslandMetaChange> onChange) {
            this.islandId = islandId;
            this.onChange = onChange;
        }

        public void loadRaw(String key, String value) {
            raw.put(key, value);
        }

        @Override
        public <T> Optional<T> get(IslandMetaKey<T> key) {
            String encoded = raw.get(key.key().asString());
            if (encoded == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(key.deserializer().apply(encoded));
        }

        @Override
        public <T> void set(IslandMetaKey<T> key, T value) {
            String k = key.key().asString();
            String encoded = key.serializer().apply(value);
            raw.put(k, encoded);
            onChange.accept(new IslandMetaChange(islandId, k, encoded));
        }

        @Override
        public void remove(IslandMetaKey<?> key) {
            String k = key.key().asString();
            if (raw.remove(k) != null) {
                onChange.accept(new IslandMetaChange(islandId, k, null));
            }
        }

        @Override
        public Set<NamespacedKey> keys() {
            List<NamespacedKey> list = new ArrayList<>(raw.size());
            for (String s : raw.keySet()) {
                NamespacedKey nk = NamespacedKey.fromString(s);
                if (nk != null) {
                    list.add(nk);
                }
            }
            return Set.copyOf(list);
        }
    }
}
