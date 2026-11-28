package com.aether.sky.core.addon;

import com.aether.sky.api.addon.AddonDescription;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure Kahn's topological sorter for {@link AddonDescription} dependencies, detecting missing hard
 * dependencies and dependency cycles cleanly.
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
        Map<String, AddonDescription> byId = new LinkedHashMap<>();
        Map<String, String> rejected = new LinkedHashMap<>();
        for (AddonDescription d : inputs) {
            if (byId.containsKey(d.id())) {
                rejected.put(d.id(), "Duplicate addon id '" + d.id() + "'");
                continue;
            }
            byId.put(d.id(), d);
        }

        // Iteratively prune addons with missing hard dependencies (supports transitive pruning)
        boolean pruned;
        do {
            pruned = false;
            for (String id : List.copyOf(byId.keySet())) {
                AddonDescription desc = byId.get(id);
                for (String dep : desc.depend()) {
                    if (!byId.containsKey(dep)) {
                        byId.remove(id);
                        rejected.put(id, "Missing required dependency '" + dep + "'");
                        pruned = true;
                        break;
                    }
                }
            }
        } while (pruned);

        Map<String, Set<String>> dependents = new HashMap<>();
        Map<String, Integer> inDegree = new HashMap<>();
        for (String id : byId.keySet()) {
            dependents.put(id, new LinkedHashSet<>());
            inDegree.put(id, 0);
        }

        for (AddonDescription desc : byId.values()) {
            Set<String> edges = new LinkedHashSet<>(desc.depend());
            for (String soft : desc.softDepend()) {
                if (byId.containsKey(soft)) {
                    edges.add(soft);
                }
            }
            for (String dep : edges) {
                if (!dep.equals(desc.id()) && dependents.get(dep).add(desc.id())) {
                    inDegree.merge(desc.id(), 1, Integer::sum);
                }
            }
        }

        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> e : inDegree.entrySet()) {
            if (e.getValue() == 0) {
                queue.add(e.getKey());
            }
        }

        List<AddonDescription> ordered = new ArrayList<>(byId.size());
        while (!queue.isEmpty()) {
            String current = queue.poll();
            ordered.add(byId.get(current));
            for (String next : dependents.get(current)) {
                int deg = inDegree.merge(next, -1, Integer::sum);
                if (deg == 0) {
                    queue.add(next);
                }
            }
        }

        if (ordered.size() < byId.size()) {
            Set<String> resolved = new LinkedHashSet<>();
            for (AddonDescription d : ordered) {
                resolved.add(d.id());
            }
            for (String id : byId.keySet()) {
                if (!resolved.contains(id)) {
                    rejected.put(id, "Cyclic dependency involving '" + id + "'");
                }
            }
        }

        return new SortResult(List.copyOf(ordered), Map.copyOf(rejected));
    }
}
