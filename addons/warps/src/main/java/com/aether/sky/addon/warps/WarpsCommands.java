package com.aether.sky.addon.warps;

import com.aether.command.RegistrationHandle;
import com.aether.command.annotation.*;
import com.aether.command.argument.Suggest;
import com.aether.command.argument.SuggestionSource;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.text.SafeProfile;
import com.aether.text.SanitizedText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionDefault;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.aether.sky.addon.warps.WarpsPermissions.*;
import static com.aether.sky.addon.warps.WarpService.Field;

final class WarpsCommands {
    private WarpsCommands() {}

    static void registerAll(String owner, AetherSkyProvider api, MessageBundle messages, WarpService service) {
        var registry = api.commandRegistry();
        var commands = registry.commands();
        if (commands != null) {
            commands.registerSuggester(owner, "as_warps:own_warps", SuggestionSource.direct((ctx, builder) -> {
                Player player = ctx.player();
                Island island = player == null ? null : service.own(player);
                if (island != null) service.listWarps(island.id()).forEach(warp -> Suggest.prefix(builder, warp.name()));
            }));
            commands.registerSuggester(owner, "as_warps:public_warps", SuggestionSource.direct((ctx, builder) -> {
                Player player = ctx.player();
                if (player == null || !player.hasPermission(USE) && !player.hasPermission(SkyPermissions.ADMIN_MODERATE)) return;
                UUID viewer = player.getUniqueId();
                service.repository().publicWarps().filter(warp -> service.directory().visible(viewer, warp))
                        .map(WarpRecord::name).distinct().forEach(name -> Suggest.prefix(builder, name));
            }));
            commands.registerSuggester(owner, "as_warps:categories", SuggestionSource.direct((ctx, builder) -> {
                Player player = ctx.player();
                if (player != null) service.config().directory().categories().keySet().stream()
                        .filter(category -> service.categoryAllowed(player, category)).sorted().forEach(id -> Suggest.prefix(builder, id));
            }));
            commands.registerSuggester(owner, "as_warps:sponsor_tiers", SuggestionSource.direct((ctx, builder) ->
                    service.config().sponsor().tiers().forEach(tier -> Suggest.prefix(builder, tier.id()))));
            commands.registerSuggester(owner, "as_warps:icon_modes", SuggestionSource.direct((ctx, builder) -> {
                if (service.config().directory().allowHandIcon()) Suggest.prefix(builder, "hand");
                Suggest.prefix(builder, "reset");
            }));
        }
        registry.attachPlayer(owner, new PlayerCommands(service, new WarpsInteraction(service)));
        registry.attachAdmin(owner, new AdminCommands(service));
    }

    static RegistrationHandle shortcut(AddonContext context, WarpService service) {
        var cfg = service.config().globalShortcut();
        var commands = service.api().commandRegistry().commands();
        if (!cfg.enabled() || commands == null || !cfg.primary().matches("[a-zA-Z0-9_-]+")) return RegistrationHandle.NOOP;
        String owner = context.description().id();
        String slot = "root:as_warps";
        var aliases = cfg.aliases().stream().filter(alias -> alias.matches("[a-zA-Z0-9_-]+")).toList();
        var root = commands.defineRootSlot(slot, cfg.primary(), aliases, "Island warp directory", null,
                false, 8, owner, Map.of());
        try {
            return commands.attachToSlot(slot, owner, new ShortcutCommands(new WarpsInteraction(service))).and(root);
        } catch (RuntimeException error) {
            root.close();
            throw error;
        }
    }

    private record PlayerCommands(WarpService service, WarpsInteraction interaction) {
        @Sub(value = "warp [name] [owner] [password]", category = "teleport", desc = "as_warps:warps.cmd-warp")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int warp(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "online_players") String owner, String password) {
            if (name == null) interaction.open(player, "public-warps", WarpDirectory.Browser.DEFAULT, null);
            else interaction.teleport(player, name, owner, password, false);
            return 1;
        }

        @Sub(value = "warp hub", category = "teleport", desc = "as_warps:warps.cmd-hub")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int hub(Player player) {
            interaction.open(player, "public-warps", WarpDirectory.Browser.DEFAULT, null);
            return 1;
        }

        @Sub(value = "warp list", category = "teleport", desc = "as_warps:warps.cmd-list")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int list(Player player) {
            interaction.open(player, "warps", WarpDirectory.Browser.DEFAULT, null);
            return 1;
        }

