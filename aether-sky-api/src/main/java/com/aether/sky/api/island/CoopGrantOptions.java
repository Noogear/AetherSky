package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.UUID;

/**
 * Options for granting temporary {@link IslandCoop} access.
 * Any {@code null} component inherits the server-configured default from core {@code coop} config.
 */
public record CoopGrantOptions(
        @Nullable UUID templateId,
        @Nullable Duration duration,
        @Nullable Boolean revokeOnOwnerOffline,
        @Nullable Boolean revokeOnAllMembersOffline,
        @Nullable Boolean revokeOnCoopOffline
) {

    public CoopGrantOptions(
            @Nullable UUID templateId,
            @Nullable Duration duration,
            @Nullable Boolean revokeOnOwnerOffline,
            @Nullable Boolean revokeOnCoopOffline
    ) {
        this(templateId, duration, revokeOnOwnerOffline, null, revokeOnCoopOffline);
    }

    public static final CoopGrantOptions DEFAULTS = new CoopGrantOptions(null, null, null, null, null);
}
