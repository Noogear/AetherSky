package com.aether.sky.core.storage;

import com.aether.config.core.AetherDataLayout;
import com.aether.database.DatabaseBackupHelper;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.permission.TriStateBitSet;
import com.aether.sky.core.storage.SkyTables.*;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Strongly-typed JSON snapshot exporter &amp; importer across all persisted AetherSky SQL tables.
 */
public final class DatabaseBackupService {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .registerTypeAdapter(Instant.class, new InstantAdapter())
            .registerTypeAdapter(byte[].class, new Base64BytesAdapter())
            .registerTypeAdapter(TriStateBitSet.class, new TriStateBitSetAdapter())
            .create();

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    public record Snapshot(
            int schemaVersion,
            long exportedAt,
            List<IslandRow> islands,
            List<IslandRoleRow> roles,
            List<IslandMemberRow> members,
            List<IslandBanRow> bans,
            List<IslandCoopRow> coops,
            List<IslandMetaRow> meta,
            List<PlayerRow> players,
            Map<String, Map<String, String>> playerMeta,
            List<SystemMetaRow> systemMeta,
            List<GridStateRow> gridState,
            List<RecycledSlotRow> recycledSlots
    ) {}

    private final HikariStorageEngine storage;
    private final Path backupsDir;

    public DatabaseBackupService(HikariStorageEngine storage, Path dataDir) {
        this.storage = storage;
        this.backupsDir = AetherDataLayout.of(dataDir).backupsDir();
    }

    public Path backupsDir() {
        return backupsDir;
    }

    public CompletableFuture<Path> exportAutoBackup(int retention) {
        String name = "auto-" + FILE_TS.format(Instant.now());
        return exportSnapshot(name).thenApply(path -> {
            if (retention > 0) {
                pruneAutoBackups(retention);
            }
            return path;
        });
    }

