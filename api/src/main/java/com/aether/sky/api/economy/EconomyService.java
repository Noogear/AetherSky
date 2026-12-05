package com.aether.sky.api.economy;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SkyErrorCodes;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public interface EconomyService {
    EconomyService NOOP = new EconomyService() {
        @Override public boolean isAvailable() { return false; }
        @Override public boolean isFailClosed() { return false; }
        @Override public String providerName() { return "NONE"; }
        @Override public ChargeResult preview(ChargeRequest request) { return new ChargeResult(ChargeStatus.FREE, null, ""); }
        @Override public ChargeResult charge(ChargeRequest request) { return preview(request); }
        @Override public void refund(@Nullable ChargeReceipt receipt, String reason) {}
        @Override public long balanceScaled(UUID playerId) { return 0; }
        @Override public boolean hasScaled(UUID playerId, long amount) { return amount == 0; }
        @Override public boolean withdrawScaled(UUID playerId, long amount) { return amount == 0; }
        @Override public boolean depositScaled(UUID playerId, long amount) { return amount == 0; }
        @Override public String formatScaled(long amount) { return MoneyMath.decimal(amount).toPlainString(); }
    };


    enum ChargeTarget {
        ACTOR,
        OWNER,
        BANK_ONLY,
        BANK_FIRST_THEN_ACTOR,
        BANK_FIRST_THEN_OWNER,
        PERSONAL_FIRST_THEN_BANK
    }

    record ChargeRequest(
            String reasonCode,
            @Nullable Island island,
            @Nullable UUID actorId,
            @Nullable UUID fallbackOwnerId,
            long amountScaled,
            @Nullable ChargeTarget targetOverride,
            boolean adminBypass,
            boolean checkActorBypassPerm,
            @Nullable String extraBypassPermission
    ) {
        public static ChargeRequest forAction(String reason, @Nullable Island island, @Nullable UUID actor, double amount) {
            return new ChargeRequest(reason, island, actor, null, MoneyMath.toScaled(amount), null, false, true, null);
        }
    }

    record ChargeReceipt(
            String reasonCode,
            @Nullable UUID islandId,
            @Nullable UUID actorId,
            long bankChargedScaled,
            @Nullable UUID personalPayerId,
            long personalChargedScaled
    ) {
        public boolean hasCharge() { return bankChargedScaled > 0L || personalChargedScaled > 0L; }
        public long totalScaled() { return bankChargedScaled + personalChargedScaled; }
    }

    enum ChargeStatus {
        FREE,
        CHARGED,
        INSUFFICIENT_FUNDS,
        BANK_NO_PERMISSION,
        ECONOMY_UNAVAILABLE,// fail-closed 模式下经济服务离线
        FAILED
    }

    record ChargeResult(ChargeStatus status, @Nullable ChargeReceipt receipt, String formattedRequired) {
        public ErrorCode errorCode() {
            return switch (status) {
                case INSUFFICIENT_FUNDS -> SkyErrorCodes.INSUFFICIENT_FUNDS;
                case BANK_NO_PERMISSION -> SkyErrorCodes.BANK_NO_PERMISSION;
                case ECONOMY_UNAVAILABLE -> SkyErrorCodes.ECONOMY_UNAVAILABLE;
                default -> SkyErrorCodes.INTERNAL_ERROR;
            };
        }

        public boolean isOk() { return status == ChargeStatus.FREE || status == ChargeStatus.CHARGED; }
    }

    boolean isAvailable();
    boolean isFailClosed();
    String providerName();
    ChargeResult charge(ChargeRequest request);
    void refund(@Nullable ChargeReceipt receipt, String rollbackReason);
    ChargeResult preview(ChargeRequest request);

    default boolean canAfford(ChargeRequest request) {
        return preview(request).isOk();
    }

    default boolean isVaultHookEnabled() { return true; }

    default boolean isProxyActive() { return false; }
    long balanceScaled(UUID playerId);
    boolean hasScaled(UUID playerId, long amountScaled);
    boolean withdrawScaled(UUID playerId, long amountScaled);
    boolean depositScaled(UUID playerId, long amountScaled);
    String formatScaled(long amountScaled);
}
