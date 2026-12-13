package com.aether.sky.core.addon;

import com.aether.extension.DependencyGraphSorter;
import com.aether.sky.api.addon.AddonDescription;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AddonTopologicalSortTest {

    private static AddonDescription desc(String id, List<String> depend, List<String> soft) {
        return new AddonDescription(id, id, "1.0", "1.0", "com.example.Main", depend, soft, List.of());
    }

    @Test
    void sortsTransitiveAndSoftDependenciesAndDetectsCyclesAndMissingDeps() {
        var a = desc("core-gm", List.of(), List.of());
        var b = desc("missions", List.of("core-gm"), List.of());
        var c = desc("missions-ui", List.of("missions"), List.of("bank"));
        var d = desc("bank", List.of("core-gm"), List.of());
        var broken = desc("broken-ext", List.of("missing-dep"), List.of());
        var transitiveBroken = desc("broken-child", List.of("broken-ext"), List.of());
        var cyc1 = desc("cyc-a", List.of("cyc-b"), List.of());
        var cyc2 = desc("cyc-b", List.of("cyc-a"), List.of());

        // Deliberately pass in reverse order
        DependencyGraphSorter.SortResult<AddonDescription> result = DependencyGraphSorter.sort(
                List.of(c, b, d, a, transitiveBroken, broken, cyc1, cyc2),
                AddonDescription::id, AddonDescription::depend, AddonDescription::softDepend,
                java.util.Set.of(), null
        );

        List<String> order = result.ordered().stream().map(AddonDescription::id).toList();
        assertEquals(List.of("core-gm", "missions", "bank", "missions-ui").size(), order.size());
        assertTrue(order.indexOf("core-gm") < order.indexOf("missions"));
        assertTrue(order.indexOf("core-gm") < order.indexOf("bank"));
        assertTrue(order.indexOf("missions") < order.indexOf("missions-ui"));
        assertTrue(order.indexOf("bank") < order.indexOf("missions-ui"));

        assertTrue(result.rejectedWithReason().containsKey("broken-ext"));
        assertTrue(result.rejectedWithReason().containsKey("broken-child"));
        assertTrue(result.rejectedWithReason().containsKey("cyc-a"));
        assertTrue(result.rejectedWithReason().containsKey("cyc-b"));
    }
    @Test
    void prefersReadyGameModesWhileStillWaitingForTheirDependencies() {
        var freeMode = desc("mode-free", List.of(), List.of());
        var dependentMode = desc("mode-bank", List.of(), List.of("bank"));
        var bank = desc("bank", List.of("ui"), List.of());
        var ui = desc("ui", List.of(), List.of());
        var order = DependencyGraphSorter.sort(
                List.of(bank, dependentMode, ui, freeMode),
                AddonDescription::id, AddonDescription::depend, AddonDescription::softDepend,
                java.util.Set.of(),
                java.util.Comparator.comparing(d -> !d.id().startsWith("mode-"))).ordered();
        assertEquals(List.of(freeMode, ui, bank, dependentMode), order);
    }
}
