package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.MessageTemplate;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Player-facing island visual commands ({@code /is hologram ...} and {@code /is npc ...})
 * backed strictly by {@code aether-sky-api} visual services and addon configuration limits.
 */
final class ClassicVisualSubcommands {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final CommandHelpers h;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;
    private final MessageBundle messages;

    ClassicVisualSubcommands(CommandHelpers h) {
        this.h = h;
        this.addon = h.addon;
        this.api = h.api;
        this.messages = h.messages;
    }

    void attachAll(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("hologram")
                        .executes(c -> listHolograms(c.getSource()))
                        .then(Commands.literal("list").executes(c -> listHolograms(c.getSource())))
                        .then(Commands.literal("add")
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(c -> addHologram(c.getSource(), StringArgumentType.getString(c, "text")))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(c -> removeHologram(c.getSource(), StringArgumentType.getString(c, "id")))))
                        .then(Commands.literal("clear").executes(c -> clearHolograms(c.getSource()))))
                .then(Commands.literal("npc")
                        .executes(c -> listNpcs(c.getSource()))
                        .then(Commands.literal("list").executes(c -> listNpcs(c.getSource())))
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(c -> spawnNpc(c.getSource(), StringArgumentType.getString(c, "name")))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(c -> removeNpc(c.getSource(), StringArgumentType.getString(c, "id")))))
                        .then(Commands.literal("clear").executes(c -> clearNpcs(c.getSource()))));
    }

    private int listHolograms(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        HologramService svc = api.visuals().holograms();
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

    private int addHologram(CommandSourceStack src, String rawText) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        HologramService svc = api.visuals().holograms();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!isl.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "home.must-stand-inside");
            return 1;
        }
        int max = p.hasPermission(CommandHelpers.BYPASS_PERMISSION)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "holograms", api.visuals().maxHologramsPerIsland());
        String delim = api.visuals().hologramLineDelimiter();
        List<String> lines = List.of(rawText.split(java.util.regex.Pattern.quote(delim), -1)).stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (lines.isEmpty()) {
            lines = List.of(rawText);
        }
        try {
            String createdId = api.visuals().addPersistedHologram(isl, IslandPoint.of(p.getLocation()), lines, max);
            messages.send(p, "hologram.created", Placeholder.unparsed("id", createdId.substring(0, Math.min(8, createdId.length()))));
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage();
            if (msg != null && msg.startsWith("MAX_HOLOGRAMS_REACHED:")) {
                messages.send(p, "hologram.limit-reached", Placeholder.unparsed("max", msg.substring("MAX_HOLOGRAMS_REACHED:".length())));
            } else {
                messages.send(p, "visual.unavailable");
            }
        }
        return 1;
    }

    private int removeHologram(CommandSourceStack src, String idPrefix) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        HologramService svc = api.visuals().holograms();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!api.visuals().removePersistedHologram(isl.get(), idPrefix)) {
            messages.send(p, "hologram.not-found", Placeholder.unparsed("id", idPrefix));
            return 1;
        }
        messages.send(p, "hologram.removed", Placeholder.unparsed("id", idPrefix));
        return 1;
    }

    private int clearHolograms(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        HologramService svc = api.visuals().holograms();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        api.visuals().clearPersistedHolograms(isl.get());
        messages.send(p, "hologram.cleared");
        return 1;
    }

    private int listNpcs(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        NpcService svc = api.visuals().npcs();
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

    private int spawnNpc(CommandSourceStack src, String name) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        NpcService svc = api.visuals().npcs();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!isl.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "home.must-stand-inside");
            return 1;
        }
        int max = p.hasPermission(CommandHelpers.BYPASS_PERMISSION)
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(p, isl, "npcs", api.visuals().maxNpcsPerIsland());
        String displayName = name.trim();
        String defaultMode = api.visuals().defaultNpcSkinMode();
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
        try {
            String spawnedId = api.visuals().spawnPersistedNpc(isl, IslandPoint.of(p.getLocation()), displayName, skin, null, max);
            messages.send(p, "npc.spawned", Placeholder.unparsed("id", spawnedId.substring(0, Math.min(8, spawnedId.length()))));
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage();
            if (msg != null && msg.startsWith("MAX_NPCS_REACHED:")) {
                messages.send(p, "npc.limit-reached", Placeholder.unparsed("max", msg.substring("MAX_NPCS_REACHED:".length())));
            } else {
                messages.send(p, "visual.unavailable");
            }
        }
        return 1;
    }

    private int removeNpc(CommandSourceStack src, String idPrefix) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        NpcService svc = api.visuals().npcs();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        if (!api.visuals().removePersistedNpc(isl.get(), idPrefix)) {
            messages.send(p, "npc.not-found", Placeholder.unparsed("id", idPrefix));
            return 1;
        }
        messages.send(p, "npc.removed", Placeholder.unparsed("id", idPrefix));
        return 1;
    }

    private int clearNpcs(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        NpcService svc = api.visuals().npcs();
        if (!svc.isAvailable()) {
            messages.send(p, "visual.unavailable");
            return 1;
        }
        api.visuals().clearPersistedNpcs(isl.get());
        messages.send(p, "npc.cleared");
        return 1;
    }
}
