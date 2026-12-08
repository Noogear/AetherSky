package com.aether.sky.core.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.NamespacedMetaStore;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;

import java.sql.SQLException;
import java.util.List;

/**
 * Declarative v2 baseline AetherSky Core schema executed under namespace {@code "core"}.
 */
final class SkySchemaMigrations {

    static final String CORE_NAMESPACE = "core";
    static final int CURRENT_VERSION = 1;

    private SkySchemaMigrations() {
    }

    static int migrate(AetherDatabase database, NamespacedMetaStore playerMetaStore) throws SQLException {
        return SchemaMigrator.migrate(database, CORE_NAMESPACE, List.of(
                SchemaMigration.of(CURRENT_VERSION, tx -> {
                    tx.ensureTables(SkyTables.ALL);
                    playerMetaStore.ensureTable(tx);
                })
        ));
    }
}
