package com.aether.sky.addon.warps;

import com.aether.common.format.NumberFormatUtil;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.sky.addon.ui.api.*;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.island.Island;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.aether.sky.addon.warps.WarpService.Field;
import static com.aether.sky.addon.warps.WarpsPermissions.*;

final class WarpsUiIntegration {
    private static final String WARP = "warpId";
    private static final String BROWSER = "warpBrowser";
    private static final String MENU = "warpsMenu";
    private static final String LOCALE = "warpLocale";
    private static final List<String> MENUS = List.of("warps", "public-warps", "favorite-warps",
            "warp-editor", "warp-category", "warp-whitelist", "warp-sponsor");

    private final WarpService service;
    private final WarpsInteraction interaction;
    private final UiMountService ui;

    private WarpsUiIntegration(WarpService service, UiMountService ui) {
        this.service = service;
        this.ui = ui;
        interaction = new WarpsInteraction(service);
    }

    static void register(AddonContext ctx, WarpService service) {
        service.api().services().find(UiMountService.class).ifPresent(ui -> new WarpsUiIntegration(service, ui).mount(ctx));
    }

    static boolean open(WarpService service, Player player, String menu, Island island,
                        WarpDirectory.Browser browser, WarpRecord warp) {
        return service.api().services().find(UiMountService.class)
                .map(ui -> new WarpsUiIntegration(service, ui).show(player, menu, island, browser, warp, false)).orElse(false);
    }

    private boolean show(Player player, String menu, Island island, WarpDirectory.Browser browser,
                         WarpRecord warp, boolean categoryEdit) {
        if (player == null || service.closed()) return false;
        java.util.Locale locale = player.locale();
        Map<String, Object> attrs = new HashMap<>();
        Map<String, Object> vars = new HashMap<>();
        attrs.put(MENU, menu);
        attrs.put(BROWSER, browser);
        attrs.put(LOCALE, locale);
        attrs.put("categoryEdit", categoryEdit);
        vars.put("sort", service.messages().render(player.locale(), "warps.sort." + browser.sort().name().toLowerCase(java.util.Locale.ROOT)));
        vars.put("query", browser.search().isEmpty() ? "—" : browser.search());
        vars.put("category", browser.category().isEmpty() ? WarpDialogs.text(service, player, "all-categories")
                : WarpsInteraction.categoryLabel(service, player, browser.category()));
        if (island != null) {
            attrs.put("island", island);
            service.api().contextResolver().resolveGameMode().ifPresent(mode -> attrs.put("gameMode", mode));
            vars.put("count", service.countWarps(island.id()));
            int quota = service.quota(player, island);
            vars.put("max", quota == 0 ? "∞" : quota);
        }
        if (warp != null) {
            attrs.put(WARP, warp.id());
            UiEntry current = entry(player.getUniqueId(), locale, service.directory().row(warp), false);
            vars.putAll(current.vars());
            vars.putAll(current.componentVars());
        }
        if (menu.equals("warp-sponsor")) {
            vars.put("slots", Math.max(0, service.config().sponsor().maxActiveSlots() - service.directory().sponsoredCount()));
            vars.put("max_slots", service.config().sponsor().maxActiveSlots());
        }
        return ui.openMenu(menu, player, attrs, vars);
    }

