package com.aether.sky.addon.ui.api;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Un-relocated service exposed by {@code AS-UI} letting feature &amp; gamemode addons mount their own
 * declarative menus, typed actions, data sources, and visibility conditions into the shared UI host.
 */
public interface UiMountService {

    AutoCloseable mountMenus(
            String sourceId,
            Path addonMenusDir,
            ConfigManager configManager,
            @Nullable ResourceProvider resourceProvider,
            Collection<String> defaultMenuResources,
            @Nullable MessageBundle addonMessages
    );

    AutoCloseable registerAction(String id, Consumer<UiActionContext> handler);

    AutoCloseable registerActionResult(String id, Function<UiActionContext, Boolean> handler);

    AutoCloseable registerDataSource(String id, BiFunction<Player, UiSessionContext, List<UiEntry>> loader);

    AutoCloseable registerCondition(String id, BiPredicate<Player, UiSessionContext> predicate);

    boolean openMenu(String menuId, Player player, Map<String, Object> attrs, Map<String, Object> vars);

    void openConfirm(Player player, Component title, Component body, Runnable onConfirm);

    void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit);
}
