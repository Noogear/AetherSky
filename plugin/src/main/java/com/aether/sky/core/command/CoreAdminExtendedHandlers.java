package com.aether.sky.core.command;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.visual.IslandVisualManager;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import static com.aether.sky.core.command.CoreAdminCommands.localeOf;
import static com.aether.sky.core.command.CoreAdminCommands.requirePlayer;
import static com.aether.sky.core.command.CoreAdminCommands.resolveIslandByPlayer;
import static com.aether.sky.core.command.CoreAdminCommands.resolvePlayerUuid;
import static com.aether.sky.core.command.CoreAdminCommands.runAsync;

/**
 * Permission/setting/preset/player admin subcommand handlers extracted from {@link CoreAdminExtendedCommands}.
 */
final class CoreAdminExtendedHandlers {
    private CoreAdminExtendedHandlers() {}

    static int permsList(AetherSkyCore core, CommandSender sender, @Nullable String groupFilter) {
        Locale loc = localeOf(sender);
        List<IslandPermission> list = new ArrayList<>();
        for (IslandPermission p : core.permissions().allPermissions()) {
            if (groupFilter == null || p.group().id().getKey().equalsIgnoreCase(groupFilter)) {
                list.add(p);
            }
        }
        core.messages().send(sender, loc, "admin.perms-header",
                Placeholder.unparsed("group", groupFilter != null ? groupFilter : "ALL"),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandPermission p : list) {
            core.messages().send(sender, loc, "admin.perms-entry",
                    Placeholder.unparsed("key", p.key().asString()),
                    Placeholder.unparsed("parent", p.parent() != null ? p.parent().key().getKey() : "-"),
                    Placeholder.unparsed("guest", String.valueOf(p.defaultGuest())),
                    Placeholder.unparsed("member", String.valueOf(p.defaultMember())));
        }
        return 1;
    }

    static int settingsList(AetherSkyCore core, CommandSender sender, @Nullable String groupFilter) {
        Locale loc = localeOf(sender);
        List<IslandSetting> list = new ArrayList<>();
        for (IslandSetting s : core.permissions().allSettings()) {
            if (groupFilter == null || s.group().id().getKey().equalsIgnoreCase(groupFilter)) {
                list.add(s);
            }
        }
        core.messages().send(sender, loc, "admin.settings-header",
                Placeholder.unparsed("group", groupFilter != null ? groupFilter : "ALL"),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandSetting s : list) {
            core.messages().send(sender, loc, "admin.settings-entry",
                    Placeholder.unparsed("key", s.key().asString()),
                    Placeholder.unparsed("parent", s.parent() != null ? s.parent().key().getKey() : "-"),
                    Placeholder.unparsed("default_val", String.valueOf(s.defaultValue())));
        }
        return 1;
    }

    static int presetList(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        var presets = core.templates().listPresets();
        core.messages().send(sender, loc, "admin.preset-list-header", Placeholder.unparsed("count", String.valueOf(presets.size())));
        for (PermissionTemplate t : presets) {
            core.messages().send(sender, loc, "admin.preset-list-entry",
                    Placeholder.unparsed("key", t.key()),
                    Placeholder.unparsed("scope", t.scope().name()),
                    Placeholder.unparsed("name", t.displayName()),
                    Placeholder.unparsed("linked", String.valueOf(core.templates().linkedIslands(t.id()).size())));
        }
        return 1;
    }

