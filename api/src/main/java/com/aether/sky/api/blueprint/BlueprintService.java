package com.aether.sky.api.blueprint;

import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Central blueprint bundle registry, schematic file manager, custom parser SPI, and ghost-block preview service.
 */
public interface BlueprintService {

    BlueprintService NOOP = new BlueprintService() {
        @Override
        public Collection<BlueprintBundle> listBundles(String gameModeId) {
            return List.of();
        }

        @Override
        public Optional<BlueprintBundle> getBundle(String gameModeId, String bundleId) {
            return Optional.empty();
        }

        @Override
        public void registerBundle(String gameModeId, BlueprintBundle bundle) {
        }

        @Override
        public void unregisterBundle(String gameModeId, String bundleId) {
        }

        @Override
        public CompletableFuture<Integer> reloadBundles() {
            return CompletableFuture.completedFuture(0);
        }

        @Override
        public List<Path> listSchematicFiles(@Nullable String gameModeId) {
            return List.of();
        }

        @Override
        public Optional<Path> resolveSchematicFile(@Nullable String gameModeId, String nameOrFile) {
            return Optional.empty();
        }

        @Override
        public boolean deleteSchematicFile(@Nullable String gameModeId, String name) {
            return false;
        }

        @Override
        public boolean renameSchematicFile(@Nullable String gameModeId, String oldName, String newName) {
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
        public CompletableFuture<Boolean> startPreview(Player player, GameModeAddon gameMode, BlueprintBundle bundle) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<PreviewResult> startPreviewDetailed(Player player, GameModeAddon gameMode, BlueprintBundle bundle) {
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

    Collection<BlueprintBundle> listBundles(String gameModeId);

    Optional<BlueprintBundle> getBundle(String gameModeId, String bundleId);

    void registerBundle(String gameModeId, BlueprintBundle bundle);

    void unregisterBundle(String gameModeId, String bundleId);

    CompletableFuture<Integer> reloadBundles();

    List<Path> listSchematicFiles(@Nullable String gameModeId);

    Optional<Path> resolveSchematicFile(@Nullable String gameModeId, String nameOrFile);

    boolean deleteSchematicFile(@Nullable String gameModeId, String name);

    boolean renameSchematicFile(@Nullable String gameModeId, String oldName, String newName);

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

    CompletableFuture<Boolean> startPreview(Player player, GameModeAddon gameMode, BlueprintBundle bundle);

    default CompletableFuture<PreviewResult> startPreviewDetailed(Player player, GameModeAddon gameMode, BlueprintBundle bundle) {
        return startPreview(player, gameMode, bundle)
                .thenApply(ok -> Boolean.TRUE.equals(ok) ? PreviewResult.STARTED : PreviewResult.DISABLED);
    }

    boolean stopPreview(Player player);

    boolean isPreviewing(UUID playerId);
}
