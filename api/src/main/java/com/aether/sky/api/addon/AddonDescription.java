package com.aether.sky.api.addon;

import org.bukkit.permissions.PermissionDefault;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        List<String> authors,
        Map<String, PermissionDeclaration> permissions
) {
    public record PermissionDeclaration(
            PermissionDefault defaultValue,
            String description,
            List<String> bundles,
            Map<String, Boolean> children
    ) {
        public PermissionDeclaration {
            defaultValue = defaultValue != null ? defaultValue : PermissionDefault.OP;
            description = description != null ? description : "";
            bundles = bundles != null ? List.copyOf(bundles) : List.of();
            if (children == null || children.isEmpty()) {
                children = Map.of();
            } else {
                var copy = new LinkedHashMap<String, Boolean>(children.size());
                children.forEach((k, v) -> copy.put(Objects.requireNonNull(k, "child"), Objects.requireNonNull(v, "value")));
                children = Collections.unmodifiableMap(copy);
            }
        }
    }

    public AddonDescription(
            String id,
            String name,
            String version,
            String apiVersion,
            String mainClass,
            List<String> depend,
            List<String> softDepend,
            List<String> authors
    ) {
        this(id, name, version, apiVersion, mainClass, depend, softDepend, authors, Map.of());
    }

    public AddonDescription {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        apiVersion = apiVersion != null ? apiVersion : "1.0";
        mainClass = mainClass != null ? mainClass : "";
        depend = depend != null ? List.copyOf(depend) : List.of();
        softDepend = softDepend != null ? List.copyOf(softDepend) : List.of();
        authors = authors != null ? List.copyOf(authors) : List.of();
        if (permissions == null || permissions.isEmpty()) {
            permissions = Map.of();
        } else {
            var copy = new LinkedHashMap<String, PermissionDeclaration>(permissions.size());
            permissions.forEach((k, v) -> copy.put(Objects.requireNonNull(k, "node"), Objects.requireNonNull(v, "declaration")));
            permissions = Collections.unmodifiableMap(copy);
        }
    }
}
