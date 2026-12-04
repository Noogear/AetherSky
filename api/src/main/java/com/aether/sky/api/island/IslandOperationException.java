package com.aether.sky.api.island;

import com.aether.extension.ErrorCode;
import com.aether.extension.OperationResult;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Typed runtime exception wrapping a failed {@link OperationResult} so callers using unwrap/exception
 * style retain full {@link ErrorCode}, {@code deniedBySource}, parameter map, and reason metadata.
 */
public final class IslandOperationException extends RuntimeException {

    private final OperationResult<?> result;

    public IslandOperationException(OperationResult<?> result) {
        this(result, null);
    }

    public IslandOperationException(OperationResult<?> result, @Nullable Throwable cause) {
        super(formatMessage(Objects.requireNonNull(result, "result")), cause);
        this.result = result;
    }

    public OperationResult<?> result() {
        return result;
    }

    public @Nullable ErrorCode errorCode() {
        return result.errorCode();
    }

    public @Nullable String deniedBySource() {
        return result.deniedBySource();
    }

    public @Nullable Component customReason() {
        return result.customReason();
    }

    private static String formatMessage(OperationResult<?> r) {
        String code = r.errorCode() != null ? r.errorCode().asString() : "aethersky:unknown";
        String detail = r.paramString("detail");
        StringBuilder sb = new StringBuilder(code);
        if (detail != null && !detail.isBlank()) {
            sb.append(':').append(detail);
        }
        if (r.deniedBySource() != null) {
            sb.append(" [by=").append(r.deniedBySource()).append(']');
        }
        return sb.toString();
    }
}
