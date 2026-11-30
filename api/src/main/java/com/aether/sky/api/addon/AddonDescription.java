package com.aether.sky.api.addon;

import java.util.List;
import java.util.Objects;

/**
 * Metadata parsed from {@code addon.yml} (or provided when registering an external Paper plugin addon).
 */
public record AddonDescription(
        String id,
        String name,
        String version,
        String apiVersion,
        String mainClass,
        List<String> depend,
        List<String> softDepend,
        List<String> authors
) {
    public AddonDescription {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        apiVersion = apiVersion != null ? apiVersion : "1.0";
        mainClass = mainClass != null ? mainClass : "";
        depend = depend != null ? List.copyOf(depend) : List.of();
        softDepend = softDepend != null ? List.copyOf(softDepend) : List.of();
        authors = authors != null ? List.copyOf(authors) : List.of();
    }
}
