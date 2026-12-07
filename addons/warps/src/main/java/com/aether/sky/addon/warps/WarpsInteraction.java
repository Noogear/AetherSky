package com.aether.sky.addon.warps;

import com.aether.prompt.AetherDialogs;
import com.aether.prompt.DialogAdapter.*;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.aether.sky.addon.warps.WarpService.Field;

final class WarpsInteraction {
    private final WarpService service;

    WarpsInteraction(WarpService service) { this.service = service; }

    void send(Player player, String key) { service.messages().send(player, "warps." + key); }

    void respond(Player player, CompletableFuture<String> operation) {
        operation.whenComplete((status, error) -> service.runOnPlayer(player, () -> {
            if (error != null) service.log("Warp action failed", error);
            send(player, error == null ? status : "operation-failed");
        }, null));
    }

    void open(Player player, String menu, WarpDirectory.Browser browser, WarpRecord warp) {
        Island island = service.own(player);
        if (service.api().addons().getAddon("as_ui").isPresent()
                && WarpsUiIntegration.open(service, player, menu, island, browser, warp)) return;
        switch (menu) {
            case "warp-editor" -> form(player, warp, operation -> respond(player, operation.get()));
            case "warps" -> {
                if (island == null) send(player, "no-island");
                else list(player, service.listWarps(island.id()));
            }
            case "favorite-warps" -> list(player, service.favorites(player.getUniqueId()));
            default -> {
                UUID viewer = player.getUniqueId();
                CompletableFuture.supplyAsync(() -> service.directory().list(viewer, browser, false).stream()
                        .limit(10).map(WarpDirectory.Row::warp).toList(), service.api().executors().compute())
                        .thenAccept(rows -> service.runOnPlayer(player, () -> list(player, rows), null));
            }
        }
    }

    private void list(Player player, List<WarpRecord> rows) {
        if (rows.isEmpty()) { send(player, "empty-v2"); return; }
        for (WarpRecord warp : rows) {
            var row = service.directory().row(warp);
            service.messages().send(player, "warps.text-entry", Placeholder.unparsed("warp", warp.name()),
                    Placeholder.unparsed("owner", row.owner()), Placeholder.unparsed("visits", Long.toString(warp.visits())));
        }
    }

    WarpRecord own(Player player, String name) {
        Island island = service.own(player);
        return island == null ? null : service.find(island.id(), name);
    }

    void teleport(Player player, String name, String owner, String password, boolean shortcut) {
        WarpRecord warp = owner == null ? own(player, name) : service.named(owner, name);
        if (warp == null && owner == null && shortcut) warp = service.uniquePublic(player.getUniqueId(), name);
        service.teleports().requestTeleport(player, warp == null ? null : warp.id(), password, TeleportSource.COMMAND);
    }

    void random(Player player, String category) {
        UUID viewer = player.getUniqueId();
        Island own = service.own(player);
        UUID island = own == null ? null : own.id();
        CompletableFuture.supplyAsync(() -> service.directory().random(viewer, island, category),
                service.api().executors().compute()).thenAccept(warp -> service.runOnPlayer(player, () -> {
                    if (warp == null) send(player, "no-random");
                    else service.teleports().requestTeleport(player, warp.id(), null, TeleportSource.RANDOM);
                }, null));
    }

    CompletableFuture<String> icon(Player player, WarpRecord warp, String value) {
        if (value.equalsIgnoreCase("hand")) {
            if (!service.config().directory().allowHandIcon()) return WarpService.result("icon-invalid");
            value = player.getInventory().getItemInMainHand().getType().name();
        } else if (value.equalsIgnoreCase("reset")) value = "";
        return service.edit(player, warp, Map.of(Field.ICON, value));
    }

    void form(Player player, WarpRecord warp, Consumer<Supplier<CompletableFuture<String>>> feedback) {
        if (warp == null) { send(player, "not-found-v2"); return; }
        Island island = service.island(warp.islandId());
        if (!service.manages(player, island, WarpsPermissions.MANAGE)) { send(player, "no-permission"); return; }
        var fields = new ArrayList<FormField>();
        Map<Field, String> initial = new EnumMap<>(Field.class);
        field(player, fields, initial, Field.NAME, warp.name(), 64);
        if (service.manages(player, island, WarpsPermissions.DESC)) {
            field(player, fields, initial, Field.DESC, warp.description() == null ? "" : warp.description(), 256);
        }
        var categories = service.config().directory().categories().keySet().stream()
                .filter(id -> service.categoryAllowed(player, id)).sorted()
                .map(id -> new SelectOption(id, categoryLabel(service, player, id), id.equals(warp.category()))).toList();
        if (categories.stream().anyMatch(SelectOption::initial)) {
            fields.add(new SelectField(Field.CATEGORY.name(), WarpDialogs.text(service, player, "field-category"), categories));
            initial.put(Field.CATEGORY, warp.category());
        }
        if (service.manages(player, island, WarpsPermissions.PUBLIC) && service.config().allowPublicWarps()) {
            toggle(player, fields, initial, Field.PUBLIC, warp.isPublic());
        }
        if (service.manages(player, island, WarpsPermissions.ACCESS)) toggle(player, fields, initial, Field.LOCK, warp.locked());
        if (service.manages(player, island, WarpsPermissions.COST)) {
            field(player, fields, initial, Field.COST, MoneyMath.decimal(warp.visitCostScaled()).toPlainString(), 32);
        }
        AetherDialogs.nativeDialogs().showForm(service.api().plugin(), player, WarpDialogs.text(service, player, "quick-form"),
                null, fields, WarpDialogs.text(service, player, "confirm"), WarpDialogs.text(service, player, "cancel"),
                DialogOptions.DEFAULT, values -> {
                    Map<Field, String> changes = new EnumMap<>(Field.class);
                    initial.forEach((field, value) -> {
                        Object submitted = values.get(field.name());
                        if (submitted != null && !submitted.toString().equals(value)) changes.put(field, submitted.toString());
                    });
                    feedback.accept(() -> service.edit(player, warp, changes));
                });
    }

    private void field(Player player, List<FormField> fields, Map<Field, String> initial, Field field, String value, int length) {
        fields.add(new TextField(field.name(), WarpDialogs.text(service, player, "field-" + field.name().toLowerCase(java.util.Locale.ROOT)), value, length));
        initial.put(field, value);
    }

    private void toggle(Player player, List<FormField> fields, Map<Field, String> initial, Field field, boolean value) {
        fields.add(new BooleanField(field.name(), WarpDialogs.text(service, player, "field-" + field.name().toLowerCase(java.util.Locale.ROOT)), value));
        initial.put(field, Boolean.toString(value));
    }

    static net.kyori.adventure.text.Component categoryLabel(WarpService service, Player player, String id) {
        return categoryLabel(service, player.locale(), id);
    }

    static net.kyori.adventure.text.Component categoryLabel(WarpService service, java.util.Locale locale, String id) {
        String key = "warps.category." + id;
        return service.messages().rawOrNull(locale, key) == null
                ? net.kyori.adventure.text.Component.text(id) : service.messages().render(locale, key);
    }
}
