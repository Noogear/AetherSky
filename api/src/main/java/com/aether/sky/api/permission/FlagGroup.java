package com.aether.sky.api.permission;

import com.aether.registry.SchemaDescriptor;
import org.bukkit.NamespacedKey;

import java.util.Objects;

/**
 * Logical grouping for permissions and settings used for UI/command presentation and bulk toggling.
 * Groups do not affect runtime permission evaluation precedence.
 */
public record FlagGroup(
        NamespacedKey id,
        String displayKey,
        int order,
        boolean builtIn
) implements SchemaDescriptor.Described {

    public FlagGroup {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayKey, "displayKey");
    }

    public static FlagGroup of(NamespacedKey id, String displayKey, int order) {
        return new FlagGroup(id, displayKey, order, false);
    }

    @Override
    public SchemaDescriptor schema() {
        return SchemaDescriptor.builder(id.asString())
                .category("sky_flag_group")
                .owner(id.namespace())
                .meta("displayKey", displayKey)
                .meta("order", order)
                .meta("builtIn", builtIn)
                .build();
    }
}
