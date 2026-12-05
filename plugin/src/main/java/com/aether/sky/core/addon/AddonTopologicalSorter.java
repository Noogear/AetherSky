package com.aether.sky.core.addon;

import com.aether.extension.DependencyGraphSorter;
import com.aether.sky.api.addon.AddonDescription;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kahn topological sorter for {@link AddonDescription} dependencies delegating to
 * {@link DependencyGraphSorter} in {@code aether-extension}.
 */
public final class AddonTopologicalSorter {

    public record SortResult(
            List<AddonDescription> ordered,
            Map<String, String> rejectedWithReason
    ) {
    }

    private AddonTopologicalSorter() {
    }

    public static SortResult sort(Collection<AddonDescription> inputs) {
        return sort(inputs, Set.of());
    }

    public static SortResult sort(Collection<AddonDescription> inputs, Set<String> externalAvailableIds) {
        return sort(inputs, externalAvailableIds, null);
    }

    public static SortResult sort(Collection<AddonDescription> inputs, Set<String> externalAvailableIds,
                                  java.util.Comparator<AddonDescription> readyOrder) {
        DependencyGraphSorter.SortResult<AddonDescription> res = DependencyGraphSorter.sort(
                inputs,
                AddonDescription::id,
                AddonDescription::depend,
                AddonDescription::softDepend,
                externalAvailableIds, readyOrder
        );
        return new SortResult(res.ordered(), res.rejectedWithReason());
    }
}
