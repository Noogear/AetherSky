package com.aether.sky.core.permission;

import com.aether.config.annotation.Default;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.sky.api.event.IslandTemplateApplyEvent;
import com.aether.sky.api.event.IslandTemplateUpdateEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.PermissionTemplateService;
import com.aether.sky.api.permission.TemplateBindingMode;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Unified permission & setting template service supporting:
 * <ul>
 *   <li>Server YAML presets loaded from {@code templates/**} via {@code aether-config DirectoryConfig.fileAsEntry()}</li>
 *   <li>Player/Island custom templates persisted in SQL</li>
 *   <li>Both live-linked ({@link TemplateBindingMode#LINKED}) and one-shot ({@link TemplateBindingMode#SNAPSHOT}) bindings</li>
 * </ul>
 */
public final class PermissionTemplateServiceImpl implements PermissionTemplateService {

    public record TemplatePresetFile(
            @Default("Unnamed Preset") String displayName,
            @Default("ROLE") TemplateScope scope,
            Map<String, TriState> flags
    ) {
    }

    private final PermissionRegistryImpl registry;
    private final SpatialIslandIndex spatialIndex;
    private final HikariStorageEngine storage;
    private final Executor ioExecutor;
    private final ClusterSyncBus syncBus;
    private final @Nullable DirectoryConfig<TemplatePresetFile> presetDirectory;
    private final @Nullable Path templatesDir;

    private final Map<UUID, PermissionTemplateImpl> templatesById = new ConcurrentHashMap<>();
    private final Map<String, UUID> presetIdsByKey = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> linkedIslandsByTemplate = new ConcurrentHashMap<>();

    public PermissionTemplateServiceImpl(
            PermissionRegistryImpl registry,
            SpatialIslandIndex spatialIndex,
            HikariStorageEngine storage,
            Executor ioExecutor,
            @Nullable ConfigManager configManager,
            @Nullable Path templatesDir,
            @Nullable ResourceProvider resourceProvider
    ) {
        this(registry, spatialIndex, storage, ioExecutor, new NoOpClusterSyncBus("local"),
                configManager, templatesDir, resourceProvider);
    }

    public PermissionTemplateServiceImpl(
            PermissionRegistryImpl registry,
            SpatialIslandIndex spatialIndex,
            HikariStorageEngine storage,
            Executor ioExecutor,
            ClusterSyncBus syncBus,
            @Nullable ConfigManager configManager,
            @Nullable Path templatesDir,
            @Nullable ResourceProvider resourceProvider
    ) {
        this.registry = registry;
        this.spatialIndex = spatialIndex;
        this.storage = storage;
        this.ioExecutor = ioExecutor;
        this.syncBus = syncBus;
        this.templatesDir = templatesDir;
        if (configManager != null && templatesDir != null) {
            var builder = configManager.directory(templatesDir)
                    .bind(TemplatePresetFile.class)
                    .recursive()
                    .fileAsEntry(true)
                    .supportInheritance()
                    .resourcePrefix("templates/");
            if (resourceProvider != null) {
                builder.defaults(
                        resourceProvider,
                        DirectoryConfig.DefaultSeedPolicy.ONLY_WHEN_EMPTY,
                        "templates/roles/admin.yml",
                        "templates/roles/co-owner.yml",
                        "templates/roles/builder.yml",
                        "templates/roles/member.yml",
                        "templates/roles/coop.yml",
                        "templates/roles/treasurer.yml",
                        "templates/roles/shop-clerk.yml",
                        "templates/roles/visitor-public.yml",
                        "templates/roles/guest.yml",
                        "templates/settings/default.yml",
                        "templates/settings/peaceful.yml",
                        "templates/settings/commercial-island.yml"
                );
            }
            this.presetDirectory = builder.load();
            this.presetDirectory.onReload((prev, next) -> syncPresetsFromDirectory(next));
        } else {
            this.presetDirectory = null;
        }
    }

    private volatile long presetRegistryRevision = -1;

    public void loadHydrated(
            Collection<HikariStorageEngine.LoadedTemplate> dbTemplates,
            Collection<IslandImpl> islands
    ) {
        templatesById.clear();
        presetIdsByKey.clear();
        linkedIslandsByTemplate.clear();

        for (HikariStorageEngine.LoadedTemplate lt : dbTemplates) {
            Map<NamespacedKey, TriState> decoded = PermissionTemplateImpl.decodeEntries(lt.bitSet(), lt.scope(), registry);
            PermissionTemplateImpl impl = new PermissionTemplateImpl(
                    lt.id(), lt.key(), lt.displayName(), lt.scope(), lt.source(), lt.ownerId(), decoded, registry
            );
            templatesById.put(impl.id(), impl);
            if (impl.source() == TemplateSource.SERVER_PRESET) {
                presetIdsByKey.put(impl.key().toLowerCase(Locale.ROOT), impl.id());
            }
        }

        if (presetDirectory != null) {
            syncPresetsFromDirectory(presetDirectory.all());
        }

        for (IslandImpl island : islands) {
            rebuildReverseLinks(island);
            island.recompilePermissions(this::getInternal);
        }
    }

    public void resyncPresetsIfNeeded() {
        if (presetDirectory != null && presetRegistryRevision != registry.revision()) {
            syncPresetsFromDirectory(presetDirectory.all());
        }
    }

    private synchronized void syncPresetsFromDirectory(Map<String, TemplatePresetFile> files) {
        long revision = registry.revision();
        for (Map.Entry<String, TemplatePresetFile> entry : files.entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            TemplatePresetFile cfg = entry.getValue();
            Map<NamespacedKey, TriState> parsed = parseFlagMap(cfg.flags(), cfg.scope());
            UUID id = presetIdsByKey.computeIfAbsent(key,
                    k -> UUID.nameUUIDFromBytes(("aethersky:preset:" + k).getBytes(StandardCharsets.UTF_8)));

            PermissionTemplateImpl existing = templatesById.get(id);
            if (existing == null) {
                PermissionTemplateImpl created = new PermissionTemplateImpl(
                        id, key, cfg.displayName(), cfg.scope(), TemplateSource.SERVER_PRESET, null, parsed, registry
                );
                templatesById.put(id, created);
            } else {
                existing.setDisplayName(cfg.displayName());
                existing.updateEntries(parsed, registry);
                recompileLinkedIslands(id);
            }
        }
        presetRegistryRevision = revision;
    }

    private Map<NamespacedKey, TriState> parseFlagMap(@Nullable Map<String, TriState> raw, TemplateScope scope) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<NamespacedKey, TriState> out = new LinkedHashMap<>();
        for (Map.Entry<String, TriState> e : raw.entrySet()) {
            if (scope == TemplateScope.SETTING) {
                registry.getSetting(e.getKey()).ifPresent(s -> out.put(s.key(), e.getValue()));
            } else {
                registry.getPermission(e.getKey()).ifPresent(p -> out.put(p.key(), e.getValue()));
            }
        }
        return out;
    }

    public @Nullable PermissionTemplateImpl getInternal(@Nullable UUID id) {
        return id != null ? templatesById.get(id) : null;
    }

    public void rebuildReverseLinks(IslandImpl island) {
        for (Set<UUID> set : linkedIslandsByTemplate.values()) {
            set.remove(island.id());
        }
        for (UUID tplId : island.allLinkedTemplateIds()) {
            linkedIslandsByTemplate.computeIfAbsent(tplId, k -> ConcurrentHashMap.newKeySet()).add(island.id());
        }
    }

    @Override
    public Optional<PermissionTemplate> getTemplate(UUID templateId) {
        return Optional.ofNullable(templatesById.get(templateId));
    }

    @Override
    public Optional<PermissionTemplate> findTemplate(String keyOrName, @Nullable UUID ownerHint) {
        if (keyOrName == null || keyOrName.isBlank()) {
            return Optional.empty();
        }
        String q = keyOrName.trim().toLowerCase(Locale.ROOT);
        if (q.startsWith("minecraft:")) {
            q = q.substring("minecraft:".length());
        }
        if (ownerHint != null) {
            for (PermissionTemplateImpl tpl : templatesById.values()) {
                if (ownerHint.equals(tpl.ownerId()) && tpl.key().equalsIgnoreCase(q)) {
                    return Optional.of(tpl);
                }
            }
            for (PermissionTemplateImpl tpl : templatesById.values()) {
                if (ownerHint.equals(tpl.ownerId()) && tpl.key().toLowerCase(Locale.ROOT).endsWith("/" + q)) {
                    return Optional.of(tpl);
                }
            }
        }
        UUID presetId = presetIdsByKey.get(q);
        if (presetId != null) {
            return Optional.ofNullable(templatesById.get(presetId));
        }
        for (PermissionTemplateImpl tpl : templatesById.values()) {
            if (tpl.key().equalsIgnoreCase(q)) {
                return Optional.of(tpl);
            }
        }
        if (!q.contains("/")) {
            String suffix = "/" + q;
            for (PermissionTemplateImpl tpl : templatesById.values()) {
                if (tpl.source() == TemplateSource.SERVER_PRESET
                        && tpl.key().toLowerCase(Locale.ROOT).endsWith(suffix)) {
                    return Optional.of(tpl);
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public Collection<PermissionTemplate> listTemplates(TemplateScope scope) {
        return templatesById.values().stream()
                .filter(t -> t.scope() == scope)
                .<PermissionTemplate>map(t -> t)
                .toList();
    }

    @Override
    public Collection<PermissionTemplate> listPresets() {
        return templatesById.values().stream()
                .filter(t -> t.source() == TemplateSource.SERVER_PRESET)
                .<PermissionTemplate>map(t -> t)
                .toList();
    }

    @Override
    public Collection<PermissionTemplate> listOwnerTemplates(UUID ownerId) {
        return templatesById.values().stream()
                .filter(t -> ownerId.equals(t.ownerId()))
                .<PermissionTemplate>map(t -> t)
                .toList();
    }

    @Override
    public CompletableFuture<PermissionTemplate> createTemplate(
            String key,
            String displayName,
            TemplateScope scope,
            TemplateSource source,
            @Nullable UUID ownerId,
            Map<NamespacedKey, TriState> entries
    ) {
        UUID id = UUID.randomUUID();
        PermissionTemplateImpl tpl = new PermissionTemplateImpl(id, key, displayName, scope, source, ownerId, entries, registry);
        templatesById.put(id, tpl);
        if (source == TemplateSource.SERVER_PRESET) {
            presetIdsByKey.put(key.toLowerCase(Locale.ROOT), id);
        }
        return storage.upsertTemplate(tpl).thenApply(v -> tpl);
    }

    @Override
    public CompletableFuture<PermissionTemplate> updateTemplate(UUID templateId, Map<NamespacedKey, TriState> entries) {
        PermissionTemplateImpl tpl = templatesById.get(templateId);
        if (tpl == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + templateId));
        }
        tpl.updateEntries(entries, registry);
        int affected = recompileLinkedIslands(templateId);
        PaperRuntime.callEvent(new IslandTemplateUpdateEvent(tpl, affected, PaperRuntime.isCurrentThreadAsync()));
        syncBus.publishTemplateUpdate(templateId);
        return storage.upsertTemplate(tpl).thenApply(v -> tpl);
    }

    @Override
    public CompletableFuture<PermissionTemplate> renameTemplate(UUID templateId, String newKey, String newDisplayName) {
        PermissionTemplateImpl tpl = templatesById.get(templateId);
        if (tpl == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + templateId));
        }
        if (tpl.source() == TemplateSource.SERVER_PRESET) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Server presets cannot be renamed via API"));
        }
        String trimmedKey = newKey != null ? newKey.trim() : "";
        String trimmedName = newDisplayName != null ? newDisplayName.trim() : "";
        if (trimmedKey.isEmpty() || trimmedName.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Template key and display name must not be blank"));
        }
        for (PermissionTemplateImpl other : templatesById.values()) {
            if (!other.id().equals(templateId)
                    && Objects.equals(other.ownerId(), tpl.ownerId())
                    && other.key().equalsIgnoreCase(trimmedKey)) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Template key already exists: " + trimmedKey));
            }
        }
        tpl.setKey(trimmedKey);
        tpl.setDisplayName(trimmedName);
        syncBus.publishTemplateUpdate(templateId);
        return storage.upsertTemplate(tpl).thenApply(v -> tpl);
    }

    @Override
    public CompletableFuture<Void> deleteTemplate(UUID templateId) {
        PermissionTemplateImpl removed = templatesById.remove(templateId);
        if (removed == null) {
            return CompletableFuture.completedFuture(null);
        }
        if (removed.source() == TemplateSource.SERVER_PRESET) {
            presetIdsByKey.remove(removed.key().toLowerCase(Locale.ROOT));
        }
        Set<UUID> affected = linkedIslandsByTemplate.remove(templateId);
        if (affected != null) {
            for (UUID islandId : affected) {
                spatialIndex.getInternalById(islandId).ifPresent(island -> {
                    detachTemplateFromIsland(island, templateId);
                    island.recompilePermissions(this::getInternal);
                    storage.queueRolesWrite(island);
                    storage.queueFlagWrite(island);
                });
            }
        }
        syncBus.publishTemplateUpdate(templateId);
        return storage.deleteTemplate(templateId);
    }

    @Override
    public CompletableFuture<Void> applyToRole(Island island, UUID roleId, UUID templateId, TemplateBindingMode mode) {
        IslandImpl impl = requireImpl(island);
        PermissionTemplateImpl tpl = requireTemplate(templateId);
        if (fireApplyCancelled(impl, tpl, mode)) {
            return CompletableFuture.completedFuture(null);
        }
        IslandRole existing = impl.membership().role(roleId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown role " + roleId));

        if (mode == TemplateBindingMode.LINKED) {
            impl.membership().putRole(new IslandRole(existing.id(), existing.name(), existing.priority(), tpl.id()));
            impl.roleOverrideBitsMap().put(roleId, TriStateBitSet.EMPTY);
        } else {
            impl.membership().putRole(new IslandRole(existing.id(), existing.name(), existing.priority(), null));
            impl.roleOverrideBitsMap().put(roleId, tpl.bitSet());
        }
        rebuildReverseLinks(impl);
        impl.recompilePermissions(this::getInternal);
        storage.queueRolesWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> applyToMember(Island island, UUID memberId, UUID templateId, TemplateBindingMode mode) {
        IslandImpl impl = requireImpl(island);
        PermissionTemplateImpl tpl = requireTemplate(templateId);
        if (fireApplyCancelled(impl, tpl, mode)) {
            return CompletableFuture.completedFuture(null);
        }
        impl.memberOverrideBitsMap().put(memberId, tpl.bitSet());
        impl.recompilePermissions(this::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> applyToGuest(Island island, UUID templateId, TemplateBindingMode mode) {
        IslandImpl impl = requireImpl(island);
        PermissionTemplateImpl tpl = requireTemplate(templateId);
        if (fireApplyCancelled(impl, tpl, mode)) {
            return CompletableFuture.completedFuture(null);
        }
        if (mode == TemplateBindingMode.LINKED) {
            impl.setGuestLinkedTemplateId(tpl.id());
            impl.setGuestOverrideBits(TriStateBitSet.EMPTY);
        } else {
            impl.setGuestLinkedTemplateId(null);
            impl.setGuestOverrideBits(tpl.bitSet());
        }
        rebuildReverseLinks(impl);
        impl.recompilePermissions(this::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> applyToSettings(Island island, UUID templateId, TemplateBindingMode mode) {
        IslandImpl impl = requireImpl(island);
        PermissionTemplateImpl tpl = requireTemplate(templateId);
        if (fireApplyCancelled(impl, tpl, mode)) {
            return CompletableFuture.completedFuture(null);
        }
        if (mode == TemplateBindingMode.LINKED) {
            impl.setSettingLinkedTemplateId(tpl.id());
            impl.setSettingOverrideBits(TriStateBitSet.EMPTY);
        } else {
            impl.setSettingLinkedTemplateId(null);
            impl.setSettingOverrideBits(tpl.bitSet());
        }
        rebuildReverseLinks(impl);
        impl.recompilePermissions(this::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Integer> reloadPresets() {
        if (presetDirectory == null) {
            return CompletableFuture.completedFuture(0);
        }
        return presetDirectory.reloadAsync(ioExecutor)
                .thenApply(res -> res.value() != null ? res.value().size() : 0);
    }

    @Override
    public Set<UUID> linkedIslands(UUID templateId) {
        Set<UUID> ids = linkedIslandsByTemplate.get(templateId);
        return ids == null ? Set.of() : java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(ids));
    }

    public CompletableFuture<PermissionTemplate> saveServerPreset(
            String key,
            String displayName,
            TemplateScope scope,
            Map<NamespacedKey, TriState> entries
    ) {
        if (templatesDir == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Preset directory is not configured"));
        }
        String cleanKey = key.trim().replace('\\', '/').replaceAll("^/+", "");
        if (cleanKey.endsWith(".yml")) {
            cleanKey = cleanKey.substring(0, cleanKey.length() - 4);
        }
        if (cleanKey.isBlank() || cleanKey.contains("..")) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid preset key: " + key));
        }
        Path target = templatesDir.resolve(cleanKey + ".yml").normalize();
        if (!target.startsWith(templatesDir.normalize())) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid preset path: " + key));
        }
        final String finalKey = cleanKey;
        return CompletableFuture.runAsync(() -> {
            try {
                java.nio.file.Files.createDirectories(target.getParent());
                StringBuilder sb = new StringBuilder();
                sb.append("display-name: \"").append(displayName.replace("\"", "\\\"")).append("\"\n");
                sb.append("scope: ").append(scope.name()).append("\n");
                sb.append("flags:");
                if (entries == null || entries.isEmpty()) {
                    sb.append(" {}\n");
                } else {
                    sb.append('\n');
                    for (Map.Entry<NamespacedKey, TriState> e : entries.entrySet()) {
                        NamespacedKey flag = e.getKey();
                        String name = "aethersky".equals(flag.getNamespace()) ? flag.getKey() : flag.toString();
                        sb.append("  ").append(name).append(": ").append(e.getValue().name()).append('\n');
                    }
                }
                java.nio.file.Files.writeString(target, sb.toString(), StandardCharsets.UTF_8);
            } catch (java.io.IOException ex) {
                throw new RuntimeException("Failed to save server preset " + finalKey, ex);
            }
        }, ioExecutor).thenCompose(v -> reloadPresets())
                .thenApply(count -> findTemplate(finalKey, null)
                        .orElseThrow(() -> new IllegalStateException("Saved preset missing after reload: " + finalKey)));
    }

    public CompletableFuture<Boolean> deleteServerPreset(String key) {
        if (templatesDir == null) {
            return CompletableFuture.completedFuture(false);
        }
        String cleanKey = key.trim().replace('\\', '/').replaceAll("^/+", "");
        if (cleanKey.endsWith(".yml")) {
            cleanKey = cleanKey.substring(0, cleanKey.length() - 4);
        }
        if (cleanKey.isBlank() || cleanKey.contains("..")) {
            return CompletableFuture.completedFuture(false);
        }
        Path target = templatesDir.resolve(cleanKey + ".yml").normalize();
        if (!target.startsWith(templatesDir.normalize())) {
            return CompletableFuture.completedFuture(false);
        }
        final String finalKey = cleanKey;
        return CompletableFuture.supplyAsync(() -> {
            try {
                boolean deleted = java.nio.file.Files.deleteIfExists(target);
                if (deleted) {
                    UUID id = presetIdsByKey.remove(finalKey);
                    if (id != null) {
                        templatesById.remove(id);
                        detachLinkedIslandsForDeletedPreset(id);
                    }
                }
                return deleted;
            } catch (java.io.IOException ex) {
                return false;
            }
        }, ioExecutor).thenCompose(deleted -> deleted
                ? reloadPresets().thenApply(c -> true)
                : CompletableFuture.completedFuture(false));
    }

    private void detachLinkedIslandsForDeletedPreset(UUID templateId) {
        Set<UUID> islandIds = linkedIslandsByTemplate.remove(templateId);
        if (islandIds == null) {
            return;
        }
        for (UUID islandId : List.copyOf(islandIds)) {
            spatialIndex.getInternalById(islandId).ifPresent(isl -> {
                detachTemplateFromIsland(isl, templateId);
                isl.recompilePermissions(this::getInternal);
                storage.queueFlagWrite(isl);
            });
        }
    }

    private int recompileLinkedIslands(UUID templateId) {
        Set<UUID> islandIds = linkedIslandsByTemplate.get(templateId);
        if (islandIds == null || islandIds.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (UUID islandId : List.copyOf(islandIds)) {
            Optional<IslandImpl> opt = spatialIndex.getInternalById(islandId);
            if (opt.isPresent()) {
                opt.get().recompilePermissions(this::getInternal);
                count++;
            }
        }
        return count;
    }

    private static void detachTemplateFromIsland(IslandImpl island, UUID templateId) {
        List<IslandRole> updatedRoles = new ArrayList<>();
        for (IslandRole role : island.membership().roles()) {
            if (templateId.equals(role.linkedTemplateId())) {
                updatedRoles.add(new IslandRole(role.id(), role.name(), role.priority(), null));
            }
        }
        updatedRoles.forEach(r -> island.membership().putRole(r));
        if (templateId.equals(island.guestLinkedTemplateId())) {
            island.setGuestLinkedTemplateId(null);
        }
        if (templateId.equals(island.settingLinkedTemplateId())) {
            island.setSettingLinkedTemplateId(null);
        }
    }

    private static IslandImpl requireImpl(Island island) {
        if (island instanceof IslandImpl impl) {
            return impl;
        }
        throw new IllegalArgumentException("Unsupported Island implementation: " + island.getClass().getName());
    }

    private PermissionTemplateImpl requireTemplate(UUID id) {
        PermissionTemplateImpl tpl = templatesById.get(id);
        if (tpl == null) {
            throw new IllegalArgumentException("Unknown template: " + id);
        }
        return tpl;
    }

    private boolean fireApplyCancelled(IslandImpl island, PermissionTemplateImpl tpl, TemplateBindingMode mode) {
        if (Bukkit.getServer() == null) {
            return false;
        }
        IslandTemplateApplyEvent event = new IslandTemplateApplyEvent(island, tpl, mode, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        return event.isCancelled();
    }
}
