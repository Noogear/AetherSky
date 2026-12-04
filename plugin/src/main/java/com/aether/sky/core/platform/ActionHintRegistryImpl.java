package com.aether.sky.core.platform;

import com.aether.sky.api.hint.ActionHintRegistry;
import org.bukkit.NamespacedKey;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe {@link ActionHintRegistry} implementation aggregating pre-execution hints
 * from all registered addons.
 */
public final class ActionHintRegistryImpl implements ActionHintRegistry {

    private record Entry(String ownerAddonId, HintProvider provider) {
    }

    private final ConcurrentHashMap<NamespacedKey, CopyOnWriteArrayList<Entry>> byAction = new ConcurrentHashMap<>();

    @Override
    public AutoCloseable register(NamespacedKey actionKey, String ownerAddonId, HintProvider provider) {
        Objects.requireNonNull(actionKey, "actionKey");
        Objects.requireNonNull(provider, "provider");
        String owner = (ownerAddonId == null || ownerAddonId.isBlank()) ? "core" : ownerAddonId.trim();
        Entry entry = new Entry(owner, provider);
        byAction.computeIfAbsent(actionKey, k -> new CopyOnWriteArrayList<>()).add(entry);
        return () -> {
            CopyOnWriteArrayList<Entry> list = byAction.get(actionKey);
            if (list != null) {
                list.remove(entry);
            }
        };
    }

    @Override
    public int unregisterAll(String ownerAddonId) {
        if (ownerAddonId == null || ownerAddonId.isBlank()) {
            return 0;
        }
        int removed = 0;
        for (CopyOnWriteArrayList<Entry> list : byAction.values()) {
            int before = list.size();
            list.removeIf(e -> ownerAddonId.equals(e.ownerAddonId()));
            removed += (before - list.size());
        }
        return removed;
    }

    @Override
    public List<ActionHint> collect(ActionContext context) {
        Objects.requireNonNull(context, "context");
        CopyOnWriteArrayList<Entry> list = byAction.get(context.actionKey());
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        List<ActionHint> out = new ArrayList<>(list.size());
        for (Entry e : list) {
            try {
                ActionHint hint = e.provider().evaluate(context);
                if (hint != null) {
                    out.add(hint);
                }
            } catch (Throwable ignored) {
            }
        }
        return List.copyOf(out);
    }
}
