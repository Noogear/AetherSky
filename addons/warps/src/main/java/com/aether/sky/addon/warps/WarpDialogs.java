package com.aether.sky.addon.warps;

import com.aether.prompt.AetherDialogs;
import com.aether.prompt.DialogAdapter.DialogOptions;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import java.time.Duration;
import java.util.function.Consumer;

final class WarpDialogs {
    private WarpDialogs() {}

    static Component text(WarpService service, Player player, String key) {
        return service.messages().render(player.locale(), "warps." + key);
    }

    static void input(WarpService service, Player player, String key, String initial, int length,
                      Runnable cancel, Consumer<String> submit) {
        var title = text(service, player, key);
        AetherDialogs.nativeDialogs().showTextInput(service.api().plugin(), player, title, title, initial,
                text(service, player, "confirm"), text(service, player, "cancel"),
                DialogOptions.DEFAULT.withMaxLength(length).withLifetime(Duration.ofMinutes(2)).withOnCancel(cancel), submit);
    }

    static void confirm(WarpService service, Player player, String key, Component body, Runnable cancel, Runnable submit) {
        AetherDialogs.nativeDialogs().showConfirm(service.api().plugin(), player, text(service, player, key), body,
                text(service, player, "confirm"), text(service, player, "cancel"),
                DialogOptions.DEFAULT.withLifetime(Duration.ofMinutes(2)).withOnCancel(cancel), submit);
    }
}
