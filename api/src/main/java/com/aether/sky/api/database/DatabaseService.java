package com.aether.sky.api.database;

import com.aether.database.AetherDatabase;
import com.aether.database.IsolationLevel;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
import com.aether.database.SqlReadWork;
import com.aether.database.SqlWriteConsumer;
import com.aether.database.SqlWriteWork;
import com.aether.database.TableMeta;
import com.aether.database.TableRepo;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Scoped access to the shared Sky database and addon schema namespaces. */
public interface DatabaseService {
    AetherDatabase engine();
    default SqlDialect dialect() { return engine().dialect(); }
    default boolean isSqlite() { return dialect() == SqlDialect.SQLITE; }
    default String tablePrefix() { return engine().tablePrefix(); }
    default <R extends Record, ID> TableRepo<R, ID> repo(TableMeta<R, ID> table) { return engine().repo(table); }
    default <T> T read(SqlReadWork<T> work) throws SQLException { return engine().read(work); }
    default <T> T write(SqlWriteWork<T> work) throws SQLException { return engine().write(work); }
    default void writeVoid(SqlWriteConsumer work) throws SQLException { engine().writeVoid(work); }
    default <T> T transaction(SqlWriteWork<T> work) throws SQLException { return engine().transaction(work); }
    default <T> T transaction(IsolationLevel isolation, SqlWriteWork<T> work) throws SQLException {
        return engine().transaction(isolation, work);
    }
    default <T> CompletableFuture<T> readAsync(SqlReadWork<T> work) { return engine().readAsync(work); }
    default <T> CompletableFuture<T> writeAsync(SqlWriteWork<T> work) { return engine().writeAsync(work); }
    default CompletableFuture<Void> writeVoidAsync(SqlWriteConsumer work) { return engine().writeVoidAsync(work); }
    default <T> CompletableFuture<T> writeGroupedAsync(SqlWriteWork<T> work) { return engine().writeGroupedAsync(work); }
    default CompletableFuture<Void> writeGroupedVoidAsync(SqlWriteConsumer work) { return engine().writeGroupedVoidAsync(work); }
    default CompletableFuture<Void> flushGroupedAsync() { return engine().flushGroupedAsync(); }
    default <T> CompletableFuture<T> transactionAsync(SqlWriteWork<T> work) { return engine().transactionAsync(work); }
    default <T> CompletableFuture<T> transactionAsync(IsolationLevel isolation, SqlWriteWork<T> work) {
        return engine().transactionAsync(isolation, work);
    }
    default int migrate(String namespace, List<SchemaMigration> migrations) throws SQLException {
        return SchemaMigrator.migrate(engine(), namespace, migrations);
    }
}
