package com.aether.sky.api.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;

/**
 * Async database access exposed to addons that need custom tables alongside AetherSky's pool.
 */
public interface DatabaseService {

    @FunctionalInterface
    interface SqlFunction<C, R> {
        R apply(C connection) throws SQLException;
    }

    @FunctionalInterface
    interface SqlConsumer<C> {
        void accept(C connection) throws SQLException;
    }

    boolean isSqlite();

    String tablePrefix();

    Connection getConnection() throws SQLException;

    <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action);

    CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action);
}
