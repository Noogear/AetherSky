package com.aether.sky.core.economy;

import com.aether.economy.ledger.CurrencyId;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.MoneyMath128;
import com.aether.economy.MoneyMath128.Rounding;
import com.aether.economy.ledger.TxChannel;
import com.aether.economy.pricing.PricingEngineSPI;
import com.aether.item.ItemComponents;
import com.aether.item.LocalItemPriceTable;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.core.config.PricingConfig;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Low-priority fallback {@link PricingEngineSPI} backed by AetherSky's static {@code pricing.yml}.
 * Overridden automatically at {@code ServicePriority.High} whenever {@code AetherShop} is installed.
 */
public final class StaticPricingEngine implements PricingEngineSPI {
    private static final CurrencyId DEFAULT_CURRENCY = new CurrencyId(0, "coins");

    private final Supplier<EconomyLedgerService> ledgerSupplier;
    private final AtomicLong epoch = new AtomicLong(1L);
    private volatile LocalItemPriceTable table;

    public StaticPricingEngine(PricingConfig initialConfig, Supplier<EconomyLedgerService> ledgerSupplier) {
        this.ledgerSupplier = Objects.requireNonNull(ledgerSupplier, "ledgerSupplier");
        this.table = initialConfig == null ? LocalItemPriceTable.EMPTY : initialConfig.compile();
    }

    public void reload(PricingConfig nextConfig) {
        this.table = nextConfig == null ? LocalItemPriceTable.EMPTY : nextConfig.compile();
        this.epoch.incrementAndGet();
    }

    @Override
    public long priceEpoch() {
        return epoch.get();
    }

    @Override
    public MarginalBatchQuote quoteBatch(TradeSide side, TxChannel channel, @Nullable UUID actorUuid, List<MarginalItem> items) {
        long captured = epoch.get();
        if (items == null || items.isEmpty() || side != TradeSide.SELL) {
            return new MarginalBatchQuote(UUID.randomUUID(), side, channel, captured, List.of(), 0L, Map.of());
        }
        LocalItemPriceTable current = this.table;
        if (current.isEmpty()) {
            return new MarginalBatchQuote(UUID.randomUUID(), side, channel, captured, List.of(), 0L, Map.of());
        }
        EconomyLedgerService ledger = ledgerSupplier.get();
        CurrencySpec primarySpec = ledger != null ? ledger.currencies().primary() : null;
        CurrencyId currencyId = primarySpec != null ? primarySpec.id() : DEFAULT_CURRENCY;
        int targetScale = primarySpec != null ? primarySpec.scale() : 2;

        List<MarginalLineQuote> lines = new ArrayList<>(items.size());
        long totalMinor = 0L;
        for (MarginalItem item : items) {
            if (item == null || item.quantity() <= 0 || ItemComponents.isAir(item.prototype().getType())) {
                continue;
            }
            long unitScaled = Math.round(current.unitPriceDouble(item.prototype()));
            if (unitScaled <= 0L) {
                continue;
            }
            long unitMinor = MoneyMath128.scaleShift(unitScaled, 2, targetScale, Rounding.FLOOR);
            if (unitMinor <= 0L) {
                continue;
            }
            long lineMinor = item.quantity() > Long.MAX_VALUE / unitMinor ? Long.MAX_VALUE : unitMinor * item.quantity();
            totalMinor = MoneyMath.addClamped(totalMinor, lineMinor);
            lines.add(new MarginalLineQuote(
                    item.slot(),
                    item.prototype().getType().name(),
                    currencyId,
                    item.quantity(),
                    lineMinor,
                    0L,
                    lineMinor,
                    null,
                    0L
            ));
        }
        Map<CurrencyId, Long> totals = totalMinor > 0L ? Map.of(currencyId, totalMinor) : Map.of();
        return new MarginalBatchQuote(UUID.randomUUID(), side, channel, captured, lines, totalMinor, totals);
    }

    @Override
    public void commitTrade(TradeCommit commit) {
        // Static pricing table has no dynamic liquidity pool state to mutate.
    }
}