    private void mount(AddonContext ctx) {
        service.api().services().find(MenuExtensionRegistry.class).ifPresent(ext ->
                ctx.onCleanup(ext.registerButton("main", PanelButton.of("as_warps:main", ctx.description().id(), 100,
                        session -> {
                            Player viewer = session.viewer();
                            if (viewer == null) return PanelIcon.builder(Material.ENDER_PEARL)
                                    .name(service.messages().render(service.messages().defaultLocale(), "warps.ui-main-btn")).build();
                            var icon = PanelIcon.builder(Material.ENDER_PEARL).name(WarpDialogs.text(service, viewer, "ui-main-btn"));
                            Island island = session.island();
                            if (island != null) {
                                int quota = service.quota(viewer, island);
                                icon.addLore(service.messages().render(viewer.locale(), "warps.ui-main-lore-count",
                                        Placeholder.unparsed("count", Integer.toString(service.countWarps(island.id()))),
                                        Placeholder.unparsed("max", quota == 0 ? "∞" : Integer.toString(quota))));
                            }
                            return icon.addLore(WarpDialogs.text(service, viewer, "ui-main-lore-actions")).build();
                        },
                        ac -> {
                            if (ac.viewer() != null && ac.viewer().hasPermission(USE)) {
                                show(ac.viewer(), "warps", ac.island(), WarpDirectory.Browser.DEFAULT, null, false);
                            }
                        }))));
        ctx.onCleanup(ui.registerDataSource("warps:island", (player, session) -> session.island() == null
                ? List.of() : entries(player, service.listWarps(session.island().id()))));
        ctx.onCleanup(ui.registerDataSource("warps:favorites", (player, session) -> player == null
                ? List.of() : entries(player, service.favorites(player.getUniqueId()))));
        ctx.onCleanup(ui.registerDataSource("warps:sponsored", (player, session) -> player == null ? List.of()
                : service.directory().list(player.getUniqueId(), browser(session), true).stream()
                .map(row -> entry(player.getUniqueId(), player.locale(), row, true)).toList()));
        ctx.onCleanup(ui.registerAsyncDataSource("warps:public", (player, session, page, size) -> {
            if (player == null) return List.of();
            UUID viewer = player.getUniqueId();
            java.util.Locale locale = Objects.requireNonNullElse(session.attr(LOCALE, java.util.Locale.class), service.messages().defaultLocale());
            return service.directory().list(viewer, browser(session), false).stream()
                    .skip((long) Math.max(0, page) * size).limit(size).map(row -> entry(viewer, locale, row, true)).toList();
        }, (player, session) -> player == null ? 0 : service.directory().count(player.getUniqueId(), browser(session))));
        ctx.onCleanup(ui.registerDataSource("warps:categories", this::categories));
        ctx.onCleanup(ui.registerDataSource("warps:whitelist", (player, session) -> {
            WarpRecord warp = warp(session);
            if (warp == null || !service.manages(player, service.island(warp.islandId()), ACCESS)) return List.of();
            return service.repository().whitelist(warp.id()).stream().sorted().map(id -> UiEntry.builder().attr("targetPlayer", id)
                    .var("target.name", Objects.toString(service.api().players().resolveName(id), id.toString()))
                    .var("target.head", "player:" + id).build()).toList();
        }));
        ctx.onCleanup(ui.registerDataSource("warps:sponsor-tiers", (player, session) -> {
            WarpRecord warp = warp(session);
            Island island = warp == null ? null : service.island(warp.islandId());
            if (warp == null || island == null || !service.manages(player, island, SPONSOR)) return List.of();
            boolean eligible = service.config().sponsor().enabled() && service.config().allowPublicWarps()
                    && warp.isPublic() && !warp.locked() && WarpDirectory.open(island)
                    && (warp.isSponsored(Instant.now()) || service.directory().sponsoredCount() < service.config().sponsor().maxActiveSlots());
            return service.config().sponsor().tiers().stream().map(tier -> UiEntry.builder().attr("tier", tier.id())
                    .var("tier", tier.id()).var("tier.minutes", tier.durationMinutes())
                    .var("tier.price", service.api().economy().formatScaled(com.aether.sky.api.economy.MoneyMath.toScaled(tier.cost())))
                    .componentVar("tier.status", WarpDialogs.text(service, player, eligible ? "sponsor-available" : "sponsor-ineligible")).build()).toList();
        }));
        actions(ctx);
        ctx.onCleanup(ui.mountMenus(ctx.description().id(), ctx.dataFolder().resolve("menus"), ctx.configManager(), ctx.resources(),
                MENUS.stream().map(menu -> "menus/" + menu + ".yml").toList(), service.messages()));
    }