        @Sub(value = "warp random [category]", category = "teleport", desc = "as_warps:warps.cmd-random")
        @Perm(value = WarpsPermissions.RANDOM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @Cooldown("3s")
        private int random(Player player, @Arg(suggest = "as_warps:categories") String category) {
            interaction.random(player, category == null ? "" : WarpRecord.norm(category));
            return 1;
        }

        @Sub(value = "warp search <query>", category = "teleport", desc = "as_warps:warps.cmd-search")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int search(Player player, @Arg(greedy = true) String query) {
            interaction.open(player, "public-warps", new WarpDirectory.Browser("", WarpSortMode.POPULAR, query), null);
            return 1;
        }

        @Sub(value = "warp fav", category = "teleport", desc = "as_warps:warps.cmd-favorites")
        @Perm(value = WarpsPermissions.FAVORITE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int favorites(Player player) {
            interaction.open(player, "favorite-warps", WarpDirectory.Browser.DEFAULT, null);
            return 1;
        }

        @Sub(value = "warp fav toggle <owner> <name>", category = "teleport", desc = "as_warps:warps.cmd-favorite-toggle")
        @Perm(value = WarpsPermissions.FAVORITE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int favoriteToggle(Player player, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            interaction.respond(player, service.favorite(player, service.named(owner, name)));
            return 1;
        }

        @Sub(value = "warp set <name> [category]", category = "teleport", desc = "as_warps:warps.cmd-create")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int create(Player player, String name, @Arg(suggest = "as_warps:categories") String category) {
            interaction.respond(player, service.create(player, service.own(player), name,
                    category == null ? "general" : WarpRecord.norm(category)));
            return 1;
        }

        @Sub(value = "warp edit <name>", category = "teleport", desc = "as_warps:warps.cmd-editor")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int editor(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            WarpRecord warp = interaction.own(player, name);
            if (warp == null) interaction.send(player, "not-found-v2");
            else if (!service.manages(player, service.island(warp.islandId()), MANAGE)) interaction.send(player, "no-permission");
            else interaction.open(player, "warp-editor", WarpDirectory.Browser.DEFAULT, warp);
            return 1;
        }

        @Sub(value = "warp move <name>", category = "teleport", desc = "as_warps:warps.cmd-move")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int move(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.MOVE, "")));
            return 1;
        }

