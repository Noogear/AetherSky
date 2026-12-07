package com.aether.sky.addon.ui.api;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Un-relocated click action execution context passed to addon action handlers registered via {@link UiMountService}.
 */
public interface UiActionContext extends UiSessionContext {

    String arg(int index, String defaultValue);

    default @Nullable String arg(int index) {
        String val = arg(index, "");
        return val.isEmpty() ? null : val;
    }

    void close();

    default void backOrClose() {
        close();
    }

    default <T> CompletableFuture<T> runSlotGuarded(Supplier<CompletableFuture<T>> asyncTask) {
        return asyncTask.get();
    }

    void openConfirm(String action, Component title, Component body, boolean destructive);

    default void playSuccessRipple() {
    }

    void openMenu(String menuId);

    void openMenu(String menuId, Map<String, Object> extraAttrs, Map<String, Object> extraVars);

    void reopenMainPanel();

    void runOnViewer(Runnable task);
}
