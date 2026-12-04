package com.aether.sky.addon.visuals;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.command.SkyCommandSuggestions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Registers player ({@code /<gm> hologram}, {@code /<gm> npc}) and admin ({@code /asky hologram}, {@code /asky npc})
 * commands for {@code AS-Visuals}.
 */
final class VisualCommands {

    private static final String ADMIN_BYPASS = "aethersky.admin.bypass";

    private VisualCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visualService,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier
    ) {
        IslandCommandRegistry cmdReg = api.commandRegistry();
        SuggestionProvider<CommandSourceStack> onlinePlayers = (c, b) -> SkyCommandSuggestions.suggestMatching(
                Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), b);

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "hologram", "hologram [list|add <text>|remove <id>|clear]",
                        "as_visuals:visual.hologram-cmd-desc", null, "visuals", ownerAddonId
                ),
                gm -> buildPlayerHologramBranch(api, messages, visualService, manager, configSupplier)
        );

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "npc", "npc [list|spawn <name>|remove <id>|clear]",
                        "as_visuals:visual.npc-cmd-desc", null, "visuals", ownerAddonId
                ),
                gm -> buildPlayerNpcBranch(api, messages, visualService, manager, configSupplier)
        );

        cmdReg.attachAdminSubcommand(
                new IslandCommandRegistry.SubcommandMeta(
                        "hologram", "hologram <list|create|remove|clear> <player> ...",
                        "as_visuals:visual.admin-hologram-desc", "aethersky.admin", "visuals", ownerAddonId
                ),
                () -> buildAdminHologramBranch(api, messages, manager, configSupplier, onlinePlayers)
        );

        cmdReg.attachAdminSubcommand(
                new IslandCommandRegistry.SubcommandMeta(
                        "npc", "npc <list|spawn|remove|clear> <player> ...",
                        "as_visuals:visual.admin-npc-desc", "aethersky.admin", "visuals", ownerAddonId
                ),
                () -> buildAdminNpcBranch(api, messages, manager, onlinePlayers)
        );
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPlayerHologramBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier
    ) {
        return Commands.literal("hologram")
                .requires(s -> s.getSender() instanceof Player)
                .executes(c -> listPlayerHolograms(api, messages, visuals, c.getSource()))
                .then(Commands.literal("list")
                        .executes(c -> listPlayerHolograms(api, messages, visuals, c.getSource())))
                .then(Commands.literal("add")
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(c -> addPlayerHologram(api, messages, visuals, manager, configSupplier,
                                        c.getSource(), StringArgumentType.getString(c, "text")))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(c -> removePlayerHologram(api, messages, visuals, manager,
                                        c.getSource(), StringArgumentType.getString(c, "id")))))
                .then(Commands.literal("clear")
                        .executes(c -> clearPlayerHolograms(api, messages, visuals, manager, c.getSource())));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPlayerNpcBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier
    ) {
        return Commands.literal("npc")
                .requires(s -> s.getSender() instanceof Player)
                .executes(c -> listPlayerNpcs(api, messages, visuals, c.getSource()))
                .then(Commands.literal("list")
                        .executes(c -> listPlayerNpcs(api, messages, visuals, c.getSource())))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(c -> spawnPlayerNpc(api, messages, visuals, manager, configSupplier,
                                        c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(c -> removePlayerNpc(api, messages, visuals, manager,
                                        c.getSource(), StringArgumentType.getString(c, "id")))))
                .then(Commands.literal("clear")
                        .executes(c -> clearPlayerNpcs(api, messages, visuals, manager, c.getSource())));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAdminHologramBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("hologram")
                .then(Commands.literal("list")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminHoloList(api, messages, manager, configSupplier,
                                        ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("create")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(ctx -> adminHoloCreate(api, messages, manager, configSupplier,
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "text"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> adminHoloRemove(api, messages, manager,
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("clear")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminHoloClear(api, messages, manager,
                                        ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAdminNpcBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("npc")
                .then(Commands.literal("list")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminNpcList(api, messages, manager,
                                        ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> adminNpcSpawn(api, messages, manager,
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name"), null, null))
                                        .then(Commands.argument("skin", StringArgumentType.word())
                                                .executes(ctx -> adminNpcSpawn(api, messages, manager,
                                                        ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "skin"), null))
                                                .then(Commands.argument("command", StringArgumentType.greedyString())
                                                        .executes(ctx -> adminNpcSpawn(api, messages, manager,
                                                                ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                StringArgumentType.getString(ctx, "skin"),
                                                                StringArgumentType.getString(ctx, "command"))))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> adminNpcRemove(api, messages, manager,
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("clear")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminNpcClear(api, messages, manager,
                                        ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player")))));
    }

    private static Optional<Island> requireMemberIsland(AetherSkyProvider api, MessageBundle messages, Player p) {
        Optional<Island> isl = api.contextResolver().resolveForPlayer(p);
        if (isl.isEmpty()) {
            messages.send(p, "visual.no-island");
        }
        return isl;
    }

    private static Optional<Island> requireManagePerm(AetherSkyProvider api, MessageBundle messages, Player p) {
        Optional<Island> islOpt = requireMemberIsland(api, messages, p);
        if (islOpt.isEmpty()) {
            return Optional.empty();
        }
        Island isl = islOpt.get();
        if (p.hasPermission(ADMIN_BYPASS) || isl.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.MANAGE_SETTINGS)) {
            return islOpt;
        }
        messages.send(p, "visual.no-permission");
        return Optional.empty();
    }

    private static int listPlayerHolograms(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            CommandSourceStack src
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireMemberIsland(api, messages, p);
        if (isl.isEmpty()) return 1;
        HologramService svc = visuals.holograms();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        Collection<HologramHandle> list = svc.listForIsland(isl.get().id());
        messages.send(p, "hologram.list-header", Placeholder.unparsed("count", String.valueOf(list.size())));
        for (HologramHandle handle : list) {
            messages.send(p, "hologram.list-entry",
                    Placeholder.unparsed("id", handle.id().toString().substring(0, 8)),
                    Placeholder.unparsed("x", String.valueOf((int) Math.floor(handle.point().x()))),
                    Placeholder.unparsed("y", String.valueOf((int) Math.floor(handle.point().y()))),
                    Placeholder.unparsed("z", String.valueOf((int) Math.floor(handle.point().z()))));
        }
        return 1;
    }

    private static int addPlayerHologram(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier,
            CommandSourceStack src,
            String rawText
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = requireManagePerm(api, messages, p);
        if (islOpt.isEmpty()) return 1;
        Island isl = islOpt.get();
        if (!visuals.holograms().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!isl.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "visual.must-stand-inside");
            return 1;
        }
        int max = p.hasPermission(ADMIN_BYPASS)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "holograms", configSupplier.get().maxHologramsPerIsland());
        String delim = configSupplier.get().effectiveHologramLineDelimiter();
        var safeText = SafeMiniMessage.parseAndValidate(SafeProfile.SAFE_USER, rawText, 1, 256, 1024);
        if (!safeText.isOk() || safeText.text() == null) {
            messages.send(p, "visual.action-failed", Placeholder.unparsed("error", "invalid text"));
            return 1;
        }
        String sanitizedText = safeText.text().raw();
        List<String> lines = List.of(sanitizedText.split(Pattern.quote(delim), -1)).stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (lines.isEmpty()) {
            lines = List.of(sanitizedText);
        }
        try {
            var created = manager.addHologram(isl, IslandPoint.of(p.getLocation()), lines, max);
            messages.send(p, "hologram.created",
                    Placeholder.unparsed("id", created.id().substring(0, Math.min(8, created.id().length()))));
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage();
            if (msg != null && msg.startsWith("MAX_HOLOGRAMS_REACHED:")) {
                messages.send(p, "hologram.limit-reached",
                        Placeholder.unparsed("max", msg.substring("MAX_HOLOGRAMS_REACHED:".length())));
            } else {
                messages.send(p, "visual.unavailable");
            }
        }
        return 1;
    }

    private static int removePlayerHologram(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            CommandSourceStack src,
            String idPrefix
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireManagePerm(api, messages, p);
        if (isl.isEmpty()) return 1;
        if (!visuals.holograms().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!manager.removeHologram(isl.get(), idPrefix)) {
            messages.send(p, "hologram.not-found", Placeholder.unparsed("id", idPrefix));
            return 1;
        }
        messages.send(p, "hologram.removed", Placeholder.unparsed("id", idPrefix));
        return 1;
    }

    private static int clearPlayerHolograms(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            CommandSourceStack src
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireManagePerm(api, messages, p);
        if (isl.isEmpty()) return 1;
        if (!visuals.holograms().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        manager.clearHolograms(isl.get());
        messages.send(p, "hologram.cleared");
        return 1;
    }

    private static int listPlayerNpcs(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            CommandSourceStack src
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireMemberIsland(api, messages, p);
        if (isl.isEmpty()) return 1;
        NpcService svc = visuals.npcs();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        Collection<NpcHandle> list = svc.listForIsland(isl.get().id());
        messages.send(p, "npc.list-header", Placeholder.unparsed("count", String.valueOf(list.size())));
        for (NpcHandle handle : list) {
            messages.send(p, "npc.list-entry",
                    Placeholder.unparsed("id", handle.id().toString().substring(0, 8)),
                    Placeholder.component("name", handle.displayName()));
        }
        return 1;
    }

    private static int spawnPlayerNpc(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier,
            CommandSourceStack src,
            String name
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = requireManagePerm(api, messages, p);
        if (islOpt.isEmpty()) return 1;
        Island isl = islOpt.get();
        if (!visuals.npcs().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!isl.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "visual.must-stand-inside");
            return 1;
        }
        int max = p.hasPermission(ADMIN_BYPASS)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "npcs", configSupplier.get().maxNpcsPerIsland());
        String displayName = name.trim();
        String defaultMode = configSupplier.get().npcDefaultSkinMode();
        String skin = "NONE".equalsIgnoreCase(defaultMode) ? null : p.getName();
        int spIdx = displayName.indexOf(' ');
        if (spIdx > 0 && displayName.length() > 5 && displayName.regionMatches(true, 0, "skin:", 0, 5)) {
            String skinArg = displayName.substring(5, spIdx).trim();
            String rest = displayName.substring(spIdx + 1).trim();
            if (!rest.isEmpty()) {
                displayName = rest;
                skin = "none".equalsIgnoreCase(skinArg) ? null : skinArg;
            }
        }
        var safeName = SafeMiniMessage.parseAndValidate(SafeProfile.SAFE_USER, displayName, 1, 64, 256);
        if (!safeName.isOk() || safeName.text() == null) {
            messages.send(p, "visual.action-failed", Placeholder.unparsed("error", "invalid name"));
            return 1;
        }
        displayName = safeName.text().raw();
        try {
            var spawned = manager.spawnNpc(isl, IslandPoint.of(p.getLocation()), displayName, skin, null, max);
            messages.send(p, "npc.spawned",
                    Placeholder.unparsed("id", spawned.id().substring(0, Math.min(8, spawned.id().length()))));
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage();
            if (msg != null && msg.startsWith("MAX_NPCS_REACHED:")) {
                messages.send(p, "npc.limit-reached",
                        Placeholder.unparsed("max", msg.substring("MAX_NPCS_REACHED:".length())));
            } else {
                messages.send(p, "visual.unavailable");
            }
        }
        return 1;
    }

    private static int removePlayerNpc(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            CommandSourceStack src,
            String idPrefix
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireManagePerm(api, messages, p);
        if (isl.isEmpty()) return 1;
        if (!visuals.npcs().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!manager.removeNpc(isl.get(), idPrefix)) {
            messages.send(p, "npc.not-found", Placeholder.unparsed("id", idPrefix));
            return 1;
        }
        messages.send(p, "npc.removed", Placeholder.unparsed("id", idPrefix));
        return 1;
    }

    private static int clearPlayerNpcs(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            CommandSourceStack src
    ) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = requireManagePerm(api, messages, p);
        if (isl.isEmpty()) return 1;
        if (!visuals.npcs().isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        manager.clearNpcs(isl.get());
        messages.send(p, "npc.cleared");
        return 1;
    }

    private static int adminHoloList(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier,
            CommandSender sender,
            String playerName
    ) {
        Locale loc = localeOf(sender);
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        var list = manager.listHolograms(isl.get());
        messages.send(sender, loc, "hologram.admin-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        String delim = configSupplier.get().effectiveHologramLineDelimiter();
        for (var h : list) {
            messages.send(sender, loc, "hologram.admin-list-entry",
                    Placeholder.unparsed("id", h.id().substring(0, Math.min(8, h.id().length()))),
                    Placeholder.unparsed("world", h.world()),
                    Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", h.x())),
                    Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", h.y())),
                    Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", h.z())),
                    Placeholder.unparsed("text", String.join(" " + delim + " ", h.lines())));
        }
        return 1;
    }

    private static int adminHoloCreate(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier,
            CommandSender sender,
            String playerName,
            String rawText
    ) {
        if (!(sender instanceof Player p)) {
            messages.send(sender, localeOf(sender), "visual.admin-player-only");
            return 1;
        }
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        String delim = configSupplier.get().effectiveHologramLineDelimiter();
        List<String> lines = List.of(rawText.split(Pattern.quote(delim)));
        try {
            var created = manager.addHologram(isl.get(), IslandPoint.of(p.getLocation()), lines, Integer.MAX_VALUE);
            messages.send(p, "hologram.admin-created",
                    Placeholder.unparsed("id", created.id().substring(0, 8)),
                    Placeholder.unparsed("player", playerName));
        } catch (Throwable ex) {
            messages.send(p, "visual.action-failed", Placeholder.unparsed("error", String.valueOf(ex.getMessage())));
        }
        return 1;
    }

    private static int adminHoloRemove(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName,
            String id
    ) {
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        if (manager.removeHologram(isl.get(), id)) {
            messages.send(sender, localeOf(sender), "hologram.admin-removed", Placeholder.unparsed("id", id));
        } else {
            messages.send(sender, localeOf(sender), "hologram.admin-not-found", Placeholder.unparsed("id", id));
        }
        return 1;
    }

    private static int adminHoloClear(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName
    ) {
        resolveIslandByPlayer(api, messages, sender, playerName).ifPresent(isl -> {
            manager.clearHolograms(isl);
            messages.send(sender, localeOf(sender), "hologram.admin-cleared",
                    Placeholder.unparsed("player", playerName));
        });
        return 1;
    }

    private static int adminNpcList(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName
    ) {
        Locale loc = localeOf(sender);
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        var list = manager.listNpcs(isl.get());
        messages.send(sender, loc, "npc.admin-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (var n : list) {
            messages.send(sender, loc, "npc.admin-list-entry",
                    Placeholder.unparsed("id", n.id().substring(0, Math.min(8, n.id().length()))),
                    Placeholder.unparsed("name", n.displayName()),
                    Placeholder.unparsed("command", n.command() != null ? n.command() : "-"));
        }
        return 1;
    }

    private static int adminNpcSpawn(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName,
            String name,
            @Nullable String skin,
            @Nullable String command
    ) {
        if (!(sender instanceof Player p)) {
            messages.send(sender, localeOf(sender), "visual.admin-player-only");
            return 1;
        }
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        try {
            String effectiveSkin = "-".equals(skin) ? null : skin;
            var npc = manager.spawnNpc(isl.get(), IslandPoint.of(p.getLocation()), name, effectiveSkin, command, Integer.MAX_VALUE);
            messages.send(p, "npc.admin-spawned",
                    Placeholder.unparsed("id", npc.id().substring(0, 8)),
                    Placeholder.unparsed("player", playerName));
        } catch (Throwable ex) {
            messages.send(p, "visual.action-failed", Placeholder.unparsed("error", String.valueOf(ex.getMessage())));
        }
        return 1;
    }

    private static int adminNpcRemove(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName,
            String id
    ) {
        Optional<Island> isl = resolveIslandByPlayer(api, messages, sender, playerName);
        if (isl.isEmpty()) return 1;
        if (manager.removeNpc(isl.get(), id)) {
            messages.send(sender, localeOf(sender), "npc.admin-removed", Placeholder.unparsed("id", id));
        } else {
            messages.send(sender, localeOf(sender), "npc.admin-not-found", Placeholder.unparsed("id", id));
        }
        return 1;
    }

    private static int adminNpcClear(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            CommandSender sender,
            String playerName
    ) {
        resolveIslandByPlayer(api, messages, sender, playerName).ifPresent(isl -> {
            manager.clearNpcs(isl);
            messages.send(sender, localeOf(sender), "npc.admin-cleared",
                    Placeholder.unparsed("player", playerName));
        });
        return 1;
    }

    private static Optional<Island> resolveIslandByPlayer(
            AetherSkyProvider api,
            MessageBundle messages,
            CommandSender sender,
            String targetName
    ) {
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayerExact(targetName) : null;
        if (online != null) {
            Optional<Island> ctxOpt = api.contextResolver().resolveForPlayer(online);
            if (ctxOpt.isPresent()) {
                return ctxOpt;
            }
        }
        UUID uid = null;
        if (online != null) {
            uid = online.getUniqueId();
        } else if (Bukkit.getServer() != null) {
            OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(targetName);
            if (offline != null) {
                uid = offline.getUniqueId();
            }
        }
        if (uid != null) {
            Collection<Island> memberOf = api.spatial().getIslandsByMember(uid);
            if (!memberOf.isEmpty()) {
                return Optional.of(memberOf.iterator().next());
            }
        }
        messages.send(sender, localeOf(sender), "visual.admin-island-not-found",
                Placeholder.unparsed("player", targetName));
        return Optional.empty();
    }

    private static Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : Locale.SIMPLIFIED_CHINESE;
    }
}