        @Sub(value = "warp rename <name> <newName>", category = "teleport", desc = "as_warps:warps.cmd-rename")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int rename(Player player, @Arg(suggest = "as_warps:own_warps") String name, String newName) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.NAME, newName)));
            return 1;
        }

        @Sub(value = "warp desc <name> <text>", category = "teleport", desc = "as_warps:warps.cmd-description")
        @Perm(value = WarpsPermissions.DESC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int description(Player player, @Arg(suggest = "as_warps:own_warps") String name, @RichText(profile = SafeProfile.COLOR_BASIC, colorPermission = DESC_COLOR, maxVisible = 160, maxRaw = 256) SanitizedText text) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.DESC, text.plain().equalsIgnoreCase("clear") ? "" : player.hasPermission(DESC_COLOR) ? text.raw() : text.plain())));
            return 1;
        }

        @Sub(value = "warp category <name> <category>", category = "teleport", desc = "as_warps:warps.cmd-category")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int category(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "as_warps:categories") String category) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.CATEGORY, category)));
            return 1;
        }

        @Sub(value = "warp public <name> [status]", category = "teleport", desc = "as_warps:warps.cmd-publish")
        @Perm(value = WarpsPermissions.PUBLIC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int publish(Player player, @Arg(suggest = "as_warps:own_warps") String name, String status) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.PUBLIC, status == null ? "" : status)));
            return 1;
        }

        @Sub(value = "warp lock <name> [status]", category = "teleport", desc = "as_warps:warps.cmd-lock")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int lock(Player player, @Arg(suggest = "as_warps:own_warps") String name, String status) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.LOCK, status == null ? "" : status)));
            return 1;
        }

        @Sub(value = "warp cost <name> <amount>", category = "teleport", desc = "as_warps:warps.cmd-cost")
        @Perm(value = WarpsPermissions.COST, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int cost(Player player, @Arg(suggest = "as_warps:own_warps") String name, String amount) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.COST, amount)));
            return 1;
        }

        @Sub(value = "warp icon <name> <icon>", category = "teleport", desc = "as_warps:warps.cmd-icon")
        @Perm(value = WarpsPermissions.ICON, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int icon(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "as_warps:icon_modes") String icon) {
            interaction.respond(player, interaction.icon(player, interaction.own(player, name), icon));
            return 1;
        }

        @Sub(value = "warp password <name> <password>", category = "teleport", desc = "as_warps:warps.cmd-password")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        @Cooldown("1s")
        private int password(Player player, @Arg(suggest = "as_warps:own_warps") String name, String password) {
            interaction.respond(player, service.password(player, interaction.own(player, name),
                    password.equalsIgnoreCase("clear") ? "" : password));
            return 1;
        }

        @Sub(value = "warp whitelist <name> on", category = "teleport", desc = "as_warps:warps.cmd-whitelist-on")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int whitelistOn(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.WHITELIST, "on")));
            return 1;
        }

        @Sub(value = "warp whitelist <name> off", category = "teleport", desc = "as_warps:warps.cmd-whitelist-off")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int whitelistOff(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            interaction.respond(player, service.edit(player, interaction.own(player, name), Map.of(Field.WHITELIST, "off")));
            return 1;
        }

        @Sub(value = "warp whitelist <name> list", category = "teleport", desc = "as_warps:warps.cmd-whitelist-list")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int whitelistList(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            WarpRecord warp = interaction.own(player, name);
            if (warp == null) interaction.send(player, "not-found-v2");
            else if (!service.manages(player, service.island(warp.islandId()), ACCESS)) interaction.send(player, "no-permission");
            else {
                var entries = service.repository().whitelist(warp.id());
                if (entries.isEmpty()) interaction.send(player, "empty-v2");
                for (UUID id : entries) player.sendMessage(Component.text(java.util.Objects.toString(service.api().players().resolveName(id), id.toString())));
            }
            return 1;
        }

        @Sub(value = "warp whitelist <name> add <owner>", category = "teleport", desc = "as_warps:warps.cmd-whitelistadd")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int whitelistadd(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "online_players") String owner) {
            interaction.respond(player, service.whitelist(player, interaction.own(player, name), owner, true));
            return 1;
        }

        @Sub(value = "warp whitelist <name> remove <owner>", category = "teleport", desc = "as_warps:warps.cmd-whitelistremove")
        @Perm(value = WarpsPermissions.ACCESS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int whitelistremove(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "online_players") String owner) {
            interaction.respond(player, service.whitelist(player, interaction.own(player, name), owner, false));
            return 1;
        }

        @Sub(value = "warp sponsor <name> <tier>", category = "teleport", desc = "as_warps:warps.cmd-sponsor")
        @Perm(value = WarpsPermissions.SPONSOR, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        @Cooldown("2s")
        private int sponsor(Player player, @Arg(suggest = "as_warps:own_warps") String name, @Arg(suggest = "as_warps:sponsor_tiers") String tier) {
            service.sponsor().confirm(player, interaction.own(player, name), tier, () -> {});
            return 1;
        }

        @Sub(value = "warp del <name>", category = "teleport", desc = "as_warps:warps.cmd-delete")
        @Perm(value = WarpsPermissions.MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @Confirm
        private int delete(Player player, @Arg(suggest = "as_warps:own_warps") String name) {
            interaction.respond(player, service.delete(player, interaction.own(player, name)));
            return 1;
        }

    }

    private record ShortcutCommands(WarpsInteraction interaction) {
        @Sub(value = "[name] [owner] [password]", category = "teleport", desc = "as_warps:warps.cmd-warp")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int shortcut(Player player, @Arg(suggest = "as_warps:public_warps") String name, @Arg(suggest = "online_players") String owner, String password) {
            if (name == null) interaction.open(player, "public-warps", WarpDirectory.Browser.DEFAULT, null);
            else interaction.teleport(player, name, owner, password, true);
            return 1;
        }

        @Sub(value = "my", category = "teleport", desc = "as_warps:warps.cmd-list")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int my(Player player) {
            interaction.open(player, "warps", WarpDirectory.Browser.DEFAULT, null);
            return 1;
        }

        @Sub(value = "fav", category = "teleport", desc = "as_warps:warps.cmd-favorites")
        @Perm(value = WarpsPermissions.FAVORITE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int fav(Player player) {
            interaction.open(player, "favorite-warps", WarpDirectory.Browser.DEFAULT, null);
            return 1;
        }

        @Sub(value = "search <query>", category = "teleport", desc = "as_warps:warps.cmd-search")
        @Perm(value = WarpsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int search(Player player, @Arg(greedy = true) String query) {
            interaction.open(player, "public-warps", new WarpDirectory.Browser("", WarpSortMode.POPULAR, query), null);
            return 1;
        }

        @Sub(value = "random [category]", category = "teleport", desc = "as_warps:warps.cmd-random")
        @Perm(value = WarpsPermissions.RANDOM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @Cooldown("3s")
        private int random(Player player, @Arg(suggest = "as_warps:categories") String category) {
            interaction.random(player, category == null ? "" : WarpRecord.norm(category));
            return 1;
        }

    }

    private record AdminCommands(WarpService service) {
        @Sub(value = "warps delete <owner> <name>", category = "warps", desc = "as_warps:warps.admin-delwarp-desc")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int delete(CommandSender sender, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            moderate(sender, service.named(owner, name), "delete");
            return 1;
        }

        @Sub(value = "warps unpublish <owner> <name>", category = "warps", desc = "as_warps:warps.cmd-admin-unpublish")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int unpublish(CommandSender sender, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            moderate(sender, service.named(owner, name), "unpublish");
            return 1;
        }

        @Sub(value = "warps unsponsor <owner> <name>", category = "warps", desc = "as_warps:warps.cmd-admin-unsponsor")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int unsponsor(CommandSender sender, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            moderate(sender, service.named(owner, name), "unsponsor");
            return 1;
        }

        @Sub(value = "warps clearmeta <owner> <name>", category = "warps", desc = "as_warps:warps.cmd-admin-clearmeta")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int clearmeta(CommandSender sender, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            moderate(sender, service.named(owner, name), "clearmeta");
            return 1;
        }

        @Sub(value = "warps info <owner> <name>", category = "warps", desc = "as_warps:warps.cmd-admin-info")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int info(CommandSender sender, @Arg(suggest = "online_players") String owner, @Arg(suggest = "as_warps:public_warps") String name) {
            WarpRecord warp = service.named(owner, name);
            if (warp == null) send(sender, "not-found-v2");
            else {
                var at = warp.point();
                var messages = service.messages();
                messages.send(sender, locale(sender), "warps.admin-info",
                        Placeholder.unparsed("warp", warp.name()), Placeholder.unparsed("id", warp.id().toString()),
                        Placeholder.unparsed("category", warp.category()), Placeholder.unparsed("visits", Long.toString(warp.visits())),
                        Placeholder.unparsed("favorites", Integer.toString(service.repository().favoriteCount(warp.id()))),
                        Placeholder.unparsed("coords", at.worldName() + " " + at.x() + " " + at.y() + " " + at.z()),
                        Placeholder.unparsed("cost", service.api().economy().formatScaled(warp.visitCostScaled())),
                        Placeholder.unparsed("access", (warp.locked() ? "lock " : "") + (warp.hasPassword() ? "password " : "")
                                + (warp.whitelistEnabled() ? "whitelist" : "")),
                        Placeholder.unparsed("sponsor", warp.sponsoredUntil() == null ? "-" : Long.toString(
                                Math.max(0, java.time.Duration.between(java.time.Instant.now(), warp.sponsoredUntil()).toSeconds()))));
            }
            return 1;
        }

        private void moderate(CommandSender sender, WarpRecord warp, String operation) {
            UUID actor = sender instanceof Player player ? player.getUniqueId() : null;
            service.moderate(actor, warp, operation).whenComplete((status, error) -> {
                if (error != null) service.log("Warp moderation failed", error);
                Runnable feedback = () -> send(sender, error != null ? "operation-failed" : status);
                if (sender instanceof Player player) service.runOnPlayer(player, feedback, null);
                else feedback.run();
            });
        }

        private void send(CommandSender sender, String status) {
            service.messages().send(sender, locale(sender), "warps." + status);
        }

        private Locale locale(CommandSender sender) {
            return sender instanceof Player player ? player.locale() : service.messages().defaultLocale();
        }
    }
}
