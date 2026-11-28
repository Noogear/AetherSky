package com.aether.sky.core.permission;

import com.aether.sky.api.permission.TriState;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Immutable copy-on-write 2-bit bitset storing {@link TriState} values per dense flag ID
 * ({@code 00=INHERIT, 01=ALLOW, 10=DENY}) for lock-free concurrent reads on Folia.
 */
public final class TriStateBitSet {

    public static final TriStateBitSet EMPTY = new TriStateBitSet(new long[0]);

    private final long[] words;

    private TriStateBitSet(long[] words) {
        this.words = words;
    }

    public static TriStateBitSet fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return EMPTY;
        }
        int wordCount = (bytes.length + 7) / 8;
        long[] words = new long[wordCount];
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < wordCount; i++) {
            if (buf.remaining() >= 8) {
                words[i] = buf.getLong();
            } else {
                long v = 0L;
                int shift = 0;
                while (buf.hasRemaining()) {
                    v |= (buf.get() & 0xFFL) << shift;
                    shift += 8;
                }
                words[i] = v;
            }
        }
        return trim(words);
    }

    public byte[] toBytes() {
        if (words.length == 0) {
            return new byte[0];
        }
        ByteBuffer buf = ByteBuffer.allocate(words.length * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (long w : words) {
            buf.putLong(w);
        }
        return buf.array();
    }

    public TriState get(int id) {
        if (id < 0) {
            return TriState.INHERIT;
        }
        int wordIdx = id >>> 5;
        if (wordIdx >= words.length) {
            return TriState.INHERIT;
        }
        int shift = (id & 31) << 1;
        int code = (int) ((words[wordIdx] >>> shift) & 0x3L);
        return TriState.fromCode(code);
    }

    public TriStateBitSet with(int id, TriState state) {
        if (id < 0) {
            throw new IllegalArgumentException("id must be >= 0");
        }
        int wordIdx = id >>> 5;
        int shift = (id & 31) << 1;
        long mask = 0x3L << shift;
        long newBits = ((long) state.code()) << shift;

        int newLen = Math.max(words.length, wordIdx + 1);
        long[] next = Arrays.copyOf(words, newLen);
        next[wordIdx] = (next[wordIdx] & ~mask) | newBits;
        return trim(next);
    }

    /**
     * Returns a new bitset where {@code this} overrides {@code base} for every non-{@link TriState#INHERIT} slot.
     */
    public TriStateBitSet overlayOver(TriStateBitSet base) {
        if (this.words.length == 0) {
            return base;
        }
        if (base.words.length == 0) {
            return this;
        }
        int len = Math.max(this.words.length, base.words.length);
        long[] result = new long[len];
        for (int w = 0; w < len; w++) {
            long top = w < this.words.length ? this.words[w] : 0L;
            long low = w < base.words.length ? base.words[w] : 0L;
            long combined = 0L;
            for (int slot = 0; slot < 32; slot++) {
                int shift = slot << 1;
                long tCode = (top >>> shift) & 0x3L;
                long chosen = (tCode != 0L) ? tCode : ((low >>> shift) & 0x3L);
                combined |= (chosen << shift);
            }
            result[w] = combined;
        }
        return trim(result);
    }

    public boolean isEmpty() {
        return words.length == 0;
    }

    private static TriStateBitSet trim(long[] raw) {
        int lastNonZero = raw.length - 1;
        while (lastNonZero >= 0 && raw[lastNonZero] == 0L) {
            lastNonZero--;
        }
        if (lastNonZero < 0) {
            return EMPTY;
        }
        if (lastNonZero == raw.length - 1) {
            return new TriStateBitSet(raw);
        }
        return new TriStateBitSet(Arrays.copyOf(raw, lastNonZero + 1));
    }
}
