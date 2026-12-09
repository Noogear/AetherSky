package com.aether.sky.addon.bank;

import com.aether.database.SchemaMigration;
import com.aether.database.SqlExpr;
import com.aether.database.TableRepo;
import com.aether.economy.IslandBankSpaceFreedEvent;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.MoneyMath128;
import com.aether.economy.MoneyMath128.Rounding;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.TransferReceipt;
import com.aether.economy.ledger.TxChannel;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.addon.bank.BankTables.BankLedgerRow;
import com.aether.sky.addon.bank.BankTables.BankMetaRow;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Unified-ledger {@link IslandBankService} implementation.
 *
 * <p>All island balances live strictly in {@link EconomyLedgerService} under {@link AccountId#island(UUID)}
 * (zero duplicate balance database, zero split-brain pending reservations). This service manages
 * capacity tiers, atomic player↔island / dividend / liquidation multi-leg transfers, coalesced
 * island audit logs, interest/upkeep schedules, and O(N log K) lock-free in-memory rankings.
 */
public final class IslandBankServiceImpl implements IslandBankService, AutoCloseable {
    public static final org.bukkit.NamespacedKey SYNC = BankFlags.key("balance");
    private static final int SKY_SCALE = 2;
    private static final int FLUSH_BATCH_SIZE = 256;
    private static final int TOP_RANKING_SIZE = 10;

    public enum LedgerFilter { ALL, INCOME, EXPENSE, MACHINE, MINE }

    private record PendingLogEntry(
            UUID islandId,
            @Nullable UUID actorId,
            long deltaScaled,
            long balanceAfterScaled,
            TxSource source,
            String pluginTag,
            String note,
            long timestampMs,
            long window,
            int count
    ) {
        boolean mergesWith(PendingLogEntry next) {
            return window >= 0L && window == next.window
                    && islandId.equals(next.islandId)
                    && source == next.source
                    && Objects.equals(actorId, next.actorId)
                    && pluginTag.equals(next.pluginTag)
                    && count <= Integer.MAX_VALUE - next.count
                    && deltaScaled <= Long.MAX_VALUE - next.deltaScaled;
        }

        PendingLogEntry merge(PendingLogEntry next) {
            return new PendingLogEntry(
                    islandId, actorId, deltaScaled + next.deltaScaled, next.balanceAfterScaled,
                    source, pluginTag, "", next.timestampMs, window, count + next.count
            );
        }
    }

    private record MergeKey(UUID islandId, @Nullable UUID actorId, TxSource source, String pluginTag, long window) {}
    private record Ranking(List<TopBankEntry> top, Map<UUID, Integer> ranks) {}

    private final AetherSkyProvider api;
    private final DatabaseService db;
    private final Supplier<BankConfig> config;
    private final Supplier<EconomyLedgerService> ledgerSupplier;
    private final TableRepo<BankMetaRow, UUID> metaRepo;
    private final TableRepo<BankLedgerRow, Long> ledgerRepo;
    private final ConcurrentHashMap<UUID, Long> cachedCapacities = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<PendingLogEntry> logQueue = new ConcurrentLinkedQueue<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final AtomicBoolean rankingDirty = new AtomicBoolean(true);
    private volatile @Nullable BankConfig lastCapacityConfig;
    private volatile @Nullable BankGovernanceAndUpgrades governance;
    private volatile Ranking ranking = new Ranking(List.of(), Map.of());
    private volatile boolean open = true;

    public IslandBankServiceImpl(AetherSkyProvider api, Supplier<BankConfig> config) throws SQLException {
        this(api, config, () -> Bukkit.getServer() == null ? null : Bukkit.getServicesManager().load(EconomyLedgerService.class));
    }

    public IslandBankServiceImpl(AetherSkyProvider api, Supplier<BankConfig> config,
                                 Supplier<EconomyLedgerService> ledgerSupplier) throws SQLException {
        this.api = Objects.requireNonNull(api, "api");
        this.db = api.database();
        this.config = Objects.requireNonNull(config, "config");
        this.ledgerSupplier = Objects.requireNonNull(ledgerSupplier, "ledgerSupplier");
        this.metaRepo = db.repo(BankMetaRowTable.INSTANCE);
        this.ledgerRepo = db.repo(BankLedgerRowTable.INSTANCE);

        db.migrate("as_bank_v4_unified", List.of(SchemaMigration.of(1, tx -> tx.ensureTables(
                BankMetaRowTable.INSTANCE,
                BankLedgerRowTable.INSTANCE
        ))));
    }

    void attachGovernance(@Nullable BankGovernanceAndUpgrades governance) {
        this.governance = governance;
        invalidateAllCapacities();
    }

    @Nullable BankGovernanceAndUpgrades governance() {
        return governance;
    }

    @Nullable EconomyLedgerService ledger() {
        return ledgerSupplier.get();
    }

    public void invalidateCapacity(UUID islandId) {
        if (islandId != null) {
            cachedCapacities.remove(islandId);
            emitBankSpaceFreed(islandId);
        }
    }

    public void invalidateAllCapacities() {
        cachedCapacities.clear();
    }

    public void invalidate(UUID islandId) {
        if (islandId != null) {
            cachedCapacities.remove(islandId);
            rankingDirty.set(true);
        }
    }

    @Override
    public boolean isAvailable() {
        return open && config.get().enabled() && ledgerSupplier.get() != null;
    }

    @Override
    public long cachedBalanceScaled(UUID islandId) {
        if (islandId == null) return 0L;
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) return 0L;
        CurrencySpec primary = ledger.currencies().primary();
        long minor = ledger.balanceMinor(AccountId.island(islandId), primary.id());
        return MoneyMath128.scaleShift(minor, primary.scale(), SKY_SCALE, Rounding.FLOOR);
    }

    @Override
    public long transactionBalanceScaled(UUID islandId) {
        return cachedBalanceScaled(islandId);
    }

    @Override
    public long capacityScaled(Island island) {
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
        var owner = Bukkit.getServer() != null ? Bukkit.getPlayer(island.owner()) : null;
        int quota = api.quotas().resolveQuota(owner, island, "bank", "capacity", -1);
        long computed = quota < 0 ? tierCap : quota == 0 ? Long.MAX_VALUE : Math.max(tierCap, quota * MoneyMath.SCALE);
        cachedCapacities.put(island.id(), computed);
        return computed;
    }

    /** Single-transaction atomic PLAYER -> ISLAND manual deposit (M2-neutral). */
    public BankTxResult depositFromWallet(UUID islandId, UUID actorId, long amountScaled, long capScaled) {
        if (amountScaled <= 0L || capScaled < 0L) throw new IllegalArgumentException("Invalid deposit amount or cap");
        EconomyLedgerService ledger = requireLedger(islandId);
        if (ledger == null) return rejected(islandId, amountScaled, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, primary.scale());
        long capMinor = toMinorCap(capScaled, primary.scale(), primary.maxBalanceMinor());
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), TxChannel.ISLAND_BANK, "AetherSky", actorId,
                List.of(
                        new LedgerLeg(AccountId.player(actorId), primary.id(), -amountMinor, true, primary.maxBalanceMinor()),
                        new LedgerLeg(AccountId.island(islandId), primary.id(), amountMinor, false, capMinor)
                ),
                false, "manual_deposit"
        ));
        if (!receipt.success()) {
            return rejected(islandId, amountScaled, mapLedgerError(receipt.error(), true));
        }
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, amountScaled, newBalScaled, TxSource.MANUAL_DEPOSIT, "AetherSky", "", false);
        return new BankTxResult(true, amountScaled, newBalScaled, 0L, null);
    }

    /** Single-transaction atomic ISLAND -> PLAYER manual withdrawal (M2-neutral). */
    public BankTxResult withdrawToWallet(UUID islandId, UUID actorId, long amountScaled) {
        if (amountScaled <= 0L) throw new IllegalArgumentException("Invalid withdraw amount");
        EconomyLedgerService ledger = requireLedger(islandId);
        if (ledger == null) return rejected(islandId, 0L, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, primary.scale());
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), TxChannel.ISLAND_BANK, "AetherSky", actorId,
                List.of(
                        new LedgerLeg(AccountId.island(islandId), primary.id(), -amountMinor, true, primary.maxBalanceMinor()),
                        new LedgerLeg(AccountId.player(actorId), primary.id(), amountMinor, false, primary.maxBalanceMinor())
                ),
                false, "manual_withdraw"
        ));
        if (!receipt.success()) {
            return rejected(islandId, 0L, mapLedgerError(receipt.error(), false));
        }
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, -amountScaled, newBalScaled, TxSource.MANUAL_WITHDRAW, "AetherSky", "", true);
        return new BankTxResult(true, -amountScaled, newBalScaled, 0L, null);
    }

    /** Single-transaction atomic ISLAND -> all members dividend payout (M2-neutral). */
    public BankTxResult distributeDividendAtomic(UUID islandId, UUID actorId, Map<UUID, Long> sharesScaled, String note) {
        EconomyLedgerService ledger = requireLedger(islandId);
        if (ledger == null) return rejected(islandId, 0L, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long totalMinor = 0L;
        long totalScaled = 0L;
        List<LedgerLeg> recipientLegs = new ArrayList<>(sharesScaled.size());
        for (var e : sharesScaled.entrySet()) {
            long partScaled = e.getValue();
            if (partScaled <= 0L) continue;
            long partMinor = toMinor(partScaled, primary.scale());
            if (partMinor <= 0L) continue;
            totalMinor = MoneyMath.addClamped(totalMinor, partMinor);
            totalScaled = MoneyMath.addClamped(totalScaled, partScaled);
            recipientLegs.add(new LedgerLeg(AccountId.player(e.getKey()), primary.id(), partMinor, false, primary.maxBalanceMinor()));
        }
        if (totalMinor <= 0L || recipientLegs.isEmpty()) {
            return rejected(islandId, 0L, "invalid-amount");
        }
        List<LedgerLeg> legs = new ArrayList<>(recipientLegs.size() + 1);
        legs.add(new LedgerLeg(AccountId.island(islandId), primary.id(), -totalMinor, true, primary.maxBalanceMinor()));
        legs.addAll(recipientLegs);
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), TxChannel.ISLAND_DIVIDEND, "AetherSky", actorId, legs, false, note
        ));
        if (!receipt.success()) {
            return rejected(islandId, 0L, mapLedgerError(receipt.error(), false));
        }
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, -totalScaled, newBalScaled, TxSource.DIVIDEND, "AetherSky", note, true);
        return new BankTxResult(true, -totalScaled, newBalScaled, 0L, null);
    }

    /** Single-transaction atomic island deletion liquidation (refund to owner or burn to TAX_SINK). */
    public BankTxResult liquidateIsland(UUID islandId, UUID ownerId, boolean destroy) {
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) return rejected(islandId, 0L, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long balMinor = ledger.balanceMinor(AccountId.island(islandId), primary.id());
        if (balMinor <= 0L) {
            return new BankTxResult(true, 0L, 0L, 0L, null);
        }
        AccountId destination = destroy ? AccountId.taxSink("island_delete") : AccountId.player(ownerId);
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), TxChannel.ISLAND_LIQUIDATION, "AetherSky", ownerId,
                List.of(
                        new LedgerLeg(AccountId.island(islandId), primary.id(), -balMinor, true, primary.maxBalanceMinor()),
                        new LedgerLeg(destination, primary.id(), balMinor, false, Long.MAX_VALUE)
                ),
                false, destroy ? "delete:destroy" : "delete:refund"
        ));
        if (!receipt.success()) {
            return rejected(islandId, 0L, mapLedgerError(receipt.error(), false));
        }
        long balScaled = MoneyMath128.scaleShift(balMinor, primary.scale(), SKY_SCALE, Rounding.FLOOR);
        recordRoutedLedgerEntry(islandId, ownerId, -balScaled, 0L, TxSource.ISLAND_DELETE_LIQUIDATE, "AetherSky", "delete", true);
        cleanEmptyMeta(islandId);
        return new BankTxResult(true, -balScaled, 0L, 0L, null);
    }

    @Override
    public BankTxResult depositAtomic(UUID islandId, @Nullable UUID actorId, long amountScaled,
                                      TxSource source, String pluginTag, String note, long capScaled) {
        if (amountScaled < 0L || capScaled < 0L) throw new IllegalArgumentException("Negative deposit or capacity");
        if (amountScaled == 0L) return new BankTxResult(true, 0L, cachedBalanceScaled(islandId), 0L, null);
        boolean compensation = source == TxSource.REFUND || source == TxSource.ADMIN_ADJUST;
        EconomyLedgerService ledger = compensation ? ledgerSupplier.get() : requireLedger(islandId);
        if (ledger == null) return rejected(islandId, amountScaled, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long currentMinor = ledger.balanceMinor(AccountId.island(islandId), primary.id());
        long capMinor = toMinorCap(capScaled, primary.scale(), primary.maxBalanceMinor());
        long spaceMinor = capMinor == Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, capMinor - currentMinor);
        long amountMinor = toMinor(amountScaled, primary.scale());
        long acceptedMinor = Math.min(amountMinor, spaceMinor);
        if (acceptedMinor <= 0L) {
            return new BankTxResult(false, 0L, cachedBalanceScaled(islandId), amountScaled, "bank-cap-reached");
        }
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), mapChannel(source), safePlugin(pluginTag), actorId,
                List.of(
                        new LedgerLeg(AccountId.systemMint("island_bank"), primary.id(), -acceptedMinor, false, Long.MAX_VALUE),
                        new LedgerLeg(AccountId.island(islandId), primary.id(), acceptedMinor, false, capMinor)
                ),
                source == TxSource.ECOSYSTEM_DIRECT, note
        ));
        if (!receipt.success()) {
            return rejected(islandId, amountScaled, mapLedgerError(receipt.error(), true));
        }
        long acceptedScaled = MoneyMath128.scaleShift(acceptedMinor, primary.scale(), SKY_SCALE, Rounding.FLOOR);
        long overflowScaled = Math.max(0L, amountScaled - acceptedScaled);
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, acceptedScaled, newBalScaled, source, safePlugin(pluginTag), note, false);
        return new BankTxResult(true, acceptedScaled, newBalScaled, overflowScaled, null);
    }

    public BankTxResult depositExact(UUID islandId, @Nullable UUID actorId, long amountScaled, long capScaled,
                                     TxSource source, String pluginTag) {
        if (amountScaled < 0L || capScaled < 0L) throw new IllegalArgumentException("Negative deposit or capacity");
        if (amountScaled == 0L) return new BankTxResult(true, 0L, cachedBalanceScaled(islandId), 0L, null);
        EconomyLedgerService ledger = requireLedger(islandId);
        if (ledger == null) return rejected(islandId, amountScaled, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, primary.scale());
        long capMinor = toMinorCap(capScaled, primary.scale(), primary.maxBalanceMinor());
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), mapChannel(source), safePlugin(pluginTag), actorId,
                List.of(
                        new LedgerLeg(AccountId.systemMint("island_bank"), primary.id(), -amountMinor, false, Long.MAX_VALUE),
                        new LedgerLeg(AccountId.island(islandId), primary.id(), amountMinor, false, capMinor)
                ),
                false, ""
        ));
        if (!receipt.success()) {
            return rejected(islandId, amountScaled, mapLedgerError(receipt.error(), true));
        }
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, amountScaled, newBalScaled, source, safePlugin(pluginTag), "", false);
        return new BankTxResult(true, amountScaled, newBalScaled, 0L, null);
    }

    @Override
    public BankTxResult withdrawAtomic(UUID islandId, @Nullable UUID actorId, long amountScaled,
                                       TxSource source, String pluginTag, String note) {
        if (amountScaled < 0L) throw new IllegalArgumentException("Negative withdrawal");
        if (amountScaled == 0L) return new BankTxResult(true, 0L, cachedBalanceScaled(islandId), 0L, null);
        boolean compensation = source == TxSource.ISLAND_DELETE_LIQUIDATE || source == TxSource.ADMIN_ADJUST;
        EconomyLedgerService ledger = compensation ? ledgerSupplier.get() : requireLedger(islandId);
        if (ledger == null) return rejected(islandId, 0L, "economy-unavailable");
        CurrencySpec primary = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, primary.scale());
        TransferReceipt receipt = ledger.executeAtomic(new MultiLegTransfer(
                UUID.randomUUID(), mapChannel(source), safePlugin(pluginTag), actorId,
                List.of(
                        new LedgerLeg(AccountId.island(islandId), primary.id(), -amountMinor, true, primary.maxBalanceMinor()),
                        new LedgerLeg(AccountId.taxSink(source.name().toLowerCase(java.util.Locale.ROOT)), primary.id(), amountMinor, false, Long.MAX_VALUE)
                ),
                false, note
        ));
        if (!receipt.success()) {
            return rejected(islandId, 0L, mapLedgerError(receipt.error(), false));
        }
        long newBalScaled = cachedBalanceScaled(islandId);
        recordRoutedLedgerEntry(islandId, actorId, -amountScaled, newBalScaled, source, safePlugin(pluginTag), note, true);
        return new BankTxResult(true, -amountScaled, newBalScaled, 0L, null);
    }

    public BankTxResult setBalance(UUID islandId, @Nullable UUID actorId, long targetScaled) {
        if (targetScaled < 0L) throw new IllegalArgumentException("Negative balance");
        long current = cachedBalanceScaled(islandId);
        long diff = targetScaled - current;
        if (diff == 0L) {
            return new BankTxResult(true, 0L, current, 0L, null);
        }
        return diff > 0L
                ? depositExact(islandId, actorId, diff, Long.MAX_VALUE, TxSource.ADMIN_ADJUST, "AetherSky")
                : withdrawAtomic(islandId, actorId, -diff, TxSource.ADMIN_ADJUST, "AetherSky", "set");
    }

    /** Called internally and by {@link SkyIslandRoutingPolicyProvider#planExpense}/{@code planIncome} after commit. */
    void recordRoutedLedgerEntry(UUID islandId, @Nullable UUID actorId, long deltaScaled, long balanceAfterScaled,
                                 TxSource source, String pluginTag, String note, boolean freedSpace) {
        if (deltaScaled == 0L) return;
        long now = System.currentTimeMillis();
        BankConfig cfg = config.get();
        boolean coalescable = (source == TxSource.ECOSYSTEM_DIRECT || source == TxSource.SHOP_INCOME)
                && deltaScaled > 0L && cfg.coalesceMillis() > 0L && deltaScaled <= cfg.coalesceAmount();
        long window = coalescable ? now / cfg.coalesceMillis() : -1L;
        logQueue.add(new PendingLogEntry(
                islandId, actorId, deltaScaled, balanceAfterScaled, source,
                safePlugin(pluginTag), note == null ? "" : note, now, window, 1
        ));
        if (governance != null) {
            governance.recordContribution(islandId, actorId, source, deltaScaled);
        }
        rankingDirty.set(true);
        invalidatePlaceholders(islandId, actorId);
        if (freedSpace) {
            emitBankSpaceFreed(islandId);
        }
    }

    /** Periodic tiered interest & upkeep settlement against AetherEconomy. */
    public long applyMaintenance(Island island, long nowMs, long intervalMs, long capScaled, boolean payInterest,
                                 long firstTierLimitScaled, double firstRate, double excessRate, long maxInterestScaled,
                                 long upkeepTaxScaled, boolean carryDebt) throws SQLException {
        UUID islandId = island.id();
        BankMetaRow meta = metaRepo.findById(islandId).orElse(new BankMetaRow(islandId, 0L, 0L, 0L));
        if (meta.lastInterestMs() > 0L && nowMs - meta.lastInterestMs() < intervalMs) {
            return 0L;
        }
        long balScaled = cachedBalanceScaled(islandId);
        if (payInterest && balScaled > 0L) {
            long tier1 = Math.min(balScaled, firstTierLimitScaled);
            long tier2 = Math.max(0L, balScaled - firstTierLimitScaled);
            long interest = MoneyMath.addClamped(
                    MoneyMath.multiplyRate(tier1, firstRate),
                    MoneyMath.multiplyRate(tier2, excessRate)
            );
            if (maxInterestScaled > 0L) {
                interest = Math.min(interest, maxInterestScaled);
            }
            if (interest > 0L) {
                depositAtomic(islandId, null, interest, TxSource.INTEREST, "AetherSky", "interest", capScaled);
                balScaled = cachedBalanceScaled(islandId);
            }
        }
        long due = MoneyMath.addClamped(Math.max(0L, meta.upkeepDebt()), Math.max(0L, upkeepTaxScaled));
        long unpaid = 0L;
        if (due > 0L) {
            long payable = Math.min(balScaled, due);
            if (payable > 0L) {
                withdrawAtomic(islandId, null, payable, TxSource.UPKEEP_TAX, "AetherSky", "upkeep");
            }
            unpaid = due - payable;
        }
        long nextDebt = carryDebt ? unpaid : 0L;
        metaRepo.upsert(new BankMetaRow(islandId, nowMs, nextDebt, nowMs));
        return unpaid;
    }

    public void flush() throws SQLException {
        if (logQueue.isEmpty()) return;
        flushLock.lock();
        try {
            List<PendingLogEntry> drained = new ArrayList<>(FLUSH_BATCH_SIZE);
            PendingLogEntry entry;
            while ((entry = logQueue.poll()) != null) {
                drained.add(entry);
            }
            if (drained.isEmpty()) return;

            Map<MergeKey, PendingLogEntry> coalesced = new LinkedHashMap<>();
            List<PendingLogEntry> output = new ArrayList<>(drained.size());
            for (PendingLogEntry item : drained) {
                if (item.window() >= 0L) {
                    MergeKey key = new MergeKey(item.islandId(), item.actorId(), item.source(), item.pluginTag(), item.window());
                    coalesced.merge(key, item, PendingLogEntry::merge);
                } else {
                    output.add(item);
                }
            }
            output.addAll(coalesced.values());
            List<BankLedgerRow> rows = new ArrayList<>(output.size());
            for (PendingLogEntry item : output) {
                String finalNote = item.count() > 1 ? "Combined deposits x" + item.count() : item.note();
                rows.add(new BankLedgerRow(
                        0L, item.islandId(), item.actorId(), item.deltaScaled(), item.balanceAfterScaled(),
                        item.source(), item.pluginTag(), finalNote, item.timestampMs()
                ));
            }
            for (int i = 0; i < rows.size(); i += FLUSH_BATCH_SIZE) {
                List<BankLedgerRow> slice = rows.subList(i, Math.min(i + FLUSH_BATCH_SIZE, rows.size()));
                ledgerRepo.insertBatch(slice);
            }
        } finally {
            flushLock.unlock();
        }
    }

    public void pruneLedger() throws SQLException {
        BankConfig.Treasury t = config.get().settings().treasury();
        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(Math.max(1, t.ledgerRetentionDays()));
        db.transaction(tx -> {
            tx.delete(BankLedgerRowTable.INSTANCE).where(BankLedgerRowTable.CREATED_AT.lt(cutoff)).execute();
            return null;
        });
    }

    @Override
    public CompletableFuture<List<LedgerEntry>> queryLedger(UUID islandId, int page, int pageSize) {
        return queryLedger(islandId, page, pageSize, LedgerFilter.ALL, null);
    }

    public CompletableFuture<List<LedgerEntry>> queryLedger(UUID islandId, int page, int pageSize,
                                                            LedgerFilter filter, @Nullable UUID viewer) {
        int safePage = Math.max(1, page);
        int safeSize = Math.clamp(pageSize, 1, 100);
        return CompletableFuture.supplyAsync(() -> {
            try {
                flush();
                return db.read(s -> s.select(BankLedgerRowTable.INSTANCE)
                        .where(buildLedgerExpr(islandId, filter, viewer))
                        .orderBy(BankLedgerRowTable.ID, false)
                        .limit(safeSize)
                        .offset((safePage - 1) * safeSize)
                        .list().stream().map(IslandBankServiceImpl::toDomainLedger).toList());
            } catch (SQLException ex) {
                throw new RuntimeException(ex);
            }
        }, api.executors().io());
    }

    public CompletableFuture<List<LedgerEntry>> queryLedgerCursor(UUID islandId, long beforeId, int pageSize,
                                                                  LedgerFilter filter, @Nullable UUID viewer) {
        int safeSize = Math.clamp(pageSize, 1, 100);
        return CompletableFuture.supplyAsync(() -> {
            try {
                flush();
                SqlExpr<BankLedgerRow> expr = buildLedgerExpr(islandId, filter, viewer);
                if (beforeId > 0L) {
                    expr = expr.and(BankLedgerRowTable.ID.lt(beforeId));
                }
                SqlExpr<BankLedgerRow> finalExpr = expr;
                return db.read(s -> s.select(BankLedgerRowTable.INSTANCE)
                        .where(finalExpr)
                        .orderBy(BankLedgerRowTable.ID, false)
                        .limit(safeSize)
                        .list().stream().map(IslandBankServiceImpl::toDomainLedger).toList());
            } catch (SQLException ex) {
                throw new RuntimeException(ex);
            }
        }, api.executors().io());
    }

    public CompletableFuture<Long> dailyNet(UUID islandId) {
        long since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
        return CompletableFuture.supplyAsync(() -> {
            try {
                flush();
                return db.read(s -> s.select(BankLedgerRowTable.INSTANCE)
                        .where(BankLedgerRowTable.ISLAND_ID.eq(islandId).and(BankLedgerRowTable.CREATED_AT.gte(since)))
                        .sumLong(BankLedgerRowTable.DELTA_SCALED));
            } catch (SQLException ex) {
                throw new RuntimeException(ex);
            }
        }, api.executors().io());
    }

    public void refreshRanking() {
        if (!rankingDirty.compareAndSet(true, false)) return;
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) return;
        CurrencySpec primary = ledger.currencies().primary();
        var active = api.spatial().allActiveIslands();
        record Scored(UUID id, UUID owner, String name, long bal) {}
        List<Scored> scored = new ArrayList<>(active.size());
        for (Island isl : active) {
            long minor = ledger.balanceMinor(AccountId.island(isl.id()), primary.id());
            long scaled = MoneyMath128.scaleShift(minor, primary.scale(), SKY_SCALE, Rounding.FLOOR);
            if (scaled > 0L) {
                scored.add(new Scored(isl.id(), isl.owner(), isl.identity().name(), scaled));
            }
        }
        scored.sort(Comparator.comparingLong(Scored::bal).reversed().thenComparing(Scored::id));
        Map<UUID, Integer> ranks = new HashMap<>(scored.size() * 2);
        List<TopBankEntry> top = new ArrayList<>(Math.min(TOP_RANKING_SIZE, scored.size()));
        for (int i = 0; i < scored.size(); i++) {
            Scored s = scored.get(i);
            int rank = i + 1;
            ranks.put(s.id(), rank);
            if (rank <= TOP_RANKING_SIZE) {
                top.add(new TopBankEntry(rank, s.id(), s.owner(), s.name(), s.bal()));
            }
        }
        this.ranking = new Ranking(List.copyOf(top), Collections.unmodifiableMap(ranks));
    }

    @Override
    public List<TopBankEntry> topBalancesSnapshot() {
        return ranking.top();
    }

    @Override
    public int rankOf(UUID islandId) {
        return ranking.ranks().getOrDefault(islandId, 0);
    }

    private void cleanEmptyMeta(UUID islandId) {
        metaRepo.deleteByIdGroupedAsync(islandId);
        cachedCapacities.remove(islandId);
    }

    @Override
    public void close() {
        open = false;
        try {
            flush();
        } catch (SQLException ignored) {
        }
    }

    private @Nullable EconomyLedgerService requireLedger(UUID islandId) {
        if (!isAvailable() || api.spatial().getIslandById(islandId).isEmpty()) {
            return null;
        }
        return ledgerSupplier.get();
    }

    private void invalidatePlaceholders(UUID islandId, @Nullable UUID actorId) {
        var ph = api.placeholders();
        if (ph == null) return;
        ph.invalidateIsland(islandId, "bank");
        ph.invalidateGlobal("bank_top");
        api.spatial().getIslandById(islandId).ifPresent(isl -> ph.invalidatePlayer(isl.owner(), "bank"));
        if (actorId != null) {
            ph.invalidatePlayer(actorId, "bank");
        }
    }

    private void emitBankSpaceFreed(UUID islandId) {
        if (Bukkit.getServer() == null) return;
        Runnable fire = () -> Bukkit.getPluginManager().callEvent(new IslandBankSpaceFreedEvent(islandId));
        if (PaperRuntime.isCurrentThreadAsync()) {
            fire.run();
        } else if (api.plugin() != null) {
            Bukkit.getAsyncScheduler().runNow(api.plugin(), task -> fire.run());
        }
    }

    private BankTxResult rejected(UUID islandId, long overflow, String errorCode) {
        return new BankTxResult(false, 0L, cachedBalanceScaled(islandId), overflow, errorCode);
    }

    private static SqlExpr<BankLedgerRow> buildLedgerExpr(UUID islandId, LedgerFilter filter, @Nullable UUID viewer) {
        SqlExpr<BankLedgerRow> base = BankLedgerRowTable.ISLAND_ID.eq(islandId);
        return switch (filter) {
            case ALL -> base;
            case INCOME -> base.and(BankLedgerRowTable.DELTA_SCALED.gt(0L));
            case EXPENSE -> base.and(BankLedgerRowTable.DELTA_SCALED.lt(0L));
            case MACHINE -> base.and(BankLedgerRowTable.SOURCE.eq(TxSource.ECOSYSTEM_DIRECT)
                    .or(BankLedgerRowTable.SOURCE.eq(TxSource.TENANT_RENT)));
            case MINE -> viewer != null ? base.and(BankLedgerRowTable.ACTOR_ID.eq(viewer)) : base;
        };
    }

    private static LedgerEntry toDomainLedger(BankLedgerRow r) {
        return new LedgerEntry(r.id(), r.islandId(), r.actorId(), r.deltaScaled(), r.balanceAfter(),
                r.source(), r.pluginTag(), r.note(), r.createdAt());
    }

    private static TxChannel mapChannel(TxSource source) {
        return switch (source) {
            case MANUAL_DEPOSIT, MANUAL_WITHDRAW -> TxChannel.ISLAND_BANK;
            case ISLAND_UPGRADE -> TxChannel.ISLAND_UPGRADE;
            case ISLAND_BUFF_UPKEEP, UPKEEP_TAX -> TxChannel.ISLAND_UPKEEP;
            case INTEREST -> TxChannel.ISLAND_INTEREST;
            case DIVIDEND -> TxChannel.ISLAND_DIVIDEND;
            case TENANT_RENT -> TxChannel.TENANT_RENT;
            case ISLAND_DELETE_LIQUIDATE -> TxChannel.ISLAND_LIQUIDATION;
            case ADMIN_ADJUST -> TxChannel.ADMIN;
            case REFUND -> TxChannel.REFUND;
            default -> TxChannel.ISLAND_ACTION;
        };
    }

    private static String mapLedgerError(@Nullable EconomyError error, boolean deposit) {
        if (error == null) return "failed";
        return switch (error) {
            case CAPACITY -> "bank-cap-reached";
            case INSUFFICIENT_FUNDS -> deposit ? "wallet-transfer-failed" : "insufficient-funds";
            case DAILY_BUDGET_EXCEEDED -> "daily-budget-exceeded";
            default -> "failed";
        };
    }

    private static long toMinor(long amountScaled, int targetScale) {
        return MoneyMath128.scaleShift(amountScaled, SKY_SCALE, targetScale, Rounding.HALF_UP);
    }

    private static long toMinorCap(long capScaled, int targetScale, long maxMinor) {
        if (capScaled == Long.MAX_VALUE) return maxMinor;
        return Math.min(MoneyMath128.scaleShift(capScaled, SKY_SCALE, targetScale, Rounding.FLOOR), maxMinor);
    }

    private static String safePlugin(@Nullable String pluginTag) {
        return pluginTag == null || pluginTag.isBlank() ? "AetherSky" : pluginTag;
    }
}