    private void actions(AddonContext ctx) {
        action(ctx, "open-public", ac -> navigate(ac, "public-warps", USE, null, false));
        action(ctx, "open-island", ac -> navigate(ac, "warps", USE, null, false));
        action(ctx, "open-favorites", ac -> navigate(ac, "favorite-warps", FAVORITE, null, false));
        action(ctx, "open-editor", ac -> manage(ac, MANAGE, warp -> show(ac.viewer(), "warp-editor", service.island(warp.islandId()), browser(ac), warp, false)));
        action(ctx, "open-categories", ac -> {
            if ("edit".equals(ac.arg(0))) manage(ac, MANAGE, warp -> navigate(ac, "warp-category", MANAGE, warp, true));
            else navigate(ac, "warp-category", USE, null, false);
        });
        action(ctx, "open-whitelist", ac -> manage(ac, ACCESS, warp -> navigate(ac, "warp-whitelist", ACCESS, warp, false)));
        action(ctx, "open-sponsor", ac -> manage(ac, SPONSOR, warp -> navigate(ac, "warp-sponsor", SPONSOR, warp, false)));
        action(ctx, "open-quick-form", ac -> manage(ac, MANAGE, warp -> interaction.form(ac.viewer(), warp,
                operation -> mutate(ac, operation, "warp-editor"))));
        action(ctx, "back-editor", ac -> {
            boolean editingCategory = Boolean.TRUE.equals(ac.attr("categoryEdit", Boolean.class));
            WarpRecord target = warp(ac);
            if (target == null || ("warp-category".equals(menu(ac)) && !editingCategory)) {
                navigate(ac, "public-warps", USE, null, false);
            } else {
                refresh(ac, "warp-editor");
            }
        });
        action(ctx, "back-main", ac -> {
            if (ac.island() == null) ac.close();
            else ac.reopenMainPanel();
        });
        action(ctx, "teleport", ac -> {
            if (!allowed(ac, USE)) return;
            ac.close();
            service.teleports().requestTeleport(ac.viewer(), ac.attr(WARP, UUID.class), null, TeleportSource.GUI);
        });
        action(ctx, "random", ac -> {
            if (!allowed(ac, RANDOM)) return;
            ac.close();
            interaction.random(ac.viewer(), browser(ac).category());
        });
        action(ctx, "toggle-favorite", ac -> {
            if (allowed(ac, FAVORITE)) mutate(ac, () -> service.favorite(ac.viewer(), warp(ac)), menu(ac));
        });
        action(ctx, "cycle-sort", ac -> {
            if (!allowed(ac, USE)) return;
            var browser = browser(ac);
            var orders = WarpSortMode.values();
            show(ac.viewer(), "public-warps", ac.island(),
                    new WarpDirectory.Browser(browser.category(), orders[(browser.sort().ordinal() + 1) % orders.length], browser.search()), null, false);
        });
        action(ctx, "search", ac -> {
            if (!allowed(ac, USE)) return;
            var browser = browser(ac);
            ac.close();
            WarpDialogs.input(service, ac.viewer(), "search", browser.search(), 64, () -> refresh(ac, "public-warps"),
                    query -> show(ac.viewer(), "public-warps", ac.island(),
                            new WarpDirectory.Browser(browser.category(), browser.sort(), query.strip()), null, false));
        });
        action(ctx, "clear-search", ac -> {
            if (!allowed(ac, USE)) return;
            var browser = browser(ac);
            show(ac.viewer(), "public-warps", ac.island(), new WarpDirectory.Browser(browser.category(), browser.sort(), ""), null, false);
        });
        action(ctx, "select-category", ac -> {
            String category = ac.attr("categoryChoice", String.class);
            if (category == null) return;
            var browser = browser(ac);
            if (Boolean.TRUE.equals(ac.attr("categoryEdit", Boolean.class))) {
                mutate(ac, () -> service.edit(ac.viewer(), warp(ac), Map.of(Field.CATEGORY, category)), "warp-editor");
            } else if (allowed(ac, USE)) {
                show(ac.viewer(), "public-warps", ac.island(), new WarpDirectory.Browser(category, browser.sort(), browser.search()), null, false);
            }
        });

        action(ctx, "create", ac -> {
            if (!service.manages(ac.viewer(), ac.island(), MANAGE)) { interaction.send(ac.viewer(), "no-permission"); return; }
            prompt(ac, "field-name", "", 64, "warps", input -> service.create(ac.viewer(), ac.island(), input, "general"));
        });
        edit(ctx, "move", Field.MOVE, "", "warp-editor");
        edit(ctx, "clear-desc", Field.DESC, "", "warp-editor");
        edit(ctx, "reset-icon", Field.ICON, "", "warp-editor");
        edit(ctx, "toggle-public", Field.PUBLIC, "", "warp-editor");
        edit(ctx, "toggle-lock", Field.LOCK, "", "warp-editor");
        edit(ctx, "clear-cost", Field.COST, "0", "warp-editor");
        edit(ctx, "toggle-whitelist", Field.WHITELIST, "", "warp-whitelist");
        action(ctx, "set-icon-hand", ac -> mutate(ac, () -> interaction.icon(ac.viewer(), warp(ac), "hand"), "warp-editor"));
        editPrompt(ctx, "rename", Field.NAME, 64, WarpRecord::name);
        editPrompt(ctx, "edit-desc", Field.DESC, 256, WarpRecord::description);
        editPrompt(ctx, "edit-cost", Field.COST, 32, warp -> com.aether.sky.api.economy.MoneyMath.decimal(warp.visitCostScaled()).toPlainString());
        action(ctx, "edit-password", ac -> manage(ac, ACCESS, warp -> prompt(ac, "password-prompt", "", 32, "warp-editor",
                input -> input.isBlank() ? WarpService.result("password-invalid") : service.password(ac.viewer(), warp, input))));
        action(ctx, "clear-password", ac -> mutate(ac, () -> service.password(ac.viewer(), warp(ac), ""), "warp-editor"));
        action(ctx, "whitelist-add", ac -> manage(ac, ACCESS, warp -> prompt(ac, "whitelist-add", "", 36, "warp-whitelist",
                target -> service.whitelist(ac.viewer(), warp, target.strip(), true))));
        action(ctx, "whitelist-remove", ac -> {
            UUID target = ac.attr("targetPlayer", UUID.class);
            if (target != null) mutate(ac, () -> service.whitelist(ac.viewer(), warp(ac), target, false), "warp-whitelist");
        });
        action(ctx, "buy-sponsor", ac -> manage(ac, SPONSOR, warp -> {
            String tier = ac.attr("tier", String.class);
            if (tier == null) return;
            ac.close();
            service.sponsor().confirm(ac.viewer(), warp, tier, () -> refresh(ac, "warp-sponsor"), ac::runSlotGuarded);
        }));
        action(ctx, "delete", ac -> manage(ac, MANAGE, warp -> ac.openConfirm("warps:delete-confirmed",
                WarpDialogs.text(service, ac.viewer(), "delete-title"),
                service.messages().render(ac.viewer().locale(), "warps.delete-body", Placeholder.unparsed("warp", warp.name())), true)));
        action(ctx, "delete-confirmed", ac -> mutate(ac, () -> service.delete(ac.viewer(), warp(ac)), "warps"));
    }