    public int pruneAutoBackups(int retention) {
        if (retention <= 0 || !Files.isDirectory(backupsDir)) {
            return 0;
        }
        try (var stream = Files.list(backupsDir)) {
            List<Path> autoFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.startsWith("auto-") && fn.endsWith(".json");
                    })
                    .sorted((a, b) -> {
                        try {
                            return Files.getLastModifiedTime(b).compareTo(Files.getLastModifiedTime(a));
                        } catch (IOException ex) {
                            return b.getFileName().toString().compareTo(a.getFileName().toString());
                        }
                    })
                    .toList();
            int deleted = 0;
            for (int i = retention; i < autoFiles.size(); i++) {
                try {
                    if (Files.deleteIfExists(autoFiles.get(i))) {
                        deleted++;
                    }
                } catch (IOException ignored) {
                }
            }
            return deleted;
        } catch (IOException ignored) {
            return 0;
        }
    }

    public CompletableFuture<Path> exportSnapshot(String optionalName) {
        String name = DatabaseBackupHelper.resolveBackupFileName("aethersky", optionalName, ".json");
        Path target = backupsDir.resolve(name);

        return storage.readAsync(session -> {
            Snapshot snap = new Snapshot(
                    SkySchemaMigrations.CURRENT_VERSION,
                    System.currentTimeMillis(),
                    session.repo(IslandRowTable.INSTANCE).findAll(),
                    session.repo(IslandRoleRowTable.INSTANCE).findAll(),
                    session.repo(IslandMemberRowTable.INSTANCE).findAll(),
                    session.repo(IslandBanRowTable.INSTANCE).findAll(),
                    session.repo(IslandCoopRowTable.INSTANCE).findAll(),
                    session.repo(IslandMetaRowTable.INSTANCE).findAll(),
                    session.repo(PlayerRowTable.INSTANCE).findAll(),
                    storage.playerMetaStore().loadAll(),
                    session.repo(SystemMetaRowTable.INSTANCE).findAll(),
                    session.repo(GridStateRowTable.INSTANCE).findAll(),
                    session.repo(RecycledSlotRowTable.INSTANCE).findAll()
            );
            try {
                Files.createDirectories(target.getParent());
                Files.writeString(target, GSON.toJson(snap), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to write backup snapshot " + target, ex);
            }
            return target;
        });
    }

    public CompletableFuture<Integer> importSnapshot(String fileName) {
        String clean = fileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!clean.endsWith(".json")) {
            clean = clean + ".json";
        }
        Path source = backupsDir.resolve(clean);
        if (!Files.exists(source)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("BACKUP_NOT_FOUND:" + clean));
        }

        return storage.transactionAsync(tx -> {
            Snapshot snap;
            try {
                snap = GSON.fromJson(Files.readString(source, StandardCharsets.UTF_8), Snapshot.class);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to read backup snapshot " + source, ex);
            }
            if (snap == null || snap.islands() == null || snap.gridState() == null || snap.recycledSlots() == null) {
                throw new IllegalStateException("Invalid backup snapshot JSON");
            }

            int importedIslands = 0;
            for (IslandRow row : snap.islands()) {
                if (row == null || row.id() == null) {
                    continue;
                }
                GridMath.validateIslandGeometry(row.gridX(), row.gridZ(), row.centerX(), row.centerZ(),
                        row.spacingChunks(), row.sizeChunks(), row.maxSizeChunks());
                HikariStorageEngine.deleteIslandChildren(tx, row.id());
                tx.repo(IslandRowTable.INSTANCE).deleteById(row.id());
                tx.repo(IslandRowTable.INSTANCE).insert(row);
                importedIslands++;
            }
            if (snap.roles() != null && !snap.roles().isEmpty()) {
                tx.repo(IslandRoleRowTable.INSTANCE).upsertBatch(snap.roles());
            }
            if (snap.members() != null && !snap.members().isEmpty()) {
                tx.repo(IslandMemberRowTable.INSTANCE).upsertBatch(snap.members());
            }
            if (snap.bans() != null && !snap.bans().isEmpty()) {
                tx.repo(IslandBanRowTable.INSTANCE).insertIgnoreBatch(snap.bans());
            }
            if (snap.coops() != null && !snap.coops().isEmpty()) {
                tx.repo(IslandCoopRowTable.INSTANCE).upsertBatch(snap.coops());
            }
            if (snap.meta() != null && !snap.meta().isEmpty()) {
                tx.repo(IslandMetaRowTable.INSTANCE).upsertBatch(snap.meta());
            }
            if (snap.players() != null && !snap.players().isEmpty()) {
                tx.repo(PlayerRowTable.INSTANCE).upsertBatch(snap.players());
            }
            if (snap.playerMeta() != null && !snap.playerMeta().isEmpty()) {
                snap.playerMeta().forEach((owner, map) -> {
                    if (owner != null && map != null) {
                        map.forEach((k, v) -> {
                            if (k != null && v != null) {
                                storage.playerMetaStore().queuePut(owner, k, v);
                            }
                        });
                    }
                });
                storage.playerMetaStore().flushSync();
            }
            if (snap.systemMeta() != null && !snap.systemMeta().isEmpty()) {
                tx.repo(SystemMetaRowTable.INSTANCE).upsertBatch(snap.systemMeta());
            }
            for (GridStateRow row : snap.gridState()) {
                HikariStorageEngine.advanceGridNextIndex(tx, row.gameMode(), row.nextSpiralIndex());
            }
            for (RecycledSlotRow row : snap.recycledSlots()) {
                boolean overlaps = tx.select(IslandRowTable.INSTANCE)
                        .where(IslandRowTable.GAME_MODE.eq(row.gameMode())
                                .and(IslandRowTable.SPIRAL_INDEX.eq(row.spiralIndex())))
                        .exists();
                if (overlaps) {
                    throw new IllegalStateException("Backup recycled slot overlaps an island: "
                            + row.gameMode() + "/" + row.spiralIndex());
                }
                tx.repo(RecycledSlotRowTable.INSTANCE).upsert(row);
            }
            return importedIslands;
        });
    }

    private static final class InstantAdapter extends TypeAdapter<Instant> {
        @Override public void write(JsonWriter out, Instant value) throws IOException {
            if (value == null) out.nullValue();
            else out.value(value.toEpochMilli());
        }
        @Override public Instant read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) { in.nextNull(); return null; }
            return Instant.ofEpochMilli(in.nextLong());
        }
    }

    private static final class Base64BytesAdapter extends TypeAdapter<byte[]> {
        @Override public void write(JsonWriter out, byte[] value) throws IOException {
            if (value == null) out.nullValue();
            else out.value(Base64.getEncoder().encodeToString(value));
        }
        @Override public byte[] read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) { in.nextNull(); return new byte[0]; }
            String s = in.nextString();
            return s.isEmpty() ? new byte[0] : Base64.getDecoder().decode(s);
        }
    }

    private static final class TriStateBitSetAdapter extends TypeAdapter<TriStateBitSet> {
        @Override public void write(JsonWriter out, TriStateBitSet value) throws IOException {
            if (value == null) out.nullValue();
            else out.value(Base64.getEncoder().encodeToString(value.toBytes()));
        }
        @Override public TriStateBitSet read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) { in.nextNull(); return TriStateBitSet.EMPTY; }
            String s = in.nextString();
            return s.isEmpty() ? TriStateBitSet.EMPTY : TriStateBitSet.fromBytes(Base64.getDecoder().decode(s));
        }
    }
}
