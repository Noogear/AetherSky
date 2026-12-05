package com.aether.sky.api.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class MoneyMath {
    public static final long SCALE = 100L;

    private MoneyMath() {}

    public static long toScaled(double amount) {
        if (Double.isNaN(amount) || amount < 0) {
            throw new IllegalArgumentException("Invalid monetary amount: " + amount);
        }
        double scaled = amount * SCALE;
        if (scaled >= Long.MAX_VALUE) return Long.MAX_VALUE;
        return Math.abs(scaled - Math.floor(scaled) - 0.5) <= Math.ulp(scaled)
                ? BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
                : Math.round(scaled);
    }

    public static double fromScaled(long amount) {
        return (double) amount / SCALE;
    }

    public static BigDecimal decimal(long amount) {
        return BigDecimal.valueOf(amount, 2);
    }

    public static long multiplyRate(long amount, double rate) {
        if (amount < 0 || !Double.isFinite(rate) || rate < 0) {
            throw new IllegalArgumentException("Invalid monetary rate or amount");
        }
        double product = amount * rate;
        if (product >= Long.MAX_VALUE) return Long.MAX_VALUE;
        if (amount >= (1L << 52) || Math.abs(product - Math.floor(product) - 0.5) <= Math.ulp(product)) {
            return BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(rate))
                    .setScale(0, RoundingMode.HALF_UP).min(BigDecimal.valueOf(Long.MAX_VALUE)).longValueExact();
        }
        return Math.round(product);
    }

    public static long addClamped(long first, long second) {
        return first > Long.MAX_VALUE - second ? Long.MAX_VALUE : first + second;
    }
}
