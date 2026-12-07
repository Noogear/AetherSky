package com.aether.sky.addon.visuals;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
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

    private static final String ADMIN_BYPASS = SkyPermissions.BYPASS_PROTECTION;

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
        IslandCommandRegistry registry = api.commandRegistry();
        registry.attachPlayer(ownerAddonId,
                new PlayerVisualCommands(api, messages, visualService, manager, configSupplier));
        registry.attachAdmin(ownerAddonId, new AdminVisualCommands(api, messages, manager, configSupplier));
    }

    private record PlayerVisualCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            AddonVisualService visuals,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier
    ) {
        @Sub(value = "island hologram", usage = "island hologram [list|add <text>|remove <id>|clear]", category = "visuals", desc = "as_visuals:visual.hologram-cmd-desc")
        @Perm(value = VisualsPermissions.HOLOGRAM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int hologramCommand(Player actor) {
            return listPlayerHolograms(api, messages, visuals, actor);
        }

        @Sub(value = "island hologram list", hidden = true)
        @Perm(value = VisualsPermissions.HOLOGRAM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int hologramListCommand(Player actor) {
            return listPlayerHolograms(api, messages, visuals, actor);
        }

        @Sub(value = "island hologram add <text...>", hidden = true)
        @Perm(value = VisualsPermissions.HOLOGRAM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int hologramAddCommand(Player actor, String text) {
            return addPlayerHologram(api, messages, visuals, manager, configSupplier, actor, text);
        }

        @Sub(value = "island hologram remove <id>", hidden = true)
        @Perm(value = VisualsPermissions.HOLOGRAM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int hologramRemoveCommand(Player actor, String id) {
            return removePlayerHologram(api, messages, visuals, manager, actor, id);
        }

        @Sub(value = "island hologram clear", hidden = true)
        @Perm(value = VisualsPermissions.HOLOGRAM, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int hologramClearCommand(Player actor) {
            return clearPlayerHolograms(api, messages, visuals, manager, actor);
        }

        @Sub(value = "island npc", usage = "island npc [list|spawn <name>|remove <id>|clear]", category = "visuals", desc = "as_visuals:visual.npc-cmd-desc")
        @Perm(value = VisualsPermissions.NPC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int npcCommand(Player actor) {
            return listPlayerNpcs(api, messages, visuals, actor);
        }

        @Sub(value = "island npc list", hidden = true)
        @Perm(value = VisualsPermissions.NPC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int npcListCommand(Player actor) {
            return listPlayerNpcs(api, messages, visuals, actor);
        }

        @Sub(value = "island npc spawn <name...>", hidden = true)
        @Perm(value = VisualsPermissions.NPC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int npcSpawnCommand(Player actor, String name) {
            return spawnPlayerNpc(api, messages, visuals, manager, configSupplier, actor, name);
        }

        @Sub(value = "island npc remove <id>", hidden = true)
        @Perm(value = VisualsPermissions.NPC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int npcRemoveCommand(Player actor, String id) {
            return removePlayerNpc(api, messages, visuals, manager, actor, id);
        }

        @Sub(value = "island npc clear", hidden = true)
        @Perm(value = VisualsPermissions.NPC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int npcClearCommand(Player actor) {
            return clearPlayerNpcs(api, messages, visuals, manager, actor);
        }
    }

    private record AdminVisualCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            IslandVisualManager manager,
            Supplier<VisualsConfig> configSupplier
    ) {
        @Sub(value = "visuals hologram list <player>", usage = "visuals hologram <list|create|remove|clear> <player> ...", category = "visuals", desc = "as_visuals:visual.admin-hologram-desc")
        @Perm(VisualsPermissions.ADMIN)
        private int hologramListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
            return adminHoloList(api, messages, manager, configSupplier, sender, player);
        }

        @Sub(value = "visuals hologram create <player> <text...>", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int hologramCreateCommand(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                String text
        ) {
            return adminHoloCreate(api, messages, manager, configSupplier, sender, player, text);
        }

        @Sub(value = "visuals hologram remove <player> <id>", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int hologramRemoveCommand(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                String id
        ) {
            return adminHoloRemove(api, messages, manager, sender, player, id);
        }

        @Sub(value = "visuals hologram clear <player>", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int hologramClearCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
            return adminHoloClear(api, messages, manager, sender, player);
        }

        @Sub(value = "visuals npc list <player>", usage = "visuals npc <list|spawn|remove|clear> <player> ...", category = "visuals", desc = "as_visuals:visual.admin-npc-desc")
        @Perm(VisualsPermissions.ADMIN)
        private int npcListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
            return adminNpcList(api, messages, manager, sender, player);
        }

        @Sub(value = "visuals npc spawn <player> <name> [skin] [command...]", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int npcSpawnCommand(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                String name,
                @Nullable String skin,
                @Nullable String command
        ) {
            return adminNpcSpawn(api, messages, manager, sender, player, name, skin, command);
        }

        @Sub(value = "visuals npc remove <player> <id>", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int npcRemoveCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String id) {
            return adminNpcRemove(api, messages, manager, sender, player, id);
        }

        @Sub(value = "visuals npc clear <player>", hidden = true)
        @Perm(VisualsPermissions.ADMIN)
        private int npcClearCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
            return adminNpcClear(api, messages, manager, sender, player);
        }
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
            Player p
    ) {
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
            Player p,
            String rawText
    ) {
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
        int max = p.hasPermission(SkyPermissions.BYPASS_LIMITS)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "visuals", "holograms", configSupplier.get().maxHologramsPerIsland());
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
            Player p,
            String idPrefix
    ) {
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
            Player p
    ) {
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
            Player p
    ) {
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
            Player p,
            String name
    ) {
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
        int max = p.hasPermission(SkyPermissions.BYPASS_LIMITS)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "visuals", "npcs", configSupplier.get().maxNpcsPerIsland());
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
            Player p,
            String idPrefix
    ) {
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
            Player p
    ) {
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
            Optional<Island> memberOf = api.spatial().getIslandByMember(uid);
            if (memberOf.isPresent()) {
                return memberOf;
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
