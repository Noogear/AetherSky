package com.aether.sky.api.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Async database access and isolated per-addon schema migration exposed to addons sharing AetherSky's pool.
 */
public interface DatabaseService {

    enum SqlDialectKind {
        SQLITE,
        MYSQL,
        MARIADB,
        POSTGRESQL
    }

    interface SchemaMigrationStep {
        int version();

        void apply(Connection connection, SqlDialectKind dialect, String tablePrefix) throws SQLException;
    }

    @FunctionalInterface
    interface SqlFunction<C, R> {
        R apply(C connection) throws SQLException;
    }

    @FunctionalInterface
    interface SqlConsumer<C> {
        void accept(C connection) throws SQLException;
    }

    boolean isSqlite();

    default SqlDialectKind dialectKind() {
        return isSqlite() ? SqlDialectKind.SQLITE : SqlDialectKind.MYSQL;
    }

    String tablePrefix();

    Connection getConnection() throws SQLException;

    <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action);

    CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action);

    /**
     * Runs ordered versioned DDL migrations isolated under {@code namespace} (e.g. an addon id)
     * inside a transaction, returning the resulting schema version for that namespace.
     */
    default int migrate(String namespace, List<SchemaMigrationStep> migrations) throws SQLException {
        throw new UnsupportedOperationException("Namespaced schema migration not implemented.");
    }

    default CompletableFuture<Integer> migrateAsync(String namespace, List<SchemaMigrationStep> migrations) {
        return queryAsync(ignored -> migrate(namespace, migrations));
    }
}
