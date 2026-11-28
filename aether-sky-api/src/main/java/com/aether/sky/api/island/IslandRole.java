package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

public record IslandRole(
        UUID id,
        String name,
        int priority,
        @Nullable UUID linkedTemplateId
) {
    public IslandRole {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
