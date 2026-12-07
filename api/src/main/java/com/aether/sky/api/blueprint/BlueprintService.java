package com.aether.sky.api.blueprint;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Central blueprint bundle registry, schematic file manager, custom parser SPI, and ghost-block preview service
 * for the server's active game mode.
 */
public interface BlueprintService {

    BlueprintService NOOP = new BlueprintService() {
        @Override
        public Collection<BlueprintBundle> listBundles() {
            return List.of();
        }

        @Override
        public Optional<BlueprintBundle> getBundle(String bundleId) {
            return Optional.empty();
        }

        @Override
        public void registerBundle(BlueprintBundle bundle) {
        }

        @Override
        public void unregisterBundle(String bundleId) {
        }

        @Override
        public CompletableFuture<Integer> reloadBundles() {
            return CompletableFuture.completedFuture(0);
        }

        @Override
        public List<Path> listSchematicFiles() {
            return List.of();
        }

        @Override
        public Optional<Path> resolveSchematicFile(String nameOrFile) {
            return Optional.empty();
        }

        @Override
        public boolean deleteSchematicFile(String name) {
            return false;
        }

        @Override
        public boolean renameSchematicFile(String oldName, String newName) {
            return false;
        }

        @Override
        public void registerParser(SchematicParser parser) {
        }

        @Override
        public List<SchematicParser> parsers() {
            return List.of();
        }

        @Override
        public CompletableFuture<Boolean> startPreview(Player player, BlueprintBundle bundle) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<PreviewResult> startPreviewDetailed(Player player, BlueprintBundle bundle) {
            return CompletableFuture.completedFuture(PreviewResult.DISABLED);
        }

        @Override
        public boolean stopPreview(Player player) {
            return false;
        }

        @Override
        public boolean isPreviewing(UUID playerId) {
            return false;
        }
    };

    Collection<BlueprintBundle> listBundles();

    Optional<BlueprintBundle> getBundle(String bundleId);

    void registerBundle(BlueprintBundle bundle);

    void unregisterBundle(String bundleId);

    CompletableFuture<Integer> reloadBundles();

    List<Path> listSchematicFiles();

    Optional<Path> resolveSchematicFile(String nameOrFile);

    boolean deleteSchematicFile(String name);

    boolean renameSchematicFile(String oldName, String newName);

    void registerParser(SchematicParser parser);

    List<SchematicParser> parsers();

    default Optional<SchematicParser> findParser(@Nullable Path schematicFile) {
        if (schematicFile == null) {
            return Optional.empty();
        }
        for (SchematicParser parser : parsers()) {
            if (parser.supports(schematicFile)) {
                return Optional.of(parser);
            }
        }
        return Optional.empty();
    }

    default boolean canPreview(@Nullable Player player) {
        return false;
    }

    default @Nullable String previewPermission() {
        return null;
    }

    default boolean canBypassBundlePermission(@Nullable Player player) {
        return false;
    }

    default boolean canUseBundle(@Nullable Player player, @Nullable BlueprintBundle bundle) {
        return false;
    }

    default boolean canManageBlueprints(@Nullable Player player) {
        return player != null && player.hasPermission(com.aether.sky.api.permission.SkyPermissions.ADMIN);
    }

    CompletableFuture<Boolean> startPreview(Player player, BlueprintBundle bundle);

    default CompletableFuture<PreviewResult> startPreviewDetailed(Player player, BlueprintBundle bundle) {
        return startPreview(player, bundle)
                .thenApply(ok -> Boolean.TRUE.equals(ok) ? PreviewResult.STARTED : PreviewResult.DISABLED);
    }

    boolean stopPreview(Player player);

    boolean isPreviewing(UUID playerId);
}