    static int presetReload(AetherSkyCore core, CommandSender sender) {
        core.templates().reloadPresets().thenAccept(count ->
                core.messages().send(sender, localeOf(sender), "admin.preset-reloaded",
                        Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    static int presetCreate(AetherSkyCore core, CommandSender sender, String key, String scopeStr, @Nullable String displayName) {
        TemplateScope scope;
        try {
            scope = TemplateScope.valueOf(scopeStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid scope"));
            return 1;
        }
        String name = (displayName != null && !displayName.isBlank()) ? displayName : key;
        runAsync(core, sender, localeOf(sender), core.mutableTemplates().saveServerPreset(key, name, scope, Map.of()),
                "admin.preset-created", Placeholder.unparsed("key", key), Placeholder.unparsed("scope", scope.name()));
        return 1;
    }

    static int presetSet(AetherSkyCore core, CommandSender sender, String key, String flagRaw, String stateRaw) {
        Locale loc = localeOf(sender);
        Optional<PermissionTemplate> tplOpt = core.templates().findTemplate(key, null);
        if (tplOpt.isEmpty()) {
            core.messages().send(sender, loc, "admin.preset-not-found", Placeholder.unparsed("key", key));
            return 1;
        }
        PermissionTemplate tpl = tplOpt.get();
        NamespacedKey flagKey = tpl.scope() == TemplateScope.SETTING
                ? core.permissions().getSetting(flagRaw).map(IslandSetting::key).orElse(null)
                : core.permissions().getPermission(flagRaw).map(IslandPermission::key).orElse(null);
        if (flagKey == null) {
            core.messages().send(sender, loc, "admin.action-failed", Placeholder.unparsed("error", "Unknown flag: " + flagRaw));
            return 1;
        }
        TriState state = parseTriState(stateRaw);
        Map<NamespacedKey, TriState> entries = new LinkedHashMap<>(tpl.entries());
        if (state == TriState.INHERIT) {
            entries.remove(flagKey);
        } else {
            entries.put(flagKey, state);
        }
        runAsync(core, sender, loc, core.mutableTemplates().saveServerPreset(tpl.key(), tpl.displayName(), tpl.scope(), entries),
                "admin.preset-updated", Placeholder.unparsed("key", tpl.key()),
                Placeholder.unparsed("flag", flagKey.getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int presetDelete(AetherSkyCore core, CommandSender sender, String key) {
        Locale loc = localeOf(sender);
        core.mutableTemplates().deleteServerPreset(key).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, loc, "admin.preset-deleted", Placeholder.unparsed("key", key));
            } else {
                core.messages().send(sender, loc, "admin.preset-not-found", Placeholder.unparsed("key", key));
            }
        });
        return 1;
    }

    static int playerInfo(AetherSkyCore core, CommandSender sender, String playerName) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        PlayerProfile profile = core.players().getOrDefault(pid);
        core.messages().send(sender, localeOf(sender), "admin.player-info",
                Placeholder.unparsed("player", core.players().resolveName(pid)),
                Placeholder.unparsed("uuid", pid.toString()),
                Placeholder.unparsed("resets", String.valueOf(profile.resetCount())),
                Placeholder.unparsed("border", profile.effectiveBorderColor().name()),
                Placeholder.unparsed("border_enabled", String.valueOf(profile.borderEnabled())),
                Placeholder.unparsed("fly", String.valueOf(profile.flyEnabled())),
                Placeholder.unparsed("ui", profile.uiPreference().name()),
                Placeholder.unparsed("locale", profile.preferredLocale() != null ? profile.preferredLocale() : "auto"));
        return 1;
    }

    static int playerBorder(AetherSkyCore core, CommandSender sender, String playerName, String colorStr) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        BorderColor color;
        try {
            color = BorderColor.valueOf(colorStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid color"));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.players().updateBorder(pid, color, color != BorderColor.OFF),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "border"), Placeholder.unparsed("value", color.name()));
        return 1;
    }

    static int playerFly(AetherSkyCore core, CommandSender sender, String playerName, boolean enabled) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        runAsync(core, sender, localeOf(sender), core.players().updateFly(pid, enabled),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "fly"), Placeholder.unparsed("value", String.valueOf(enabled)));
        return 1;
    }

    static int playerUi(AetherSkyCore core, CommandSender sender, String playerName, String modeStr) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        UiPreference pref;
        try {
            pref = UiPreference.valueOf(modeStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid UI mode"));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.players().updateUiPreference(pid, pref),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "ui"), Placeholder.unparsed("value", pref.name()));
        return 1;
    }

    static int playerLang(AetherSkyCore core, CommandSender sender, String playerName, String localeTag) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        String val = "reset".equalsIgnoreCase(localeTag) || "auto".equalsIgnoreCase(localeTag) ? null : localeTag;
        runAsync(core, sender, localeOf(sender), core.players().updateLocale(pid, val),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "locale"), Placeholder.unparsed("value", val != null ? val : "auto"));
        return 1;
    }

    static TriState parseTriState(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "allow", "true", "on", "yes" -> TriState.ALLOW;
            case "deny", "false", "off", "no" -> TriState.DENY;
            default -> TriState.INHERIT;
        };
    }

    static String extractKey(NamespacedKey key) {
        return "minecraft".equals(key.getNamespace()) ? key.getKey() : key.asString();
    }
}
