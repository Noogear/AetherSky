package com.aether.sky.addon.ui.api;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Declarative button contributed by a feature or gamemode addon into a host menu slot
 * (either pinned via {@code extension: '@ext:<id>'} or flowed via {@code source: extensions}).
 */
public record PanelButton(
        String id,
        String ownerAddonId,
        int priority,
        @Nullable String visibleIf,
        Function<UiSessionContext, @Nullable PanelIcon> displaySupplier,
        @Nullable Consumer<UiActionContext> clickHandler,
        @Nullable BiPredicate<Player, UiSessionContext> visibilityPredicate
) {
    public PanelButton {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displaySupplier, "displaySupplier");
        ownerAddonId = (ownerAddonId == null || ownerAddonId.isBlank()) ? "core" : ownerAddonId.trim();
        if (visibleIf != null && visibleIf.isBlank()) {
            visibleIf = null;
        }
    }

    public static PanelButton of(
            String id,
            String ownerAddonId,
            int priority,
            Function<UiSessionContext, @Nullable PanelIcon> displaySupplier,
            @Nullable Consumer<UiActionContext> clickHandler
    ) {
        return new PanelButton(id, ownerAddonId, priority, null, displaySupplier, clickHandler, null);
    }
}