    private void action(AddonContext ctx, String name, Consumer<UiActionContext> handler) {
        ctx.onCleanup(ui.registerAction("warps:" + name, handler));
    }

    private void edit(AddonContext ctx, String action, Field field, String value, String menu) {
        action(ctx, action, ac -> mutate(ac, () -> service.edit(ac.viewer(), warp(ac), Map.of(field, value)), menu));
    }

    private void editPrompt(AddonContext ctx, String action, Field field, int length,
                            java.util.function.Function<WarpRecord, String> initial) {
        action(ctx, action, ac -> manage(ac, field.permission, warp -> prompt(ac,
                "field-" + field.name().toLowerCase(java.util.Locale.ROOT), Objects.toString(initial.apply(warp), ""),
                length, "warp-editor", input -> service.edit(ac.viewer(), warp, Map.of(field, input)))));
    }

    private void prompt(UiActionContext ac, String key, String initial, int length, String menu,
                        java.util.function.Function<String, CompletableFuture<String>> submit) {
        ac.close();
        WarpDialogs.input(service, ac.viewer(), key, initial, length, () -> refresh(ac, menu),
                input -> mutate(ac, () -> submit.apply(input), menu));
    }

    private void mutate(UiActionContext ac, Supplier<CompletableFuture<String>> operation, String menu) {
        ac.runSlotGuarded(operation).whenComplete((status, error) -> ac.runOnViewer(() -> {
            if (status == null && error == null) return;
            if (error != null) service.log("Warp menu action failed", error);
            if ("saved".equals(status)) ac.playSuccessRipple();
            interaction.send(ac.viewer(), error == null ? status : "operation-failed");
            refresh(ac, menu);
        }));
    }

    private void refresh(UiActionContext ac, String menu) {
        WarpRecord warp = menu.startsWith("warp-") ? warp(ac) : null;
        if (menu.startsWith("warp-") && warp == null) menu = "warps";
        show(ac.viewer(), menu, ac.island(), browser(ac), warp, false);
    }

    private void navigate(UiActionContext ac, String menu, String permission, WarpRecord warp, boolean edit) {
        if (allowed(ac, permission)) show(ac.viewer(), menu, ac.island(), browser(ac), warp, edit);
    }

    private void manage(UiActionContext ac, String permission, Consumer<WarpRecord> handler) {
        WarpRecord warp = warp(ac);
        if (warp == null) interaction.send(ac.viewer(), "not-found-v2");
        else if (!service.manages(ac.viewer(), service.island(warp.islandId()), permission)) interaction.send(ac.viewer(), "no-permission");
        else handler.accept(warp);
    }

