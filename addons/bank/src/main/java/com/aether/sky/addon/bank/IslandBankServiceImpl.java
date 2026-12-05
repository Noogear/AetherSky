package com.aether.sky.addon.bank;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService;
import org.jetbrains.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class IslandBankServiceImpl implements IslandBankService, AutoCloseable {
    public static final org.bukkit.NamespacedKey SYNC = BankFlags.key("balance");

    private record Entry(UUID actor, long delta, long balance, TxSource source, String plugin,
                         String note, long time, long window, int count) {
        boolean mergesWith(Entry next) {
            return window >= 0 && window == next.window && source == next.source
                    && delta <= Long.MAX_VALUE - next.delta && count <= Integer.MAX_VALUE - next.count
                    && java.util.Objects.equals(actor, next.actor) && plugin.equals(next.plugin);
        }

        Entry merge(Entry next) {
            return new Entry(actor, delta + next.delta, next.balance, source, plugin, "",
                    next.time, window, count + next.count);
        }
    }

    private record SqlChange(BankTxResult result, State state) {}
    private record Settlement(java.util.function.Predicate<BankTxResult> apply, boolean withdrawUpTo) {
        private Settlement(java.util.function.Predicate<BankTxResult> apply) {
            this(apply, false);
        }
    }
    private record LedgerKey(UUID actor, TxSource source, String plugin, long window) {}

    private record Journal(Entry entry, Journal before) {}
    private record State(long balance, long deposited, long withdrawn, Journal journal, boolean closed, boolean reserved) {}
    private record Ranking(List<TopBankEntry> top, Map<UUID, Integer> ranks) {}

    private final AetherSkyProvider api;
    private final DatabaseService db;
    private final Supplier<BankConfig> config;
    private final boolean distributed;
    private final String accountsTable;
    private final String ledgerTable;
    private final String pendingTable;
    private final ConcurrentHashMap<UUID, AtomicReference<State>> accounts = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Map<UUID, State> retry = new HashMap<>();
    private volatile Ranking ranking = new Ranking(List.of(), Map.of());
    private volatile boolean open = true;

    public IslandBankServiceImpl(AetherSkyProvider api, Supplier<BankConfig> config) throws SQLException {
        this.api = api;
        this.db = api.database();
        this.config = config;
        this.distributed = api.syncBus().isDistributed();
        this.accountsTable = db.tablePrefix() + "island_banks";
        this.ledgerTable = db.tablePrefix() + "island_bank_ledger";
        this.pendingTable = db.tablePrefix() + "island_bank_pending";
        db.migrate("as_bank", List.of(new DatabaseService.SchemaMigrationStep() {
            @Override public int version() { return 1; }

            @Override public void apply(Connection c, DatabaseService.SqlDialectKind dialect, String prefix) throws SQLException {
                String id = switch (dialect) {
                    case SQLITE -> "INTEGER PRIMARY KEY";
                    case POSTGRESQL -> "BIGSERIAL PRIMARY KEY";
                    case MYSQL, MARIADB -> "BIGINT AUTO_INCREMENT PRIMARY KEY";
                };
                try (var statement = c.createStatement()) {
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + accountsTable + """
                            (island_id VARCHAR(36) PRIMARY KEY, balance_scaled BIGINT NOT NULL,
                             total_deposited BIGINT NOT NULL, total_withdrawn BIGINT NOT NULL,
                             last_interest_ms BIGINT NOT NULL DEFAULT 0, upkeep_debt BIGINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL)
                            """);
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + ledgerTable + " (id " + id + """
                            , island_id VARCHAR(36) NOT NULL, actor_id VARCHAR(36),
                            delta_scaled BIGINT NOT NULL, balance_after BIGINT NOT NULL, source VARCHAR(32) NOT NULL,
                            plugin_tag VARCHAR(48) NOT NULL, note VARCHAR(160) NOT NULL, created_at BIGINT NOT NULL,\n                            tx_key VARCHAR(36) UNIQUE)
                            """);
                    String index = "idx_" + prefix + "bank_ledger_island_time";
                    try (var indexes = c.getMetaData().getIndexInfo(c.getCatalog(), null, ledgerTable, false, false)) {
                        while (indexes.next()) {
                            if (index.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) return;
                        }
                    }
                    statement.executeUpdate("CREATE INDEX " + index + " ON " + ledgerTable + " (island_id, id)");
                }
            }
        }, new DatabaseService.SchemaMigrationStep() {
            @Override public int version() { return 2; }

            @Override public void apply(Connection c, DatabaseService.SqlDialectKind dialect, String prefix) throws SQLException {
                try (var statement = c.createStatement()) {
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + pendingTable + """
                            (tx_key VARCHAR(36) PRIMARY KEY, island_id VARCHAR(36) NOT NULL,
                             amount BIGINT NOT NULL, delta BIGINT NOT NULL, actor_id VARCHAR(36), created_at BIGINT NOT NULL)
                            """);
                    String index = "idx_" + prefix + "bank_pending_island";
                    try (var indexes = c.getMetaData().getIndexInfo(c.getCatalog(), null, pendingTable, false, false)) {
                        while (indexes.next()) {
                            if (index.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) return;
                        }
                    }
                    statement.executeUpdate("CREATE INDEX " + index + " ON " + pendingTable + " (island_id)");
                }
            }
        }));
        try (var c = db.getConnection(); var statement = c.createStatement();
             var rows = statement.executeQuery("SELECT island_id, balance_scaled, total_deposited, total_withdrawn FROM " + accountsTable)) {
            while (rows.next()) {
                accounts.put(UUID.fromString(rows.getString(1)), new AtomicReference<>(
                        new State(rows.getLong(2), rows.getLong(3), rows.getLong(4), null, false, false)));
            }
        }
    }

    @Override public boolean isAvailable() { return open && config.get().enabled(); }

    @Override public long cachedBalanceScaled(UUID islandId) {
        var account = accounts.get(islandId);
        return account == null ? 0 : account.get().balance();
    }

    @Override public long transactionBalanceScaled(UUID id) {
        if (!distributed) return cachedBalanceScaled(id);
        try (Connection c = db.getConnection()) {
            return readAccount(c, id, false).balance();
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not read bank balance " + id, ex);
        }
    }

    @Override public long capacityScaled(Island island) {
        var owner = org.bukkit.Bukkit.getPlayer(island.owner());
        long fallback = config.get().capacity();
        int quota = api.quotas().resolveQuota(owner, island, "bank_cap", -1);
        return quota < 0 ? fallback : quota == 0 ? Long.MAX_VALUE : quota * MoneyMath.SCALE;
    }

    @Override public BankTxResult depositAtomic(UUID id, @Nullable UUID actor, long amount, TxSource source,
                                                String plugin, String note, long cap) {
        if (amount < 0 || cap < 0) throw new IllegalArgumentException("Negative deposit or capacity");
        return change(id, actor, amount, cap, source, plugin, note);
    }

    @Override public BankTxResult withdrawAtomic(UUID id, @Nullable UUID actor, long amount, TxSource source,
                                                 String plugin, String note) {
        if (amount < 0) throw new IllegalArgumentException("Negative withdrawal");
        return change(id, actor, -amount, Long.MAX_VALUE, source, plugin, note);
    }

    public BankTxResult setBalance(UUID id, UUID actor, long balance) {
        if (balance < 0) throw new IllegalArgumentException("Negative balance");
        return change(id, actor, balance, Long.MAX_VALUE, TxSource.ADMIN_ADJUST, "AetherSky", "set", null, true, true);
    }

    public BankTxResult withdrawSplit(UUID id, UUID actor, long amount, TxSource source, String plugin,
                                      java.util.function.Predicate<BankTxResult> accept) {
        if (amount < 0) throw new IllegalArgumentException("Negative withdrawal");
        return change(id, actor, -amount, Long.MAX_VALUE, source, plugin, "", new Settlement(accept), false, false);
    }

    public BankTxResult withdrawUpToSplit(UUID id, UUID actor, long maximum, TxSource source, String plugin,
                                          java.util.function.Predicate<BankTxResult> accept) {
        if (maximum < 0) throw new IllegalArgumentException("Negative withdrawal");
        return change(id, actor, -maximum, Long.MAX_VALUE, source, plugin, "",
                new Settlement(accept, true), false, false);
    }

    private BankTxResult change(UUID id, UUID actor, long delta, long cap, TxSource source, String plugin, String note) {
        return change(id, actor, delta, cap, source, plugin, note, null, false, false);
    }

    public BankTxResult depositExact(UUID id, UUID actor, long amount, long cap, TxSource source, String plugin) {
        if (amount < 0 || cap < 0) throw new IllegalArgumentException("Negative deposit or capacity");
        return change(id, actor, amount, cap, source, plugin, "", null, false, true);
    }

    public BankTxResult depositSplit(UUID id, UUID actor, long amount, long cap, TxSource source, String plugin,
                                     java.util.function.Predicate<BankTxResult> accept) {
        if (amount < 0 || cap < 0) throw new IllegalArgumentException("Negative deposit or capacity");
        return change(id, actor, amount, cap, source, plugin, "", new Settlement(accept), false, false);
    }

    private BankTxResult change(UUID id, UUID actor, long delta, long cap, TxSource source, String plugin, String note,
                                Settlement settlement, boolean absolute, boolean exact) {
        boolean compensation = source == TxSource.REFUND || source == TxSource.ISLAND_DELETE_LIQUIDATE;
        if ((!isAvailable() && !(open && compensation))
                || !compensation && api.spatial().getIslandById(id).isEmpty()) {
            return new BankTxResult(false, 0, cachedBalanceScaled(id), Math.max(delta, 0), "economy-unavailable");
        }
        var account = accounts.computeIfAbsent(id, key -> new AtomicReference<>(new State(0, 0, 0, null, false, false)));
        if (distributed) return changeSql(account, id, actor, delta, cap, source, plugin, note, settlement, absolute, exact);
        if (settlement != null || compensation) {
            synchronized (account) {
                return changeLocal(account, id, actor, delta, cap, source, plugin, note, settlement, absolute, exact);
            }
        }
        return changeLocal(account, id, actor, delta, cap, source, plugin, note, null, absolute, exact);
    }

    private BankTxResult changeLocal(AtomicReference<State> account, UUID id, UUID actor, long delta, long cap,
                                     TxSource source, String plugin, String note,
                                     Settlement settlement, boolean absolute, boolean exact) {
        while (open) {
            State before = account.get();
            if (before.closed()) break;
            if (before.reserved()) {
                if (Thread.holdsLock(account)) {
                    return new BankTxResult(false, 0, before.balance(), Math.max(delta, 0), "bank-busy");
                }
                synchronized (account) {
                    // The reservation owner clears the provisional state before releasing this monitor.
                }
                continue;
            }
            BankTxResult result = apply(before.balance(), calculateDelta(before, delta, absolute, settlement), cap);
            if (!result.success()) return result;
            if (exact && result.overflowScaled() != 0) return rejectedDeposit(before, result);
            if (settlement != null) {
                State reserved = new State(before.balance(), before.deposited(), before.withdrawn(), before.journal(), false, true);
                if (!account.compareAndSet(before, reserved)) continue;
                try {
                    if (!settlement.apply().test(result)) return rejectedSettlement(before, result, settlement);
                    if (result.deltaScaled() != 0) {
                        Entry entry = entry(actor, source, plugin, note, result, true);
                        account.set(changed(before, result, append(before.journal(), entry)));
                        dirty.add(id);
                    }
                    return result;
                } finally {
                    account.compareAndSet(reserved, before);
                }
            }
            if (result.deltaScaled() == 0) return result;
            Entry entry = entry(actor, source, plugin, note, result, true);
            State after = changed(before, result, append(before.journal(), entry));
            if (account.compareAndSet(before, after)) {
                dirty.add(id);
                return result;
            }
        }
        return new BankTxResult(false, 0, cachedBalanceScaled(id), Math.max(delta, 0), "economy-unavailable");
    }

    private static Journal append(Journal journal, Entry entry) {
        return journal != null && journal.entry().mergesWith(entry)
                ? new Journal(journal.entry().merge(entry), journal.before()) : new Journal(entry, journal);
    }

    private static long calculateDelta(State state, long delta, boolean absolute, Settlement settlement) {
        if (settlement != null && settlement.withdrawUpTo()) return Math.max(delta, -state.balance());
        return absolute ? delta - state.balance() : delta;
    }

    private static BankTxResult rejectedSettlement(State state, BankTxResult result, Settlement settlement) {
        return settlement.withdrawUpTo()
                ? new BankTxResult(false, 0, state.balance(), 0, "wallet-withdrawal-failed")
                : rejectedDeposit(state, result);
    }

    private static BankTxResult rejectedDeposit(State state, BankTxResult result) {
        return new BankTxResult(false, 0, state.balance(), result.overflowScaled(),
                result.deltaScaled() < 0 ? "wallet-deposit-failed"
                        : result.overflowScaled() > 0 ? "bank-cap-reached" : "wallet-transfer-failed");
    }

    private static BankTxResult apply(long balance, long delta, long cap) {
        if (delta < 0 && balance < -delta) {
            return new BankTxResult(false, 0, balance, 0, "insufficient-funds");
        }
        long accepted = delta < 0 ? delta : Math.min(delta, Math.max(0, cap - balance));
        long overflow = delta >= 0 ? delta - accepted : 0;
        return new BankTxResult(true, accepted, balance + accepted, overflow, null);
    }

    private static State changed(State state, BankTxResult result, Journal journal) {
        long delta = result.deltaScaled();
        return new State(result.newBalanceScaled(), MoneyMath.addClamped(state.deposited(), Math.max(0, delta)),
                MoneyMath.addClamped(state.withdrawn(), Math.max(0, -delta)), journal, false, false);
    }

    private Entry entry(UUID actor, TxSource source, String plugin, String note, BankTxResult result, boolean coalesce) {
        long now = System.currentTimeMillis();
        long window = config.get().coalesceMillis();
        boolean automatic = source == TxSource.VAULT_PROXY_INCOME || source == TxSource.ECOSYSTEM_DIRECT;
        long bucketEnd = coalesce && window > 0 && automatic && result.deltaScaled() <= config.get().coalesceAmount()
                ? (now / window + 1) * window : -1;
        return new Entry(actor, result.deltaScaled(), result.newBalanceScaled(), source, limited(plugin, 48),
                limited(note, 160), now, bucketEnd, 1);
    }

    private static String limited(String value, int max) {
        return value == null ? "" : value.substring(0, value.offsetByCodePoints(0, Math.min(max, value.codePointCount(0, value.length()))));
    }

    private BankTxResult changeSql(AtomicReference<State> account, UUID id, UUID actor, long delta, long cap,
                                  TxSource source, String plugin, String note, Settlement settlement,
                                  boolean absolute, boolean exact) {
        String key = UUID.randomUUID().toString();
        SqlChange prepared;
        synchronized (account) {
            if (!open) return new BankTxResult(false, 0, account.get().balance(), Math.max(delta, 0), "economy-unavailable");
            try {
                prepared = prepareSql(id, actor, delta, cap, source, plugin, note, settlement, absolute, exact, key);
                account.set(prepared.state());
            } catch (SQLException ex) {
                return sqlFailure(id, actor, key, delta, account.get().balance(), ex);
            }
        }
        var result = prepared.result();
        if (!result.success()) return result;
        if (settlement == null) {
            if (result.deltaScaled() != 0) api.syncBus().publishCustom(SYNC, id, null, null);
            return result;
        }

        // Only the short prepare and finish phases touch SQL. Wallet calls can re-enter the bank.
        boolean accepted;
        try {
            accepted = settlement.apply().test(result);
        } catch (RuntimeException ex) {
            api.plugin().getLogger().log(java.util.logging.Level.SEVERE,
                    "Bank settlement interrupted: island=" + id + ", transaction=" + key
                            + ", delta=" + result.deltaScaled() + ", actor=" + actor, ex);
            return new BankTxResult(false, 0, account.get().balance(), 0, "settlement-unknown");
        }
        if (result.deltaScaled() == 0) {
            return accepted ? result : rejectedSettlement(prepared.state(), result, settlement);
        }
        synchronized (account) {
            try {
                State settled = finishSql(id, actor, result.deltaScaled(), source, plugin, key, accepted);
                account.set(settled);
                api.syncBus().publishCustom(SYNC, id, null, null);
                return accepted ? new BankTxResult(true, result.deltaScaled(), settled.balance(), result.overflowScaled(), null)
                        : rejectedSettlement(settled, result, settlement);
            } catch (SQLException ex) {
                return sqlFailure(id, actor, key, result.deltaScaled(), account.get().balance(), ex);
            }
        }
    }

    private SqlChange prepareSql(UUID id, UUID actor, long delta, long cap, TxSource source, String plugin,
                                 String note, Settlement settlement, boolean absolute, boolean exact, String key) throws SQLException {
        SqlChange prepared = null;
        boolean committing = false;
        try (var c = db.getConnection()) {
            c.setAutoCommit(false);
            ensureAccount(c, id);
            State before = readAccount(c, id, true);
            long held = heldAmount(c, id);
            var result = apply(before.balance(), calculateDelta(before, delta, absolute, settlement), Math.max(0, cap - held));
            if (!result.success() || result.deltaScaled() == 0 || exact && result.overflowScaled() != 0) {
                c.rollback();
                return new SqlChange(exact && result.overflowScaled() != 0 ? rejectedDeposit(before, result) : result, before);
            }
            if (settlement != null) {
                try (var ps = c.prepareStatement("INSERT INTO " + pendingTable
                        + " (tx_key, island_id, amount, delta, actor_id, created_at) VALUES (?,?,?,?,?,?)")) {
                    ps.setString(1, key);
                    ps.setString(2, id.toString());
                    ps.setLong(3, Math.abs(result.deltaScaled()));
                    ps.setLong(4, result.deltaScaled());
                    ps.setString(5, actor == null ? null : actor.toString());
                    ps.setLong(6, System.currentTimeMillis());
                    ps.executeUpdate();
                }
            }
            // Incoming funds stay invisible until the wallet succeeds. Outgoing funds are debited now
            // and their former headroom is retained so a refund can always fit.
            State after = settlement != null && result.deltaScaled() > 0 ? before
                    : writeSqlChange(c, id, actor, before, result, source, plugin, note, key);
            prepared = new SqlChange(result, after);
            committing = true;
            c.commit();
            return prepared;
        } catch (SQLException ex) {
            if (committing && existsSqlKey(settlement != null ? pendingTable : ledgerTable, key)) return prepared;
            throw ex;
        }
    }

    private State finishSql(UUID id, UUID actor, long delta, TxSource source, String plugin, String key,
                            boolean accepted) throws SQLException {
        State settled = null;
        try (var c = db.getConnection()) {
            c.setAutoCommit(false);
            if (db.isSqlite()) ensureAccount(c, id);
            State before = readAccount(c, id, true);
            try (var delete = c.prepareStatement("DELETE FROM " + pendingTable + " WHERE tx_key=?")) {
                delete.setString(1, key);
                if (delete.executeUpdate() == 0) {
                    c.rollback();
                    return before;
                }
            }
            settled = before;
            if (accepted && delta > 0 || !accepted && delta < 0) {
                var credit = apply(before.balance(), Math.abs(delta), Long.MAX_VALUE);
                if (credit.overflowScaled() != 0) throw new SQLException("Reserved bank headroom was consumed");
                settled = writeSqlChange(c, id, actor, before, credit, accepted ? source : TxSource.REFUND, plugin,
                        accepted ? "" : "wallet-rollback:" + key, accepted ? key : UUID.randomUUID().toString());
            }
            c.commit();
            return settled;
        } catch (SQLException ex) {
            if (settled != null && !existsSqlKey(pendingTable, key)) return settled;
            throw ex;
        }
    }

    private State writeSqlChange(Connection c, UUID id, UUID actor, State before, BankTxResult result,
                                 TxSource source, String plugin, String note, String key) throws SQLException {
        State after = changed(before, result, null);
        try (var update = c.prepareStatement(updateSql()); var ledger = c.prepareStatement(ledgerSql())) {
            bindAccount(update, id, after);
            update.executeUpdate();
            bindEntry(ledger, id, entry(actor, source, plugin, note, result, false));
            ledger.setString(9, key);
            ledger.executeUpdate();
        }
        return after;
    }

    private long heldAmount(Connection c, UUID id) throws SQLException {
        try (var ps = c.prepareStatement("SELECT COALESCE(SUM(amount), 0) FROM " + pendingTable + " WHERE island_id=?")) {
            ps.setString(1, id.toString());
            try (var row = ps.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }

    private boolean existsSqlKey(String table, String key) throws SQLException {
        try (var c = db.getConnection(); var ps = c.prepareStatement("SELECT tx_key FROM " + table + " WHERE tx_key=?")) {
            ps.setString(1, key);
            try (var rows = ps.executeQuery()) {
                return rows.next();
            }
        }
    }

    private BankTxResult sqlFailure(UUID id, UUID actor, String key, long delta, long balance, SQLException ex) {
        api.plugin().getLogger().log(java.util.logging.Level.SEVERE,
                "Bank settlement needs reconciliation: island=" + id + ", transaction=" + key
                        + ", delta=" + delta + ", actor=" + actor, ex);
        return new BankTxResult(false, 0, balance, 0, "settlement-unknown");
    }

    private void ensureAccount(Connection c, UUID id) throws SQLException {
        String base = " INTO " + accountsTable
                + " (island_id, balance_scaled, total_deposited, total_withdrawn, updated_at) VALUES (?, 0, 0, 0, 0)";
        String sql = switch (db.dialectKind()) {
            case SQLITE, POSTGRESQL -> "INSERT" + base + " ON CONFLICT(island_id) DO NOTHING";
            case MYSQL, MARIADB -> "INSERT" + base + " ON DUPLICATE KEY UPDATE island_id = island_id";
        };
        try (var ps = c.prepareStatement(sql)) {
            ps.setString(1, id.toString());
            ps.executeUpdate();
        }
    }

    private State readAccount(Connection c, UUID id, boolean lock) throws SQLException {
        try (var select = c.prepareStatement("SELECT balance_scaled, total_deposited, total_withdrawn FROM "
                + accountsTable + " WHERE island_id = ?" + (lock && !db.isSqlite() ? " FOR UPDATE" : ""))) {
            select.setString(1, id.toString());
            try (var row = select.executeQuery()) {
                return row.next() ? new State(row.getLong(1), row.getLong(2), row.getLong(3), null, false, false)
                        : new State(0, 0, 0, null, false, false);
            }
        }
    }

    public void invalidate(UUID id) {
        if (!distributed || id == null || !open) return;
        db.executeAsync(c -> {
            var account = accounts.computeIfAbsent(id, key -> new AtomicReference<>(new State(0, 0, 0, null, false, false)));
            synchronized (account) {
                account.set(readAccount(c, id, false));
            }
        }).exceptionally(error -> {
            api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Bank cache refresh failed for " + id, error);
            return null;
        });
    }

    private String updateSql() {
        return "UPDATE " + accountsTable + " SET balance_scaled=?, total_deposited=?, total_withdrawn=?, updated_at=? WHERE island_id=?";
    }

    private String upsertSql() {
        String insert = "INSERT INTO " + accountsTable
                + " (balance_scaled, total_deposited, total_withdrawn, updated_at, island_id) VALUES (?, ?, ?, ?, ?)";
        return switch (db.dialectKind()) {
            case SQLITE, POSTGRESQL -> insert + " ON CONFLICT (island_id) DO UPDATE SET"
                    + " balance_scaled=excluded.balance_scaled, total_deposited=excluded.total_deposited,"
                    + " total_withdrawn=excluded.total_withdrawn, updated_at=excluded.updated_at";
            case MYSQL, MARIADB -> insert + " ON DUPLICATE KEY UPDATE"
                    + " balance_scaled=VALUES(balance_scaled), total_deposited=VALUES(total_deposited),"
                    + " total_withdrawn=VALUES(total_withdrawn), updated_at=VALUES(updated_at)";
        };
    }

    private String ledgerSql() {
        return "INSERT INTO " + ledgerTable + " (island_id, actor_id, delta_scaled, balance_after, source, plugin_tag, note, created_at, tx_key)"
                + " VALUES (?,?,?,?,?,?,?,?,?)";
    }

    private static void bindAccount(PreparedStatement ps, UUID id, State state) throws SQLException {
        ps.setLong(1, state.balance());
        ps.setLong(2, state.deposited());
        ps.setLong(3, state.withdrawn());
        ps.setLong(4, System.currentTimeMillis());
        ps.setString(5, id.toString());
    }

    private static void bindEntry(PreparedStatement ps, UUID id, Entry entry) throws SQLException {
        ps.setString(1, id.toString());
        ps.setString(2, entry.actor() == null ? null : entry.actor().toString());
        ps.setLong(3, entry.delta());
        ps.setLong(4, entry.balance());
        ps.setString(5, entry.source().name());
        ps.setString(6, entry.plugin());
        ps.setString(7, entry.count() == 1 ? entry.note() : "Combined deposits x" + entry.count());
        ps.setLong(8, entry.time());
        ps.setString(9, null);
    }

    public synchronized void flush() throws SQLException { flush(false); }

    private void flush(boolean closing) throws SQLException {
        if (distributed) return;
        writeBatch();
        for (UUID id : List.copyOf(dirty)) {
            dirty.remove(id);
            var account = accounts.get(id);
            if (account == null) continue;
            State state = account.get();
            if (state.journal() == null) continue;
            if (state.reserved() || !closing && hasOpenWindow(state.journal())) {
                dirty.add(id);
                continue;
            }
            if (account.compareAndSet(state, new State(state.balance(), state.deposited(), state.withdrawn(), null, state.closed(), false))) {
                retry.put(id, state);
            } else {
                dirty.add(id);
            }
        }
        writeBatch();
    }

    private static boolean hasOpenWindow(Journal journal) {
        long now = System.currentTimeMillis();
        for (Journal item = journal; item != null; item = item.before()) {
            if (item.entry().window() <= now) return false;
        }
        return true;
    }

    private void writeBatch() throws SQLException {
        if (retry.isEmpty()) return;
        try (var c = db.getConnection(); var update = c.prepareStatement(upsertSql()); var ledger = c.prepareStatement(ledgerSql())) {
            c.setAutoCommit(false);
            try {
                for (var row : retry.entrySet()) {
                    UUID id = row.getKey();
                    State state = row.getValue();
                    bindAccount(update, id, state);
                    update.addBatch();
                    List<Entry> entries = new ArrayList<>();
                    for (Journal item = state.journal(); item != null; item = item.before()) entries.add(item.entry());
                    Collections.reverse(entries);
                    List<Entry> combined = new ArrayList<>(entries.size());
                    Map<LedgerKey, Integer> slots = new HashMap<>();
                    for (Entry entry : entries) {
                        if (entry.window() >= 0) {
                            var key = new LedgerKey(entry.actor(), entry.source(), entry.plugin(), entry.window());
                            Integer slot = slots.put(key, combined.size());
                            if (slot != null && combined.get(slot).mergesWith(entry)) {
                                entry = combined.set(slot, null).merge(entry);
                            }
                        }
                        combined.add(entry);
                    }
                    for (Entry entry : combined) {
                        if (entry != null) {
                            bindEntry(ledger, id, entry);
                            ledger.addBatch();
                        }
                    }
                }
                update.executeBatch();
                ledger.executeBatch();
                c.commit();
                retry.clear();
            } catch (SQLException ex) {
                c.rollback();
                throw ex;
            }
        }
    }

    @Override public CompletableFuture<BankTxResult> depositAsync(UUID id, @Nullable UUID actor, long amount,
                                                                  TxSource source, String plugin, String note) {
        return CompletableFuture.supplyAsync(() -> {
            var island = api.spatial().getIslandById(id).orElse(null);
            if (island == null) return new BankTxResult(false, 0, 0, amount, "island-not-found");
            return depositAtomic(id, actor, amount, source, plugin, note, capacityScaled(island));
        }, api.executors().io());
    }

    @Override public CompletableFuture<BankTxResult> withdrawAsync(UUID id, @Nullable UUID actor, long amount,
                                                                   TxSource source, String plugin, String note) {
        return CompletableFuture.supplyAsync(() -> withdrawAtomic(id, actor, amount, source, plugin, note), api.executors().io());
    }

    @Override public CompletableFuture<List<LedgerEntry>> queryLedger(UUID id, int page, int pageSize) {
        int size = Math.clamp(pageSize, 1, 100);
        return db.queryAsync(c -> {
            try (var ps = c.prepareStatement("SELECT id, actor_id, delta_scaled, balance_after, source, plugin_tag, note, created_at FROM "
                    + ledgerTable + " WHERE island_id=? ORDER BY id DESC LIMIT ? OFFSET ?")) {
                ps.setString(1, id.toString());
                ps.setInt(2, size);
                ps.setLong(3, (long) (Math.max(1, page) - 1) * size);
                try (var rows = ps.executeQuery()) {
                    List<LedgerEntry> results = new ArrayList<>();
                    while (rows.next()) {
                        String actor = rows.getString(2);
                        results.add(new LedgerEntry(rows.getLong(1), id, actor == null ? null : UUID.fromString(actor),
                                rows.getLong(3), rows.getLong(4), TxSource.valueOf(rows.getString(5)), rows.getString(6),
                                rows.getString(7), rows.getLong(8)));
                    }
                    return List.copyOf(results);
                }
            }
        });
    }

    public void refreshRanking() {
        var balances = new ArrayList<TopBankEntry>();
        for (Island island : api.spatial().allActiveIslands()) {
            long balance = cachedBalanceScaled(island.id());
            if (balance > 0) balances.add(new TopBankEntry(0, island.id(), island.owner(), java.util.Objects.toString(island.identity().name(), api.players().resolveName(island.owner())), balance));
        }
        balances.sort(Comparator.comparingLong(TopBankEntry::balanceScaled).reversed().thenComparing(TopBankEntry::islandId));
        var top = new ArrayList<TopBankEntry>();
        var ranks = new HashMap<UUID, Integer>();
        for (int i = 0; i < balances.size(); i++) {
            var entry = balances.get(i);
            ranks.put(entry.islandId(), i + 1);
            if (i < 10) top.add(new TopBankEntry(i + 1, entry.islandId(), entry.ownerId(), entry.islandName(), entry.balanceScaled()));
        }
        ranking = new Ranking(List.copyOf(top), Map.copyOf(ranks));
    }

    @Override public List<TopBankEntry> topBalancesSnapshot() { return ranking.top(); }
    @Override public int rankOf(UUID islandId) { return ranking.ranks().getOrDefault(islandId, 0); }

    void cleanEmptyAccount(UUID id) {
        CompletableFuture.runAsync(() -> {
            try {
                deleteEmptyAccount(id);
            } catch (SQLException ex) {
                api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not remove cleared bank " + id, ex);
            }
        }, api.executors().io());
    }

    private synchronized void deleteEmptyAccount(UUID id) throws SQLException {
        if (!open || api.spatial().getIslandById(id).isPresent()) return;
        if (!distributed) flush(true);
        var account = accounts.get(id);
        if (account == null) return;
        synchronized (account) {
            var state = account.get();
            if (state.balance() != 0 || state.journal() != null || state.reserved()) return;
            try (var c = db.getConnection(); var ps = c.prepareStatement(
                    "DELETE FROM " + accountsTable + " WHERE island_id=? AND balance_scaled=0 AND NOT EXISTS"
                            + " (SELECT tx_key FROM " + pendingTable + " WHERE island_id=?)")) {
                ps.setString(1, id.toString());
                ps.setString(2, id.toString());
                ps.executeUpdate();
            }
        }
    }

    public record PendingTx(UUID key, UUID islandId, long reservedScaled, long deltaScaled,
                             @Nullable UUID actor, long createdAtMs) {}

    public List<PendingTx> findStalePending(long olderThanMs) throws SQLException {
        String sql = "SELECT tx_key, island_id, amount, delta, actor_id, created_at FROM " + pendingTable
                + " WHERE created_at < ? ORDER BY created_at, tx_key";
        try (var c = db.getConnection(); var ps = c.prepareStatement(sql)) {
            ps.setLong(1, staleCutoff(olderThanMs));
            try (var rows = ps.executeQuery()) {
                var result = new ArrayList<PendingTx>();
                while (rows.next()) {
                    String actor = rows.getString(5);
                    result.add(new PendingTx(UUID.fromString(rows.getString(1)), UUID.fromString(rows.getString(2)),
                            rows.getLong(3), rows.getLong(4), actor == null ? null : UUID.fromString(actor), rows.getLong(6)));
                }
                return List.copyOf(result);
            }
        }
    }

    public boolean clearPending(UUID key) throws SQLException {
        if (!open) return false;
        long cutoff = staleCutoff(config.get().stalePendingMillis());
        UUID islandId;
        try (var c = db.getConnection(); var ps = c.prepareStatement(
                "SELECT island_id FROM " + pendingTable + " WHERE tx_key=? AND created_at < ?")) {
            ps.setString(1, key.toString());
            ps.setLong(2, cutoff);
            try (var rows = ps.executeQuery()) {
                if (!rows.next()) return false;
                islandId = UUID.fromString(rows.getString(1));
            }
        }
        var account = accounts.computeIfAbsent(islandId, id -> new AtomicReference<>(new State(0, 0, 0, null, false, false)));
        synchronized (account) {
            try (var c = db.getConnection()) {
                c.setAutoCommit(false);
                if (db.isSqlite()) ensureAccount(c, islandId);
                State state = readAccount(c, islandId, true);
                try (var ps = c.prepareStatement("DELETE FROM " + pendingTable + " WHERE tx_key=? AND created_at < ?")) {
                    ps.setString(1, key.toString());
                    ps.setLong(2, cutoff);
                    if (ps.executeUpdate() == 0) {
                        c.rollback();
                        return false;
                    }
                }
                c.commit();
                if (distributed) account.set(state);
            }
        }
        api.syncBus().publishCustom(SYNC, islandId, null, null);
        if (api.spatial().getIslandById(islandId).isEmpty()) cleanEmptyAccount(islandId);
        return true;
    }

    private static long staleCutoff(long ageMs) {
        return System.currentTimeMillis() - Math.max(0, ageMs);
    }

    public synchronized void pruneLedger() throws SQLException {
        int days = Math.max(1, config.get().yaml().getInt("bank.ledger-retention-days", 30));
        int limit = Math.max(1, config.get().yaml().getInt("bank.ledger-max-entries-per-island", 500));
        try (var c = db.getConnection(); var delete = c.prepareStatement("DELETE FROM " + ledgerTable + " WHERE created_at < ?")) {
            delete.setLong(1, System.currentTimeMillis() - days * 86_400_000L);
            delete.executeUpdate();
            try (var boundary = c.prepareStatement("SELECT id FROM " + ledgerTable + " WHERE island_id=? ORDER BY id DESC LIMIT 1 OFFSET ?");
                 var older = c.prepareStatement("DELETE FROM " + ledgerTable + " WHERE island_id=? AND id<=?")) {
                for (UUID id : accounts.keySet()) {
                    boundary.setString(1, id.toString());
                    boundary.setInt(2, limit);
                    try (var rows = boundary.executeQuery()) {
                        if (!rows.next()) continue;
                        older.setString(1, id.toString());
                        older.setLong(2, rows.getLong(1));
                        older.addBatch();
                    }
                }
                older.executeBatch();
            }
        }
    }

    synchronized long applyMaintenance(Island island, long now, long interval, long cap, boolean active,
                                       long threshold, double firstRate, double excessRate,
                                       long maxInterest, long upkeep, boolean carryDebt) throws SQLException {
        UUID id = island.id();
        if (!open) return 0;
        var account = accounts.computeIfAbsent(id, key -> new AtomicReference<>(new State(0, 0, 0, null, false, false)));
        synchronized (account) {
            State initial = account.get();
            if (initial.journal() != null || initial.closed() || initial.reserved()) return 0;
            State reserved = new State(initial.balance(), initial.deposited(), initial.withdrawn(), null, false, true);
            if (!account.compareAndSet(initial, reserved)) return 0;
            try (var c = db.getConnection()) {
                c.setAutoCommit(false);
                ensureAccount(c, id);
                State current = readAccount(c, id, true);
                long last;
                long debt;
                try (var ps = c.prepareStatement("SELECT last_interest_ms, upkeep_debt FROM " + accountsTable + " WHERE island_id=?")) {
                    ps.setString(1, id.toString());
                    try (var rs = ps.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Missing bank account " + id);
                        last = rs.getLong(1);
                        debt = rs.getLong(2);
                    }
                }
                if (now - Math.max(last, island.identity().createdAt().toEpochMilli()) < interval) {
                    c.rollback();
                    return 0;
                }
                if (active) {
                    long first = MoneyMath.multiplyRate(Math.min(threshold, current.balance()), firstRate);
                    long excess = MoneyMath.multiplyRate(Math.max(0, current.balance() - threshold), excessRate);
                    long availableCap = distributed ? Math.max(0, cap - heldAmount(c, id)) : cap;
                    var interest = apply(current.balance(), Math.min(maxInterest, MoneyMath.addClamped(first, excess)), availableCap);
                    if (interest.deltaScaled() != 0) {
                        logMaintenance(c, id, interest, TxSource.INTEREST);
                        current = changed(current, interest, null);
                    }
                }
                long due = MoneyMath.addClamped(upkeep, carryDebt ? debt : 0);
                long paid = Math.min(due, current.balance());
                if (paid > 0) {
                    var result = apply(current.balance(), -paid, Long.MAX_VALUE);
                    logMaintenance(c, id, result, TxSource.UPKEEP_TAX);
                    current = changed(current, result, null);
                }
                try (var ps = c.prepareStatement(updateSql())) {
                    bindAccount(ps, id, current);
                    ps.executeUpdate();
                }
                try (var ps = c.prepareStatement("UPDATE " + accountsTable + " SET last_interest_ms=?, upkeep_debt=? WHERE island_id=?")) {
                    ps.setLong(1, now);
                    ps.setLong(2, carryDebt ? due - paid : 0);
                    ps.setString(3, id.toString());
                    ps.executeUpdate();
                }
                c.commit();
                account.set(current);
                if (distributed) api.syncBus().publishCustom(SYNC, id, null, null);
                return due - paid;
            } finally {
                account.compareAndSet(reserved, initial);
            }
        }
    }

    private void logMaintenance(Connection c, UUID id, BankTxResult result, TxSource source) throws SQLException {
        try (var statement = c.prepareStatement(ledgerSql())) {
            bindEntry(statement, id, entry(null, source, "AetherSky", "", result, false));
            statement.executeUpdate();
        }
    }

    @Override public synchronized void close() throws SQLException {
        open = false;
        if (!distributed) {
            accounts.forEach((id, account) -> {
                synchronized (account) {
                    State state = account.updateAndGet(previous -> new State(previous.balance(), previous.deposited(),
                            previous.withdrawn(), previous.journal(), true, false));
                    if (state.journal() != null) dirty.add(id);
                }
            });
            flush(true);
        }
    }
}
