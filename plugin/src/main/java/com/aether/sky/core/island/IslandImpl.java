package com.aether.sky.core.island;

import com.aether.sky.core.grid.GridMath;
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
            int spacingChunks,
            int sizeChunks,
            int maxSizeChunks,
            UUID owner,
            PermissionRegistryImpl registry
    ) {
        this.spiralIndex = spiralIndex;
        this.identity = new IdentityImpl(id, gameModeId, createdAt, status);
        this.geometry = new GeometryImpl(primaryWorld, gridX, gridZ, centerX, centerY, centerZ, spacingChunks, sizeChunks, maxSizeChunks);
        this.membership = new MembershipImpl(owner);
        this.permissions = new CompiledIslandPermissions(registry, this.membership);
        this.dirtyChunks = new DirtyChunksImpl();
        this.dirtyChunks.canMutate = () -> identity.status() == IslandStatus.ACTIVE;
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
        private final int spacingChunks;
        private volatile ChunkBounds bounds;
        private volatile int maxSizeChunks;
        private final ConcurrentHashMap<String, IslandPoint> homes = new ConcurrentHashMap<>();

        GeometryImpl(
                String primaryWorld,
                int gridX,
                int gridZ,
                int centerX,
                int centerY,
                int centerZ,
                int spacingChunks,
                int sizeChunks,
                int maxSizeChunks
        ) {
            this.primaryWorld = primaryWorld;
            this.gridX = gridX;
            this.gridZ = gridZ;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.spacingChunks = spacingChunks;
            GridMath.validateIslandGeometry(gridX, gridZ, centerX, centerZ, spacingChunks, sizeChunks, maxSizeChunks);
            this.bounds = boundsFor(sizeChunks);
            this.maxSizeChunks = maxSizeChunks;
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
        public int spacingChunks() {
            return spacingChunks;
        }

        private record ChunkBounds(int minChunkX, int minChunkZ, int sizeChunks) {
            boolean contains(int chunkX, int chunkZ) {
                return Integer.compareUnsigned(chunkX - minChunkX, sizeChunks) < 0
                        && Integer.compareUnsigned(chunkZ - minChunkZ, sizeChunks) < 0;
            }
        }

        private ChunkBounds boundsFor(int size) {
            int half = size >>> 1;
            return new ChunkBounds(anchorChunkX() - half, anchorChunkZ() - half, size);
        }

        @Override
        public int sizeChunks() {
            return bounds.sizeChunks();
        }

        @Override
        public boolean containsChunk(int chunkX, int chunkZ) {
            return bounds.contains(chunkX, chunkZ);
        }

        public void setSizeChunks(int sizeChunks) {
            bounds = boundsFor(Math.clamp(sizeChunks, 1, maxSizeChunks));
        }

        public void setMaxSizeChunks(int newMax) {
            this.maxSizeChunks = Math.clamp(newMax, 1, spacingChunks);
            if (sizeChunks() > this.maxSizeChunks) {
                setSizeChunks(this.maxSizeChunks);
            }
        }

        @Override
        public int maxSizeChunks() {
            return maxSizeChunks;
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
        private static final int MAGIC = 0x32445341;
        private final ConcurrentHashMap<String, Set<Long>> byWorld = new ConcurrentHashMap<>();
        private final Set<String> biomeWorlds = ConcurrentHashMap.newKeySet();
        private volatile Runnable onChange = () -> {};
        private java.util.function.BooleanSupplier canMutate = () -> true;
        private int mutationCount;
        private java.util.concurrent.CompletableFuture<Void> idle =
                java.util.concurrent.CompletableFuture.completedFuture(null);

        @Override
        public synchronized Mutation beginMutation() {
            if (!canMutate.getAsBoolean()) {
                throw new IllegalStateException("Island is not active");
            }
            if (mutationCount++ == 0) {
                idle = new java.util.concurrent.CompletableFuture<>();
            }
            var closed = new java.util.concurrent.atomic.AtomicBoolean();
            return () -> {
                if (closed.compareAndSet(false, true)) {
                    endMutation();
                }
            };
        }

        private void endMutation() {
            java.util.concurrent.CompletableFuture<Void> completed = null;
            synchronized (this) {
                if (--mutationCount == 0) {
                    completed = idle;
                }
            }
            if (completed != null) {
                completed.complete(null);
            }
        }

        synchronized java.util.concurrent.CompletableFuture<Void> whenIdle() {
            return idle;
        }

        public void setChangeHook(Runnable onChange) {
            this.onChange = onChange;
        }


        @Override
        public boolean isDirty(String worldName, int chunkX, int chunkZ) {
            Set<Long> set = byWorld.get(worldName);
            return set != null && set.contains(GridMath.pack(chunkX, chunkZ));
        }

        @Override
        public void markDirty(String worldName, int chunkX, int chunkZ) {
            if (byWorld.computeIfAbsent(worldName, w -> ConcurrentHashMap.newKeySet())
                    .add(GridMath.pack(chunkX, chunkZ))) {
                onChange.run();
            }
        }

        @Override
        public void markBiomeDirty(String worldName) {
            if (biomeWorlds.add(worldName)) {
                onChange.run();
            }
        }

        @Override
        public boolean isBiomeDirty(String worldName) {
            return biomeWorlds.contains(worldName);
        }

        @Override
        public Set<String> snapshotDirtyBiomeWorlds() {
            return Set.copyOf(biomeWorlds);
        }

        @Override
        public Set<String> dirtyWorldNames() {
            Set<String> worlds = new java.util.HashSet<>(byWorld.keySet());
            worlds.addAll(biomeWorlds);
            return Set.copyOf(worlds);
        }

        @Override
        public void clearWorld(String worldName) {
            if ((byWorld.remove(worldName) != null) | biomeWorlds.remove(worldName)) {
                onChange.run();
            }
        }

        @Override
        public void clearAll() {
            byWorld.clear();
            biomeWorlds.clear();
            onChange.run();
        }

        @Override
        public List<Long> snapshotDirtyChunks(String worldName) {
            Set<Long> set = byWorld.get(worldName);
            return set == null || set.isEmpty() ? List.of() : List.copyOf(set);
        }

        public byte[] serialize() {
            Set<String> worlds = dirtyWorldNames();
            if (worlds.isEmpty()) {
                return new byte[0];
            }
            try {
                var bytes = new java.io.ByteArrayOutputStream();
                try (var out = new java.io.DataOutputStream(bytes)) {
                    out.writeInt(Integer.reverseBytes(MAGIC));
                    out.writeInt(worlds.size());
                    for (String world : worlds) {
                        out.writeUTF(world);
                        out.writeBoolean(biomeWorlds.contains(world));
                        List<Long> dirty = snapshotDirtyChunks(world);
                        out.writeInt(dirty.size());
                        for (long chunk : dirty) {
                            out.writeLong(chunk);
                        }
                    }
                }
                return bytes.toByteArray();
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        public void deserialize(byte[] bytes) {
            byWorld.clear();
            biomeWorlds.clear();
            if (bytes == null || bytes.length == 0) {
                return;
            }
            try (var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
                if (in.readInt() != Integer.reverseBytes(MAGIC)) {
                    throw new IllegalArgumentException("Invalid dirty chunk format");
                }
                int worlds = in.readInt();
                for (int i = 0; i < worlds; i++) {
                    String world = in.readUTF();
                    if (in.readBoolean()) {
                        biomeWorlds.add(world);
                    }
                    int count = in.readInt();
                    if (count < 0 || count > in.available() / Long.BYTES) {
                        throw new IllegalArgumentException("Invalid dirty chunk count");
                    }
                    Set<Long> chunks = ConcurrentHashMap.newKeySet(count);
                    for (int j = 0; j < count; j++) {
                        chunks.add(in.readLong());
                    }
                    byWorld.put(world, chunks);
                }
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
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