    private boolean allowed(UiActionContext ac, String permission) {
        if (ac.viewer().hasPermission(permission)) return true;
        interaction.send(ac.viewer(), "no-permission");
        return false;
    }

    private WarpRecord warp(UiSessionContext session) { return service.get(session.attr(WARP, UUID.class)); }

    private static WarpDirectory.Browser browser(UiSessionContext session) {
        return Objects.requireNonNullElse(session.attr(BROWSER, WarpDirectory.Browser.class), WarpDirectory.Browser.DEFAULT);
    }

    private static String menu(UiSessionContext session) {
        return Objects.requireNonNullElse(session.attr(MENU, String.class), "public-warps");
    }

    private List<UiEntry> categories(Player player, UiSessionContext session) {
        boolean edit = Boolean.TRUE.equals(session.attr("categoryEdit", Boolean.class));
        List<UiEntry> entries = new ArrayList<>();
        if (!edit) entries.add(UiEntry.builder().attr("categoryChoice", "").var("category.icon", "COMPASS")
                .componentVar("category.name", WarpDialogs.text(service, player, "all-categories")).build());
        service.config().directory().categories().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(entry -> !edit || service.categoryAllowed(player, entry.getKey()))
                .forEach(entry -> entries.add(UiEntry.builder().attr("categoryChoice", entry.getKey())
                        .var("category.icon", entry.getValue().icon())
                        .componentVar("category.name", WarpsInteraction.categoryLabel(service, player, entry.getKey())).build()));
        return entries;
    }

    private List<UiEntry> entries(Player player, List<WarpRecord> records) {
        if (player == null) return List.of();
        UUID viewer = player.getUniqueId();
        java.util.Locale locale = player.locale();
        return records.stream().map(warp -> entry(viewer, locale, service.directory().row(warp), false)).toList();
    }

    private UiEntry entry(UUID viewer, java.util.Locale locale, WarpDirectory.Row row, boolean publicView) {
        WarpRecord warp = row.warp();
        var cfg = service.config();
        var category = cfg.directory().categories().get(warp.category());
        String icon = warp.iconSpec();
        Island island = service.island(warp.islandId());
        if (icon == null && publicView && island != null) icon = "player:" + island.owner();
        var parts = MenuIconSpec.splitIconSpec(icon, category == null ? "ENDER_PEARL" : category.icon());
        String access = warp.locked() ? "locked" : warp.isRestrictedAccess() ? "restricted" : "unrestricted";
        boolean free = warp.isFree() || !cfg.economy().visitFee().enabled();
        var cost = free ? service.messages().render(locale, "warps.free")
                : Component.text(com.aether.sky.api.economy.MoneyMath.decimal(warp.visitCostScaled()).stripTrailingZeros().toPlainString());
        Instant now = Instant.now();
        var point = warp.point();
        return UiEntry.builder().attr(WARP, warp.id()).var("warp.id", warp.id().toString())
                .var("warp", warp.name()).var("owner", row.owner())
                .componentVar("warp.owner_status", service.messages().render(locale, row.online() ? "warps.online" : "warps.offline"))
                .componentVar("warp.category", WarpsInteraction.categoryLabel(service, locale, warp.category()))
                .componentVar("warp.desc", SafeMiniMessage.deserialize(SafeProfile.COLOR_BASIC, warp.description()))
                .var("warp.visits", NumberFormatUtil.formatCompact(warp.visits())).var("warp.favorites", NumberFormatUtil.formatCompact(row.favorites()))
                .var("warp.is_fav", service.repository().favorites(viewer).contains(warp.id()))
                .componentVar("warp.cost_badge", cost)
                .componentVar("warp.access_badge", service.messages().render(locale, "warps." + access))
                .componentVar("warp.visibility_badge", service.messages().render(locale, warp.isPublic() ? "warps.visible-public" : "warps.visible-private"))
                .var("warp.sponsor_remaining", warp.isSponsored(now) ? Duration.between(now, warp.sponsoredUntil()).toMinutes() : 0)
                .var("warp.icon_material", parts.material()).var("warp.icon_head", parts.head())
                .var("world", point.worldName()).var("x", (int) Math.floor(point.x()))
                .var("y", (int) Math.floor(point.y())).var("z", (int) Math.floor(point.z())).build();
    }
}
