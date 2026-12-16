package com.aether.sky.addon.warps;

import com.aether.action.ActionResult;
import com.aether.dialog.DeclarativeDialogHost;
import com.aether.dialog.DialogActionContext;
import com.aether.dialog.DialogModule;
import com.aether.dialog.DialogRegistry;
import com.aether.sky.api.addon.AddonContext;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class WarpDialogs {
    private static final List<String> IDS = List.of("warp_input", "warp_confirm", "warp_edit");

    record Categories(List<DialogRegistry.Option> entries) {}

    private WarpDialogs() {}

    static DeclarativeDialogHost mount(WarpService service, AddonContext ctx) {
        var root = ctx.dataFolder().resolve("dialogs");
        try {
            Files.createDirectories(root);
            for (String id : IDS) {
                String file = id + ".yml";
                if (Files.exists(root.resolve(file))) continue;
                try (var stream = ctx.resources().open("dialogs/" + file)) {
                    if (stream == null) throw new IOException("Missing bundled " + file);
                    Files.copy(stream, root.resolve(file));
                }
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        var dialogs = DialogModule.host(service.api().plugin(), root, service.messages());
        ctx.onCleanup(dialogs);
        IDS.forEach(dialogs.registry()::requireDialog);
        dialogs.registry().registerActionHandle("warps:submit", form -> {
            if (!(form.value("submit") instanceof Submit callback)) return ActionResult.fail("EXPIRED_WARP_FORM", "warps.form-expired");
            callback.run(form);
            return ActionResult.CONTINUE;
        });
        dialogs.registry().registerActionHandle("warps:cancel", form -> {
            if (form.value("cancel") instanceof Runnable callback) callback.run();
            return ActionResult.CONTINUE;
        });
        dialogs.registry().registerOptionSourceHandle("warps:categories", form ->
                form.value("categories") instanceof Categories categories ? categories.entries() : List.of());
        reload(dialogs, ctx);
        if (IDS.stream().anyMatch(id -> dialogs.registry().compiled(id) == null)) {
            throw new IllegalStateException("Failed to load AS-Warps dialogs");
        }
        return dialogs;
    }

    static void reload(DeclarativeDialogHost host, AddonContext ctx) { ctx.reportConfigDiagnostics(host.reload()); }

    @FunctionalInterface
    interface Submit { void run(DialogActionContext context); }

    static void show(WarpService service, Player player, String id, Map<String, ?> variables, Runnable cancel, Submit submit) {
        var context = new HashMap<String, Object>(variables);
        context.put("submit", submit);
        if (cancel != null) context.put("cancel", cancel);
        service.dialogs().open(player, id, context);
    }

    static Component text(WarpService service, Player player, String key) {
        return service.messages().render(service.messages().resolveLocale(player), "warps." + key);
    }

    static void input(WarpService service, Player player, String key, String initial, int length,
                      Runnable cancel, Consumer<String> submit) {
        show(service, player, "warp_input", Map.of("title", text(service, player, key), "initial", initial,
                        "max_length", length), cancel,
                form -> submit.accept(form.submission().require("value", String.class)));
    }

    static void confirm(WarpService service, Player player, String key, Component body, Runnable cancel, Runnable submit) {
        show(service, player, "warp_confirm", Map.of("title", text(service, player, key), "details", body), cancel,
                _ -> submit.run());
    }
}
