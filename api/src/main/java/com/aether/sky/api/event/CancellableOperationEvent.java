package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.extension.OperationResult;
import com.aether.sky.api.island.SkyErrorCodes;
import net.kyori.adventure.text.Component;
import org.bukkit.event.Cancellable;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared contract for cancellable pre-operation events carrying structured attribution
 * ({@code deniedBySource}, {@link ErrorCode}, params, reason) and mutable operation attributes
 * (such as economy transaction receipts or resolved blueprint metadata) passed to post/failure events.
 */
public interface CancellableOperationEvent extends Cancellable {

    UUID operationId();

    void cancel(@Nullable String sourceAddonId, ErrorCode errorCode, Map<String, String> params, @Nullable Component reason);

    default void cancel(@Nullable String sourceAddonId, ErrorCode errorCode, @Nullable Component reason) {
        cancel(sourceAddonId, errorCode, Map.of(), reason);
    }

    default void cancel(@Nullable String sourceAddonId, ErrorCode errorCode) {
        cancel(sourceAddonId, errorCode, Map.of(), null);
    }

    @Nullable String deniedBySource();

    @Nullable ErrorCode errorCode();

    Map<String, String> errorParams();

    @Nullable Component cancelReason();

    Map<String, Object> attributes();

    void putAttribute(String key, Object value);

    default <T> Optional<T> attribute(String key, Class<T> type) {
        Object raw = attributes().get(key);
        return type.isInstance(raw) ? Optional.of(type.cast(raw)) : Optional.empty();
    }

    default <T> OperationResult<T> toCancelledResult() {
        ErrorCode code = errorCode() != null ? errorCode() : SkyErrorCodes.CANCELLED;
        return OperationResult.fail(code, deniedBySource(), errorParams(), cancelReason());
    }
}
