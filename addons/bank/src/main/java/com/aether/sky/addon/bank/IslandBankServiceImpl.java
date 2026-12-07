package com.aether.sky.addon.bank;

import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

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
    private record State(long balance, long deposited, long withdrawn, Journal journal, boolean closed,
                         boolean reserved, long heldCredit) {
        State(long balance, long deposited, long withdrawn, Journal journal, boolean closed, boolean reserved) {
            this(balance, deposited, withdrawn, journal, closed, reserved, 0);
        }

        State withHeldCredit(long amount) {
            return new State(balance, deposited, withdrawn, journal, closed, reserved, amount);
        }
    }
    private record Ranking(List<TopBankEntry> top, Map<UUID, Integer> ranks) {}
    private static final class AccountSlot {
        final AtomicReference<State> state;
        final ReentrantLock lock = new ReentrantLock();

        AccountSlot(State initial) {
            this.state = new AtomicReference<>(initial);
        }

        State get() {
            return state.get();
        }

        void set(State value) {
            state.set(value);
        }

        boolean compareAndSet(State expected, State update) {
            return state.compareAndSet(expected, update);
        }

        State updateAndGet(UnaryOperator<State> fn) {
            return state.updateAndGet(fn);
        }
    }

    private static final int FLUSH_BATCH_SIZE = 256;
    private static final int TOP_RANKING_SIZE = 10;

    private final AetherSkyProvider api;
    private final DatabaseService db;
    private final Supplier<BankConfig> config;
    private final boolean distributed;
    private final String accountsTable;
    private final String ledgerTable;
    private final String pendingTable;
    private final ConcurrentHashMap<UUID, AccountSlot> accounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> cachedCapacities = new ConcurrentHashMap<>();
    private volatile @Nullable BankConfig lastCapacityConfig;
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Map<UUID, State> retry = new ConcurrentHashMap<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final AtomicBoolean rankingDirty = new AtomicBoolean(true);
    private volatile @Nullable BankGovernanceAndUpgrades governance;
    private volatile Ranking ranking = new Ranking(List.of(), Map.of());
    private volatile boolean open = true;

    void attachGovernance(@Nullable BankGovernanceAndUpgrades governance) {
        this.governance = governance;
        invalidateAllCapacities();
    }

    @Nullable BankGovernanceAndUpgrades governance() {
        return governance;
    }

    public void invalidateCapacity(UUID islandId) {
        if (islandId != null) {
            cachedCapacities.remove(islandId);
        }
    }

    public void invalidateAllCapacities() {
        cachedCapacities.clear();
    }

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
                    SchemaMigrator.ensureIndex(c, SqlDialect.valueOf(dialect.name()), ledgerTable, index, false, "island_id", "id");
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + pendingTable + """
                            (tx_key VARCHAR(36) PRIMARY KEY, island_id VARCHAR(36) NOT NULL,
                             amount BIGINT NOT NULL, delta BIGINT NOT NULL, actor_id VARCHAR(36), created_at BIGINT NOT NULL,
                             wallet_before_scaled BIGINT)
                            """);
                    SchemaMigrator.ensureIndex(c, SqlDialect.valueOf(dialect.name()), pendingTable,
                            "idx_" + prefix + "bank_pending_island", false, "island_id");
                }
            }
        }));
        try (var c = db.getConnection(); var statement = c.createStatement();
             var rows = statement.executeQuery("SELECT island_id, balance_scaled, total_deposited, total_withdrawn FROM " + accountsTable)) {
            while (rows.next()) {
                accounts.put(UUID.fromString(rows.getString(1)), new AccountSlot(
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

    /**
     * Plan 2 P13: O(1) memory-resident capacity lookup combining island upgrade capacity tier
     * and permission quota bonus without hitting Bukkit.getPlayer/resolveQuota on every deposit.
     */
    @Override public long capacityScaled(Island island) {
        BankConfig cfg = config.get();
        if (cfg != lastCapacityConfig) {
            cachedCapacities.clear();
            lastCapacityConfig = cfg;
        }
        Long cached = cachedCapacities.get(island.id());
        if (cached != null) {
            return cached;
        }
        BankGovernanceAndUpgrades gov = this.governance;
        int tier = gov != null ? gov.capacityTier(island.id()) : 1;
        long tierCap = cfg.capacityForTier(tier);
        var owner = org.bukkit.Bukkit.getServer() != null ? org.bukkit.Bukkit.getPlayer(island.owner()) : null;
        int quota = api.quotas().resolveQuota(owner, island, "bank", "capacity", -1);
        long computed = quota < 0 ? tierCap : quota == 0 ? Long.MAX_VALUE : Math.max(tierCap, quota * MoneyMath.SCALE);
        cachedCapacities.put(island.id(), computed);
        return computed;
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
        var account = accounts.computeIfAbsent(id, key -> new AccountSlot(new State(0, 0, 0, null, false, false)));
        BankTxResult result;
        if (distributed) {
            result = changeSql(account, id, actor, delta, cap, source, plugin, note, settlement, absolute, exact);
        } else if (settlement != null || compensation) {
            account.lock.lock();
            try {
                result = changeLocal(account, id, actor, delta, cap, source, plugin, note, settlement, absolute, exact);
            } finally {
                account.lock.unlock();
            }
        } else {
            result = changeLocal(account, id, actor, delta, cap, source, plugin, note, null, absolute, exact);
        }
        if (result.success() && result.deltaScaled() != 0) {
            notifyMutation(id, actor, source, result.deltaScaled());
        }
        if (result.success() && result.deltaScaled() < 0 && org.bukkit.Bukkit.getServer() != null) {
            var scheduler = org.bukkit.Bukkit.getAsyncScheduler();
            try {
                if (scheduler != null) scheduler.runNow(api.plugin(), task ->
                        org.bukkit.Bukkit.getPluginManager().callEvent(new com.aether.economy.IslandBankSpaceFreedEvent(id)));
            } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException ignored) {
                // The committed withdrawal can outlive the plugin's event scheduler during shutdown.
            }
        }
        return result;
    }

    private void notifyMutation(UUID islandId, @Nullable UUID actor, TxSource source, long deltaScaled) {
        rankingDirty.set(true);
        BankGovernanceAndUpgrades gov = this.governance;
        if (gov != null) {
            gov.recordContribution(islandId, actor, source, deltaScaled);
        }
        invalidatePlaceholders(islandId, actor);
    }

    private void invalidatePlaceholders(UUID islandId, @Nullable UUID actor) {
        try {
            var placeholders = api.placeholders();
            if (placeholders == null) return;
            if (actor != null) {
                placeholders.invalidatePlayer(actor, "bank");
            }
            placeholders.invalidateIsland(islandId, "bank");
        } catch (Throwable ignored) {
        }
    }

    private BankTxResult changeLocal(AccountSlot account, UUID id, UUID actor, long delta, long cap,
                                     TxSource source, String plugin, String note,
                                     Settlement settlement, boolean absolute, boolean exact) {
        while (open) {
            State before = account.get();
            if (before.closed()) break;
            if (before.reserved()) {
                if (account.lock.isHeldByCurrentThread()) {
                    return new BankTxResult(false, 0, before.balance(), Math.max(delta, 0), "bank-busy");
                }
                // The reservation owner clears the provisional state before releasing this lock.
                account.lock.lock();
                account.lock.unlock();
                continue;
            }
            BankTxResult result = apply(before.balance(), calculateDelta(before, delta, absolute, settlement), Math.max(0, cap - before.heldCredit()));
            if (!result.success()) return result;
            if (exact && result.overflowScaled() != 0) return rejectedDeposit(before, result);
            if (settlement != null) {
                State reserved = new State(before.balance(), before.deposited(), before.withdrawn(), before.journal(), false, true, before.heldCredit());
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

    BankTxResult reserveMachineCredit(UUID id, UUID txId, UUID actor, long amount, long cap,
                                      boolean rejectOverflow, String plugin) throws SQLException {
        if (!isAvailable() || api.spatial().getIslandById(id).isEmpty()) {
            return new BankTxResult(false, 0, 0, 0, "economy-unavailable");
        }
        var account = accounts.computeIfAbsent(id, key -> new AccountSlot(new State(0, 0, 0, null, false, false)));
        if (distributed) {
            account.lock.lock();
            try {
                if (existsSqlKey(ledgerTable, txId.toString()) || existsSqlKey(pendingTable, txId.toString())) {
                    return new BankTxResult(false, 0, account.get().balance(), 0, "duplicate-transaction");
                }
                var prepared = prepareSql(id, actor, amount, cap, TxSource.ECOSYSTEM_DIRECT, plugin, "",
                        new Settlement(result -> true), false, rejectOverflow, txId.toString(), null);
                account.set(prepared.state());
                return prepared.result();
            } finally {
                account.lock.unlock();
            }
        }
        while (open) {
            State before = account.get();
            if (before.closed() || before.reserved()) break;
            var result = apply(before.balance(), amount, Math.max(0, cap - before.heldCredit()));
            if (rejectOverflow && result.overflowScaled() != 0) return rejectedDeposit(before, result);
            if (account.compareAndSet(before, before.withHeldCredit(before.heldCredit() + result.deltaScaled()))) {
                return result;
            }
        }
        return new BankTxResult(false, 0, account.get().balance(), 0, "bank-busy");
    }

    boolean finishMachineCredit(UUID id, UUID txId, UUID actor, long held, long actual,
                                String plugin, String note) throws SQLException {
        return finishMachineCredit(id, txId, actor, held, actual, plugin, note, TxSource.ECOSYSTEM_DIRECT);
    }

    boolean finishMachineCredit(UUID id, UUID txId, UUID actor, long held, long actual,
                                String plugin, String note, TxSource source) throws SQLException {
        if (held == 0) return actual == 0;
        var account = accounts.get(id);
        if (account == null) return false;
        if (distributed) {
            account.lock.lock();
            try {
                boolean finished = finishMachineCreditSql(account, id, txId.toString(), actor, held, actual, plugin, note, source);
                if (finished && actual > 0) api.syncBus().publishCustom(SYNC, id, null, null);
                return finished;
            } finally {
                account.lock.unlock();
            }
        }
        account.lock.lock();
        try {
            while (true) {
                State before = account.get();
                if (before.reserved() || before.heldCredit() < held) return false;
                State released = before.withHeldCredit(before.heldCredit() - held);
                State after = released;
                if (actual > 0) {
                    if (before.closed() || !open) return false;
                    var result = apply(before.balance(), actual, Long.MAX_VALUE);
                    if (result.overflowScaled() != 0) return false;
                    var entry = entry(actor, source, plugin, note, result, true);
                    after = changed(released, result, append(before.journal(), entry));
                }
                if (account.compareAndSet(before, after)) {
                    if (actual > 0) {
                        dirty.add(id);
                        notifyMutation(id, actor, source, actual);
                    }
                    return true;
                }
            }
        } finally {
            account.lock.unlock();
        }
    }

    private boolean finishMachineCreditSql(AccountSlot account, UUID id, String key, UUID actor,
                                           long held, long actual, String plugin, String note, TxSource source) throws SQLException {
        boolean committing = false;
        try (var connection = db.getConnection()) {
            connection.setAutoCommit(false);
            if (db.isSqlite()) ensureAccount(connection, id);
            State before = readAccount(connection, id, true);
            try (var delete = connection.prepareStatement("DELETE FROM " + pendingTable
                    + " WHERE tx_key=? AND island_id=? AND delta=?")) {
                delete.setString(1, key);
                delete.setString(2, id.toString());
                delete.setLong(3, held);
                if (delete.executeUpdate() == 0) {
                    connection.rollback();
                    return actual == 0 || existsSqlKey(ledgerTable, key);
                }
            }
            State after = before;
            if (actual > 0) {
                var credit = apply(before.balance(), actual, Long.MAX_VALUE);
                if (credit.overflowScaled() != 0) {
                    connection.rollback();
                    return false;
                }
                after = writeSqlChange(connection, id, actor, before, credit, source, plugin, note, key);
            }
            committing = true;
            connection.commit();
            account.set(after);
            return true;
        } catch (SQLException ex) {
            if (committing && (actual > 0 ? existsSqlKey(ledgerTable, key) : !existsSqlKey(pendingTable, key))) {
                return true;
            }
            throw ex;
        }
    }

    record MachineCredit(UUID islandId, UUID txId, long held, long actual, TxSource source) {}

    boolean finishMachineSplit(MachineCredit one, MachineCredit two, UUID actor,
                                            String plugin, String note) throws SQLException {
        if (one.held() == 0) return finishMachineCredit(two.islandId(), two.txId(), actor,
                two.held(), two.actual(), plugin, note, two.source());
        if (two.held() == 0) return finishMachineCredit(one.islandId(), one.txId(), actor,
                one.held(), one.actual(), plugin, note, one.source());
        if (one.islandId().equals(two.islandId())) throw new IllegalArgumentException("Repeated machine settlement island");
        List<MachineCredit> credits = java.util.stream.Stream.of(one, two)
                .sorted(java.util.Comparator.comparing(MachineCredit::islandId)).toList();
        var first = accounts.get(credits.getFirst().islandId());
        var second = accounts.get(credits.getLast().islandId());
        if (first == null || second == null) return false;
        first.lock.lock();
        try {
            second.lock.lock();
            try {
                if (!open) return false;
                if (distributed) return finishMachineSplitSql(credits, actor, plugin, note);
                var beforeFirst = lockCredit(first);
                if (beforeFirst == null) return false;
                var beforeSecond = lockCredit(second);
                if (beforeSecond == null) {
                    first.set(beforeFirst);
                    return false;
                }
                State afterFirst = splitCreditState(beforeFirst, credits.getFirst(), actor, plugin, note);
                State afterSecond = splitCreditState(beforeSecond, credits.getLast(), actor, plugin, note);
                if (afterFirst == null || afterSecond == null) {
                    first.set(beforeFirst);
                    second.set(beforeSecond);
                    return false;
                }
                first.set(afterFirst);
                second.set(afterSecond);
                credits.stream().filter(credit -> credit.actual() > 0).forEach(credit -> {
                    dirty.add(credit.islandId());
                    notifyMutation(credit.islandId(), actor, credit.source(), credit.actual());
                });
                return true;
            } finally {
                second.lock.unlock();
            }
        } finally {
            first.lock.unlock();
        }
    }

    private static @Nullable State lockCredit(AccountSlot account) {
        for (;;) {
            State state = account.get();
            if (state.closed() || state.reserved()) return null;
            var locked = new State(state.balance(), state.deposited(), state.withdrawn(), state.journal(),
                    state.closed(), true, state.heldCredit());
            if (account.compareAndSet(state, locked)) return state;
        }
    }

    private @Nullable State splitCreditState(State before, MachineCredit credit, UUID actor, String plugin, String note) {
        if (before.heldCredit() < credit.held()) return null;
        State released = before.withHeldCredit(before.heldCredit() - credit.held());
        if (credit.actual() == 0) return released;
        var applied = apply(before.balance(), credit.actual(), Long.MAX_VALUE);
        if (applied.overflowScaled() != 0) return null;
        Entry row = entry(actor, credit.source(), plugin, note, applied, false);
        return changed(released, applied, append(before.journal(), row));
    }

    private boolean finishMachineSplitSql(List<MachineCredit> credits, UUID actor, String plugin, String note) throws SQLException {
        Map<UUID, State> updated = new LinkedHashMap<>();
        try (var connection = db.getConnection()) {
            connection.setAutoCommit(false);
            for (MachineCredit credit : credits) {
                UUID id = credit.islandId();
                if (db.isSqlite()) ensureAccount(connection, id);
                State before = readAccount(connection, id, true);
                try (var delete = connection.prepareStatement("DELETE FROM " + pendingTable
                        + " WHERE tx_key=? AND island_id=? AND delta=?")) {
                    delete.setString(1, credit.txId().toString());
                    delete.setString(2, id.toString());
                    delete.setLong(3, credit.held());
                    if (delete.executeUpdate() != 1) {
                        connection.rollback();
                        return false;
                    }
                }
                if (credit.actual() == 0) {
                    updated.put(id, before);
                } else {
                    var applied = apply(before.balance(), credit.actual(), Long.MAX_VALUE);
                    if (applied.overflowScaled() != 0) {
                        connection.rollback();
                        return false;
                    }
                    updated.put(id, writeSqlChange(connection, id, actor, before, applied,
                            credit.source(), plugin, note, credit.txId().toString()));
                }
            }
            connection.commit();
        }
        updated.forEach((id, state) -> {
            accounts.get(id).set(state);
            api.syncBus().publishCustom(SYNC, id, null, null);
        });
        return true;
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
                MoneyMath.addClamped(state.withdrawn(), Math.max(0, -delta)), journal, false, false, state.heldCredit());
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

    private BankTxResult changeSql(AccountSlot account, UUID id, UUID actor, long delta, long cap,
                                  TxSource source, String plugin, String note, Settlement settlement,
                                  boolean absolute, boolean exact) {
        String key = UUID.randomUUID().toString();
        var economy = settlement != null && actor != null ? api.economy() : null;
        Long walletBefore = economy != null && economy.isAvailable() ? economy.balanceScaled(actor) : null;
        SqlChange prepared;
        account.lock.lock();
        try {
            if (!open) return new BankTxResult(false, 0, account.get().balance(), Math.max(delta, 0), "economy-unavailable");
            try {
                prepared = prepareSql(id, actor, delta, cap, source, plugin, note, settlement, absolute, exact, key, walletBefore);
                account.set(prepared.state());
            } catch (SQLException ex) {
                return sqlFailure(id, actor, key, delta, account.get().balance(), ex);
            }
        } finally {
            account.lock.unlock();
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
        account.lock.lock();
        try {
            try {
                State settled = finishSql(id, actor, result.deltaScaled(), source, plugin, key, accepted);
                account.set(settled);
                api.syncBus().publishCustom(SYNC, id, null, null);
                return accepted ? new BankTxResult(true, result.deltaScaled(), settled.balance(), result.overflowScaled(), null)
                        : rejectedSettlement(settled, result, settlement);
            } catch (SQLException ex) {
                return sqlFailure(id, actor, key, result.deltaScaled(), account.get().balance(), ex);
            }
        } finally {
            account.lock.unlock();
        }
    }

    private SqlChange prepareSql(UUID id, UUID actor, long delta, long cap, TxSource source, String plugin,
                                 String note, Settlement settlement, boolean absolute, boolean exact, String key,
                                 @Nullable Long walletBefore) throws SQLException {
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
                        + " (tx_key, island_id, amount, delta, actor_id, created_at, wallet_before_scaled) VALUES (?,?,?,?,?,?,?)")) {
                    ps.setString(1, key);
                    ps.setString(2, id.toString());
                    ps.setLong(3, Math.abs(result.deltaScaled()));
                    ps.setLong(4, result.deltaScaled());
                    ps.setString(5, actor == null ? null : actor.toString());
                    ps.setLong(6, System.currentTimeMillis());
                    if (walletBefore == null) ps.setNull(7, java.sql.Types.BIGINT);
                    else ps.setLong(7, walletBefore);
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
            var account = accounts.computeIfAbsent(id, key -> new AccountSlot(new State(0, 0, 0, null, false, false)));
            account.lock.lock();
            try {
                account.set(readAccount(c, id, false));
            } finally {
                account.lock.unlock();
            }
        }).thenRun(() -> {
            rankingDirty.set(true);
            invalidatePlaceholders(id, null);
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

    public void flush() throws SQLException { flush(false); }

    private void flush(boolean closing) throws SQLException {
        if (distributed) return;
        flushLock.lock();
        try {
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

                // Publish the pending write before detaching the journal so maintenance cannot overtake it.
                retry.put(id, state);
                var detached = new State(state.balance(), state.deposited(), state.withdrawn(), null,
                        state.closed(), false, state.heldCredit());
                if (!account.compareAndSet(state, detached)) {
                    retry.remove(id, state);
                    dirty.add(id);
                }
            }
            writeBatch();
        } finally {
            flushLock.unlock();
        }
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
        // Plan 2 P15: Chunked batch commits (<=256 accounts per transaction) to prevent flush stalls
        var chunks = List.copyOf(retry.keySet()).stream()
                .gather(java.util.stream.Gatherers.windowFixed(FLUSH_BATCH_SIZE)).iterator();
        while (chunks.hasNext()) {
            List<UUID> chunk = chunks.next();
            try (var c = db.getConnection(); var update = c.prepareStatement(upsertSql()); var ledger = c.prepareStatement(ledgerSql())) {
                c.setAutoCommit(false);
                try {
                    for (UUID id : chunk) {
                        State state = retry.get(id);
                        if (state == null) continue;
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
                    for (UUID id : chunk) {
                        retry.remove(id);
                    }
                } catch (SQLException ex) {
                    c.rollback();
                    throw ex;
                }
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

    CompletableFuture<Long> dailyNet(UUID id) {
        long midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        return db.queryAsync(connection -> {
            try (var query = connection.prepareStatement(
                    "SELECT COALESCE(SUM(delta_scaled), 0) FROM " + ledgerTable + " WHERE island_id=? AND created_at>=?")) {
                query.setString(1, id.toString());
                query.setLong(2, midnight);
                try (var rows = query.executeQuery()) {
                    return rows.next() ? rows.getLong(1) : 0;
                }
            }
        });
    }

    @Override public CompletableFuture<List<LedgerEntry>> queryLedger(UUID id, int page, int pageSize) {
        return queryLedger(id, page, pageSize, LedgerFilter.ALL, null);
    }

    public enum LedgerFilter { ALL, INCOME, EXPENSE, MACHINE, MINE }

    /**
     * Plan 2 P15: O(log N) index-backed Keyset Cursor pagination avoiding deep SQL {@code OFFSET} scans.
     * Pass {@code beforeId <= 0} for the newest page.
     */
    CompletableFuture<List<LedgerEntry>> queryLedgerCursor(
            UUID id, long beforeId, int pageSize, LedgerFilter filter, @Nullable UUID actor) {
        String condition = ledgerFilterSql(filter) + (beforeId > 0L ? " AND id<?" : "");
        int size = Math.clamp(pageSize, 1, 100);
        return db.queryAsync(c -> {
            try (var ps = c.prepareStatement("SELECT id, actor_id, delta_scaled, balance_after, source, plugin_tag, note, created_at FROM "
                    + ledgerTable + " WHERE island_id=?" + condition + " ORDER BY id DESC LIMIT ?")) {
                ps.setString(1, id.toString());
                int parameter = 2;
                if (filter == LedgerFilter.MINE) ps.setString(parameter++, actor != null ? actor.toString() : "");
                if (beforeId > 0L) ps.setLong(parameter++, beforeId);
                ps.setInt(parameter, size);
                try (var rows = ps.executeQuery()) {
                    List<LedgerEntry> results = new ArrayList<>(size);
                    while (rows.next()) {
                        String operator = rows.getString(2);
                        results.add(new LedgerEntry(rows.getLong(1), id, operator == null ? null : UUID.fromString(operator),
                                rows.getLong(3), rows.getLong(4), TxSource.valueOf(rows.getString(5)), rows.getString(6),
                                rows.getString(7), rows.getLong(8)));
                    }
                    return List.copyOf(results);
                }
            }
        });
    }

    private static String ledgerFilterSql(LedgerFilter filter) {
        return switch (filter) {
            case ALL -> "";
            case INCOME -> " AND delta_scaled>0";
            case EXPENSE -> " AND delta_scaled<0";
            case MACHINE -> " AND source IN ('ECOSYSTEM_DIRECT', 'TENANT_RENT')";
            case MINE -> " AND actor_id=?";
        };
    }

    CompletableFuture<List<LedgerEntry>> queryLedger(UUID id, int page, int pageSize, LedgerFilter filter, @Nullable UUID actor) {
        String condition = ledgerFilterSql(filter);
        int size = Math.clamp(pageSize, 1, 100);
        return db.queryAsync(c -> {
            try (var ps = c.prepareStatement("SELECT id, actor_id, delta_scaled, balance_after, source, plugin_tag, note, created_at FROM "
                    + ledgerTable + " WHERE island_id=?" + condition + " ORDER BY id DESC LIMIT ? OFFSET ?")) {
                ps.setString(1, id.toString());
                int parameter = 2;
                if (filter == LedgerFilter.MINE) ps.setString(parameter++, actor != null ? actor.toString() : "");
                ps.setInt(parameter++, size);
                ps.setLong(parameter, (long) (Math.max(1, page) - 1) * size);
                try (var rows = ps.executeQuery()) {
                    List<LedgerEntry> results = new ArrayList<>();
                    while (rows.next()) {
                        String operator = rows.getString(2);
                        results.add(new LedgerEntry(rows.getLong(1), id, operator == null ? null : UUID.fromString(operator),
                                rows.getLong(3), rows.getLong(4), TxSource.valueOf(rows.getString(5)), rows.getString(6),
                                rows.getString(7), rows.getLong(8)));
                    }
                    return List.copyOf(results);
                }
            }
        });
    }

    /**
     * Plan 2 P14: Dirty-flagged fixed-size Min-Heap (K=10) top ranking refresh; skips cleanly when
     * no balance changed since last cycle.
     */
    public void refreshRanking() {
        if (!rankingDirty.compareAndSet(true, false) && !ranking.top().isEmpty()) {
            return;
        }
        Comparator<TopBankEntry> minOrder = Comparator
                .comparingLong(TopBankEntry::balanceScaled)
                .thenComparing(TopBankEntry::islandId, Comparator.reverseOrder());
        PriorityQueue<TopBankEntry> minHeap = new PriorityQueue<>(TOP_RANKING_SIZE + 1, minOrder);
        List<long[]> allScored = new ArrayList<>();
        List<UUID> allIds = new ArrayList<>();
        for (Island island : api.spatial().allActiveIslands()) {
            long balance = cachedBalanceScaled(island.id());
            if (balance <= 0L) continue;
            allIds.add(island.id());
            allScored.add(new long[]{allIds.size() - 1, balance});
            if (minHeap.size() < TOP_RANKING_SIZE || balance >= minHeap.peek().balanceScaled()) {
                String name = java.util.Objects.toString(island.identity().name(), api.players().resolveName(island.owner()));
                minHeap.offer(new TopBankEntry(0, island.id(), island.owner(), name, balance));
                if (minHeap.size() > TOP_RANKING_SIZE) {
                    minHeap.poll();
                }
            }
        }
        List<TopBankEntry> topDesc = new ArrayList<>(minHeap);
        topDesc.sort(Comparator.comparingLong(TopBankEntry::balanceScaled).reversed().thenComparing(TopBankEntry::islandId));
        var top = new ArrayList<TopBankEntry>(topDesc.size());
        for (int i = 0; i < topDesc.size(); i++) {
            var e = topDesc.get(i);
            top.add(new TopBankEntry(i + 1, e.islandId(), e.ownerId(), e.islandName(), e.balanceScaled()));
        }
        allScored.sort((a, b) -> {
            int cmp = Long.compare(b[1], a[1]);
            return cmp != 0 ? cmp : allIds.get((int) a[0]).compareTo(allIds.get((int) b[0]));
        });
        var ranks = new HashMap<UUID, Integer>(allScored.size() * 2);
        for (int i = 0; i < allScored.size(); i++) {
            ranks.put(allIds.get((int) allScored.get(i)[0]), i + 1);
        }
        ranking = new Ranking(List.copyOf(top), Map.copyOf(ranks));
        var placeholders = api.placeholders();
        if (placeholders != null) placeholders.invalidateGlobal("bank_top");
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

    private void deleteEmptyAccount(UUID id) throws SQLException {
        if (!open || api.spatial().getIslandById(id).isPresent()) return;
        if (!distributed) flush(true);
        var account = accounts.get(id);
        if (account == null) return;
        account.lock.lock();
        try {
            if (!open || api.spatial().getIslandById(id).isPresent()) return;
            var state = account.get();
            if (state.balance() != 0 || state.journal() != null || state.reserved() || state.heldCredit() != 0 || retry.containsKey(id)) return;
            try (var c = db.getConnection(); var ps = c.prepareStatement(
                    "DELETE FROM " + accountsTable + " WHERE island_id=? AND balance_scaled=0 AND NOT EXISTS"
                            + " (SELECT tx_key FROM " + pendingTable + " WHERE island_id=?)")) {
                ps.setString(1, id.toString());
                ps.setString(2, id.toString());
                ps.executeUpdate();
            }
        } finally {
            account.lock.unlock();
        }
    }

    public record PendingTx(UUID key, UUID islandId, long reservedScaled, long deltaScaled,
                             @Nullable UUID actor, long createdAtMs, @Nullable Long walletBeforeScaled) {}

    @Nullable PendingTx pending(UUID key) throws SQLException {
        try (var connection = db.getConnection();
             var query = connection.prepareStatement("SELECT island_id, amount, delta, actor_id, created_at, wallet_before_scaled FROM "
                     + pendingTable + " WHERE tx_key=?")) {
            query.setString(1, key.toString());
            try (var row = query.executeQuery()) {
                if (!row.next()) return null;
                String actor = row.getString(4);
                return new PendingTx(key, UUID.fromString(row.getString(1)), row.getLong(2), row.getLong(3),
                        actor == null ? null : UUID.fromString(actor), row.getLong(5), nullableLong(row, 6));
            }
        }
    }

    public List<PendingTx> findStalePending(long olderThanMs) throws SQLException {
        String sql = "SELECT tx_key, island_id, amount, delta, actor_id, created_at, wallet_before_scaled FROM " + pendingTable
                + " WHERE created_at < ? ORDER BY created_at, tx_key";
        try (var c = db.getConnection(); var ps = c.prepareStatement(sql)) {
            ps.setLong(1, staleCutoff(olderThanMs));
            try (var rows = ps.executeQuery()) {
                var result = new ArrayList<PendingTx>();
                while (rows.next()) {
                    String actor = rows.getString(5);
                    result.add(new PendingTx(UUID.fromString(rows.getString(1)), UUID.fromString(rows.getString(2)),
                            rows.getLong(3), rows.getLong(4), actor == null ? null : UUID.fromString(actor), rows.getLong(6), nullableLong(rows, 7)));
                }
                return List.copyOf(result);
            }
        }
    }

    private static @Nullable Long nullableLong(java.sql.ResultSet row, int column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    public boolean commitPending(UUID key) throws SQLException {
        return resolvePending(key, true);
    }

    public boolean rollbackPending(UUID key) throws SQLException {
        return resolvePending(key, false);
    }

    private boolean resolvePending(UUID key, boolean accept) throws SQLException {
        if (!open) return false;
        PendingTx pending = pending(key);
        if (pending == null) return false;
        UUID islandId = pending.islandId();
        var account = accounts.computeIfAbsent(islandId, id -> new AccountSlot(new State(0, 0, 0, null, false, false)));
        account.lock.lock();
        try {
            State settled = finishSql(islandId, pending.actor(), pending.deltaScaled(),
                    TxSource.ADMIN_ADJUST, "AetherSky", key.toString(), accept);
            if (distributed) account.set(settled);
            else account.set(settled.withHeldCredit(Math.max(0L, account.get().heldCredit() - pending.reservedScaled())));
        } finally {
            account.lock.unlock();
        }
        rankingDirty.set(true);
        invalidatePlaceholders(pending.islandId(), pending.actor());
        api.syncBus().publishCustom(SYNC, islandId, null, null);
        return true;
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
        var account = accounts.computeIfAbsent(islandId, id -> new AccountSlot(new State(0, 0, 0, null, false, false)));
        account.lock.lock();
        try {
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
        } finally {
            account.lock.unlock();
        }
        api.syncBus().publishCustom(SYNC, islandId, null, null);
        if (api.spatial().getIslandById(islandId).isEmpty()) cleanEmptyAccount(islandId);
        return true;
    }

    private static long staleCutoff(long ageMs) {
        return System.currentTimeMillis() - Math.max(0, ageMs);
    }

    public void pruneLedger() throws SQLException {
        int days = Math.max(1, config.get().settings().treasury().ledgerRetentionDays());
        int limit = Math.max(1, config.get().settings().treasury().ledgerMaxEntriesPerIsland());
        try (var c = db.getConnection(); var delete = c.prepareStatement("DELETE FROM " + ledgerTable + " WHERE created_at < ?")) {
            delete.setLong(1, System.currentTimeMillis() - days * 86_400_000L);
            delete.executeUpdate();
            try (var boundary = c.prepareStatement("SELECT id FROM " + ledgerTable + " WHERE island_id=? ORDER BY id DESC LIMIT 1 OFFSET ?");
                 var older = c.prepareStatement("DELETE FROM " + ledgerTable + " WHERE island_id=? AND id<=?")) {
                var windows = accounts.keySet().stream()
                        .gather(java.util.stream.Gatherers.windowFixed(FLUSH_BATCH_SIZE)).iterator();
                while (windows.hasNext()) {
                    for (UUID id : windows.next()) {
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
    }

    long applyMaintenance(Island island, long now, long interval, long cap, boolean active,
                                       long threshold, double firstRate, double excessRate,
                                       long maxInterest, long upkeep, boolean carryDebt) throws SQLException {
        UUID id = island.id();
        if (!open) return 0;
        var account = accounts.computeIfAbsent(id, key -> new AccountSlot(new State(0, 0, 0, null, false, false)));
        account.lock.lock();
        try {
            if (!open) return 0;
            State initial = account.get();
            if (initial.journal() != null || initial.closed() || initial.reserved() || retry.containsKey(id)) return 0;
            State reserved = new State(initial.balance(), initial.deposited(), initial.withdrawn(), null, false, true, initial.heldCredit());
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
                    long availableCap = Math.max(0, cap - (distributed ? heldAmount(c, id) : initial.heldCredit()));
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
                account.set(current.withHeldCredit(initial.heldCredit()));
                rankingDirty.set(true);
                invalidatePlaceholders(island.id(), island.owner());
                if (distributed) api.syncBus().publishCustom(SYNC, id, null, null);
                return due - paid;
            } finally {
                account.compareAndSet(reserved, initial);
            }
        } finally {
            account.lock.unlock();
        }
    }

    private void logMaintenance(Connection c, UUID id, BankTxResult result, TxSource source) throws SQLException {
        try (var statement = c.prepareStatement(ledgerSql())) {
            bindEntry(statement, id, entry(null, source, "AetherSky", "", result, false));
            statement.executeUpdate();
        }
    }

    @Override public void close() throws SQLException {
        flushLock.lock();
        try {
            open = false;
            if (!distributed) {
                accounts.forEach((id, account) -> {
                    account.lock.lock();
                    try {
                        State state = account.updateAndGet(previous -> new State(previous.balance(), previous.deposited(),
                                previous.withdrawn(), previous.journal(), true, previous.reserved(), previous.heldCredit()));
                        if (state.journal() != null) dirty.add(id);
                    } finally {
                        account.lock.unlock();
                    }
                });
                flush(true);
            }
        } finally {
            flushLock.unlock();
        }
    }
}
