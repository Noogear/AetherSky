package com.aether.sky.addon.biomes;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.command.argument.SuggestionSource;
import com.aether.command.argument.Suggest;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers player ({@code /<gm> biome [gui|info|island|chunk|range|<biome>]})
 * and admin ({@code /asky biome <set|chunk|range|reload>}) subcommands.
 */
final class BiomesCommands {

    private BiomesCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            Runnable reloadAction
    ) {
        IslandCommandRegistry registry = api.commandRegistry();
        var commands = registry.commands();
        if (commands != null) {
            commands.registerSuggester(ownerAddonId, "as_biomes:admin", SuggestionSource.direct((ctx, builder) ->
                    Suggest.matchStrings(BiomeCatalog.allRegistrySuggestions(), builder)));
            commands.registerSuggester(ownerAddonId, "as_biomes:player", SuggestionSource.direct((ctx, builder) -> {
                Player player = ctx.player();
                if (player == null) {
                    return;
                }
                if (!service.config().enforceCatalogWhitelist() || player.hasPermission(BiomesFlags.ADMIN_BYPASS)) {
                    Suggest.matchStrings(BiomeCatalog.allRegistrySuggestions(), builder);
                    return;
                }
                World.Environment environment = player.getWorld() != null
                        ? player.getWorld().getEnvironment()
                        : World.Environment.NORMAL;
                for (var entry : service.catalog().entriesForEnvironment(environment)) {
                    if (entry.hasPermission(player)) {
                        Suggest.prefix(builder, entry.shortOrFullKey());
                    }
                }
            }));
        }
        registry.attachGameMode(null, ownerAddonId, new PlayerBiomeCommands(api, messages, service));
        registry.attachAdmin(ownerAddonId, new AdminBiomeCommands(api, messages, service, reloadAction));
    }

    private record PlayerBiomeCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service
    ) {
        @Sub(value = "island biome", usage = "island biome [gui|info|island|chunk|range|<biome>]", category = "island", desc = "as_biomes:biomes.cmd-desc")
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeCommand(Player actor, GameModeAddon gm) {
            return openGuiOrUsage(api, messages, service, gm, actor);
        }

        @Sub(value = "island biome gui", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeGuiCommand(Player actor, GameModeAddon gm) {
            return openGuiOrUsage(api, messages, service, gm, actor);
        }

        @Sub(value = "island biome info", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeInfoCommand(Player actor, GameModeAddon gm) {
            return showBiomeInfo(api, messages, service, gm, actor);
        }

        @Sub(value = "island biome island <biome>", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeIslandCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_biomes:player") NamespacedKey biome
        ) {
            return runPlayerChange(api, messages, service, gm, actor, biome, BiomeScope.ISLAND, 0);
        }

        @Sub(value = "island biome chunk <biome>", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeChunkCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_biomes:player") NamespacedKey biome
        ) {
            return runPlayerChange(api, messages, service, gm, actor, biome, BiomeScope.CHUNK, 0);
        }

        @Sub(value = "island biome range <radius> <biome>", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeRangeCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(min = 1, max = 512) int radius,
                @Arg(suggest = "as_biomes:player") NamespacedKey biome
        ) {
            return runPlayerChange(api, messages, service, gm, actor, biome, BiomeScope.RANGE, radius);
        }

        @Sub(value = "island biome <biome>", hidden = true)
        @Perm(value = SkyPermissions.PERK_BIOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int biomeWithBiome(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_biomes:player") NamespacedKey biome
        ) {
            BiomesConfig cfg = service.config();
            return runPlayerChange(api, messages, service, gm,
                    actor,
                    biome,
                    cfg.effectiveDefaultScope(),
                    cfg.defaultRangeRadius());
        }
    }

    private record AdminBiomeCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            Runnable reloadAction
    ) {
        @Sub(value = "biome reload", usage = "biome <set|chunk|range|reload>", category = "admin", desc = "as_biomes:biomes.admin-cmd-desc")
        @Perm(SkyPermissions.ADMIN_BIOME)
        private int biomeReloadCommand(CommandSender sender) {
            reloadAction.run();
            messages.send(sender, localeOf(sender), "biomes.reloaded");
            return 1;
        }

        @Sub(value = "biome set <player> <biome> [dimension]", hidden = true)
        @Perm(SkyPermissions.ADMIN_BIOME)
        private int biomeSetCommand(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                @Arg(suggest = "as_biomes:admin") NamespacedKey biome,
                @Arg(suggest = "sky:dimensions", def = "overworld") String dimension
        ) {
            return adminSetIslandBiome(api, messages, service, sender, player, biome, dimension);
        }

        @Sub(value = "biome chunk <biome>", hidden = true)
        @Perm(SkyPermissions.ADMIN_BIOME)
        private int biomeChunkCommand(Player actor, @Arg(suggest = "as_biomes:admin") NamespacedKey biome) {
            return adminLocalChange(api, messages, service, actor, biome, BiomeScope.CHUNK, 0);
        }

        @Sub(value = "biome range <radius> <biome>", hidden = true)
        @Perm(SkyPermissions.ADMIN_BIOME)
        private int biomeRangeCommand(
                Player actor,
                @Arg(min = 1, max = 512) int radius,
                @Arg(suggest = "as_biomes:admin") NamespacedKey biome
        ) {
            return adminLocalChange(api, messages, service, actor, biome, BiomeScope.RANGE, radius);
        }
    }

    private static int openGuiOrUsage(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            GameModeAddon gm,
            Player player
    ) {
        Optional<Island> islOpt = resolveIsland(api, player, gm);
        if (islOpt.isEmpty()) {
            messages.send(player, "biomes.no-island");
            return 0;
        }
        Island island = islOpt.get();
        if (api.addons().getAddon("as_ui").isPresent() && BiomesUiIntegration.openMenu(api, player, island, gm, service)) {
            return 1;
        }
        messages.send(player, "biomes.usage", Placeholder.unparsed("root", gm.primaryCommand()));
        return 1;
    }

    private static int showBiomeInfo(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            GameModeAddon gm,
            Player player
    ) {
        Optional<Island> islOpt = resolveIsland(api, player, gm);
        if (islOpt.isEmpty()) {
            messages.send(player, "biomes.no-island");
            return 0;
        }
        Island island = islOpt.get();
        Location loc = player.getLocation();
        World world = loc.getWorld();
        World.Environment env = world != null ? world.getEnvironment() : World.Environment.NORMAL;
        Component hereComp = Component.text("-");
        if (world != null) {
            Biome here = world.getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
            hereComp = BiomeCatalog.localizedName(here, here.getKey());
        }
        String recordedRaw = service.recordedIslandBiome(island, env).orElse(null);
        NamespacedKey recordedKey = BiomeCatalog.parseKey(recordedRaw);
        Component recordedComp = recordedKey != null
                ? BiomeCatalog.localizedName(BiomeCatalog.resolveBiome(recordedKey), recordedKey)
                : messages.render(player.locale(), "biomes.unknown-recorded");
        long cd = service.remainingCooldownSeconds(player);
        messages.send(player, "biomes.info",
                Placeholder.component("here", hereComp),
                Placeholder.component("island_biome", recordedComp),
                Placeholder.unparsed("dimension", env.name()),
                Placeholder.unparsed("backend", service.activeBackendId()),
                Placeholder.unparsed("cooldown", String.valueOf(cd)));
        return 1;
    }

    private static int runPlayerChange(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            GameModeAddon gm,
            Player player,
            NamespacedKey biomeKey,
            BiomeScope scope,
            int radius
    ) {
        Optional<Island> islOpt = resolveIsland(api, player, gm);
        if (islOpt.isEmpty()) {
            messages.send(player, "biomes.no-island");
            return 0;
        }
        service.changeBiomeAsPlayer(player, islOpt.get(), biomeKey, scope, radius)
                .thenAccept(result -> runOnPlayer(api, player, () -> sendResultFeedback(messages, player, result)));
        return 1;
    }

    private static int adminSetIslandBiome(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            CommandSender sender,
            String playerName,
            NamespacedKey biomeKey,
            String dimRaw
    ) {
        Locale loc = localeOf(sender);
        Optional<UUID> targetId = api.players().resolveUuid(playerName);
        if (targetId.isEmpty()) {
            messages.send(sender, loc, "biomes.admin-player-not-found", Placeholder.unparsed("player", playerName));
            return 0;
        }
        Player online = Bukkit.getPlayer(targetId.get());
        Optional<Island> islOpt = online != null
                ? api.contextResolver().resolveForPlayer(online)
                : api.contextResolver().resolveForOffline(targetId.get());
        if (islOpt.isEmpty()) {
            messages.send(sender, loc, "biomes.admin-island-not-found", Placeholder.unparsed("player", playerName));
            return 0;
        }
        World.Environment env = parseDimension(dimRaw);
        Player adminPlayer = sender instanceof Player p ? p : null;
        service.changeBiomeAsAdmin(adminPlayer, islOpt.get(), env, biomeKey, BiomeScope.ISLAND, null, 0)
                .thenAccept(res -> {
                    if (res.isSuccess()) {
                        messages.send(sender, loc, "biomes.admin-updated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("biome", BiomeCatalog.formatKey(res.biomeKey())),
                                Placeholder.unparsed("dimension", env.name()),
                                Placeholder.unparsed("chunks", String.valueOf(res.chunksUpdated())),
                                Placeholder.unparsed("ms", String.valueOf(res.elapsedMillis())),
                                Placeholder.unparsed("backend", String.valueOf(res.backendId())));
                    } else {
                        sendErrorToSender(messages, sender, loc, res);
                    }
                });
        return 1;
    }

    private static int adminLocalChange(
            AetherSkyProvider api,
            MessageBundle messages,
            BiomeService service,
            Player admin,
            NamespacedKey biomeKey,
            BiomeScope scope,
            int radius
    ) {
        Location loc = admin.getLocation();
        Optional<Island> islOpt = api.spatial().getIslandAt(loc);
        if (islOpt.isEmpty()) {
            messages.send(admin, "biomes.out-of-bounds");
            return 0;
        }
        World.Environment env = loc.getWorld() != null ? loc.getWorld().getEnvironment() : World.Environment.NORMAL;
        service.changeBiomeAsAdmin(admin, islOpt.get(), env, biomeKey, scope, loc, radius)
                .thenAccept(res -> runOnPlayer(api, admin, () -> sendResultFeedback(messages, admin, res)));
        return 1;
    }

    static void sendResultFeedback(MessageBundle messages, Player player, BiomeChangeResult res) {
        Locale loc = player.locale();
        if (res.isSuccess()) {
            Biome resolved = BiomeCatalog.resolveBiome(res.biomeKey());
            Component biomeDisplay = BiomeCatalog.localizedName(resolved, res.biomeKey());
            String scopeKey = switch (res.scope() != null ? res.scope() : BiomeScope.ISLAND) {
                case CHUNK -> "biomes.scope-chunk";
                case RANGE -> "biomes.scope-range";
                case ISLAND -> "biomes.scope-island";
            };
            messages.send(player, "biomes.applied",
                    Placeholder.component("biome", biomeDisplay),
                    Placeholder.component("scope", messages.render(loc, scopeKey)),
                    Placeholder.unparsed("chunks", String.valueOf(res.chunksUpdated())),
                    Placeholder.unparsed("ms", String.valueOf(res.elapsedMillis())),
                    Placeholder.unparsed("backend", String.valueOf(res.backendId())));
            return;
        }
        sendErrorToSender(messages, player, loc, res);
    }

    private static void sendErrorToSender(MessageBundle messages, CommandSender sender, Locale loc, BiomeChangeResult res) {
        String detail = res.detail() != null ? res.detail() : "";
        switch (res.status()) {
            case NO_PERMISSION -> messages.send(sender, loc, "biomes.no-permission");
            case UNKNOWN_BIOME -> messages.send(sender, loc, "biomes.unknown-biome", Placeholder.unparsed("biome", detail));
            case BIOME_NOT_ALLOWED -> messages.send(sender, loc, "biomes.not-allowed", Placeholder.unparsed("biome", detail));
            case DIMENSION_MISMATCH -> messages.send(sender, loc, "biomes.dimension-mismatch", Placeholder.unparsed("dimension", detail));
            case OUT_OF_BOUNDS -> messages.send(sender, loc, "biomes.out-of-bounds");
            case INVALID_RADIUS -> messages.send(sender, loc, "biomes.invalid-radius", Placeholder.unparsed("range", detail));
            case COOLDOWN -> messages.send(sender, loc, "biomes.on-cooldown", Placeholder.unparsed("seconds", detail));
            case IN_PROGRESS -> messages.send(sender, loc, "biomes.in-progress");
            case ECONOMY_UNAVAILABLE -> messages.send(sender, loc, "error.economy-unavailable");
            case BANK_NO_PERMISSION -> messages.send(sender, loc, "error.bank-no-permission");
            case INSUFFICIENT_FUNDS -> messages.send(sender, loc, "biomes.insufficient-funds", Placeholder.unparsed("cost", detail));
            case WORLD_UNAVAILABLE -> messages.send(sender, loc, "biomes.world-unavailable", Placeholder.unparsed("dimension", detail));
            case CANCELLED -> messages.send(sender, loc, "biomes.cancelled", Placeholder.unparsed("reason", detail));
            default -> messages.send(sender, loc, "biomes.failed", Placeholder.unparsed("error", detail));
        }
    }

    private static Optional<Island> resolveIsland(AetherSkyProvider api, Player player, GameModeAddon gm) {
        return api.spatial().getIslandAt(player.getLocation())
                .filter(i -> i.gameModeId().equals(gm.gameModeId()) && (i.membership().isTrusted(player.getUniqueId()) || api.isBypassing(player)))
                .or(() -> api.spatial().getIslandByMember(player.getUniqueId(), gm.gameModeId()))
                .or(() -> api.contextResolver().resolveForPlayer(player, gm.gameModeId()));
    }

    private static World.Environment parseDimension(String raw) {
        if (raw == null) {
            return World.Environment.NORMAL;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
    }

    private static Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : Locale.SIMPLIFIED_CHINESE;
    }

    private static void runOnPlayer(AetherSkyProvider api, Player player, Runnable task) {
        if (api.plugin() != null && api.plugin().isEnabled() && player.getScheduler() != null) {
            player.getScheduler().run(api.plugin(), t -> {
                if (player.isOnline()) {
                    task.run();
                }
            }, null);
        } else {
            task.run();
        }
    }
}
