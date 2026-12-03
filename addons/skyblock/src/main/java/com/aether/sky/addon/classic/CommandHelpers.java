package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TriState;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Shared command validation, suggestion providers, localization, and async helpers for classic Skyblock commands.
 */
final class CommandHelpers {

    static final String BYPASS_PERMISSION = "aethersky.admin.bypass";

    final ClassicSkyblockAddon addon;
    final AetherSkyProvider api;
    final MessageBundle messages;

    CommandHelpers(ClassicSkyblockAddon addon, AetherSkyProvider api, MessageBundle messages) {
        this.addon = addon;
        this.api = api;
        this.messages = messages;
    }

    SuggestionProvider<CommandSourceStack> onlinePlayers() {
        return (c, b) -> com.aether.command.CommandHelpers.suggestOnlinePlayers(b);
    }

    SuggestionProvider<CommandSourceStack> permissionSuggestions() {
        return (c, b) -> com.aether.command.CommandHelpers.suggestMatching(
                api.permissions().allPermissions().stream().map(p -> p.key().getKey()).toList(), b);
    }

    SuggestionProvider<CommandSourceStack> settingSuggestions() {
        return (c, b) -> com.aether.command.CommandHelpers.suggestMatching(
                api.permissions().allSettings().stream().map(s -> s.key().getKey()).toList(), b);
    }

    SuggestionProvider<CommandSourceStack> groupSuggestions(boolean forSettings) {
        return (c, b) -> com.aether.command.CommandHelpers.suggestMatching(
                orderedGroups(forSettings).stream().map(g -> g.id().getKey()).toList(), b);
    }

    SuggestionProvider<CommandSourceStack> stateSuggestions() {
        return (c, b) -> com.aether.command.CommandHelpers.suggestMatching(List.of("allow", "deny", "inherit"), b);
    }

    SuggestionProvider<CommandSourceStack> templateSuggestions() {
        return (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (PermissionTemplate tpl : api.templates().listPresets()) {
                if (tpl.key().toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(tpl.key());
                }
            }
            if (c.getSource().getSender() instanceof Player p) {
                for (PermissionTemplate tpl : api.templates().listOwnerTemplates(p.getUniqueId())) {
                    if (tpl.key().toLowerCase(Locale.ROOT).startsWith(rem)) {
                        b.suggest(tpl.key());
                    }
                }
            }
            return b.buildFuture();
        };
    }

    SuggestionProvider<CommandSourceStack> biomeSuggestions() {
        return (c, b) -> {
            String rem = b.getRemainingLowerCase();
            try {
                for (Biome biome : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME)) {
                    String k = biome.key().value();
                    if (k.startsWith(rem)) {
                        b.suggest(k);
                    }
                }
            } catch (Throwable ignored) {
            }
            return b.buildFuture();
        };
    }

    Optional<Island> requireMemberIsland(Player p) {
        Optional<Island> isl = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (isl.isEmpty()) {
            messages.send(p, "common.not-in-island");
        }
        return isl;
    }

    Optional<Island> requireContextIsland(Player p) {
        Optional<Island> isl = api.spatial().getIslandAt(p.getLocation())
                .or(() -> api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId()));
        if (isl.isEmpty()) {
            messages.send(p, "common.no-island-here");
        }
        return isl;
    }

    Optional<Island> requireOwnerIsland(Player p) {
        Optional<Island> isl = api.spatial().getIslandByOwner(p.getUniqueId(), addon.gameModeId());
        if (isl.isEmpty()) {
            messages.send(p, "common.only-owner");
        }
        return isl;
    }

    Optional<Island> requireManagePerm(Player p, IslandPermission perm) {
        Optional<Island> isl = requireMemberIsland(p);
        if (isl.isEmpty()) {
            return Optional.empty();
        }
        if (!isl.get().permissions().hasPermission(p.getUniqueId(), perm) && !p.hasPermission(BYPASS_PERMISSION)) {
            TagResolver flagTag = Placeholder.component("flag", localizedPermissionName(p.locale(), perm));
            messages.send(p, "common.missing-permission", flagTag);
            return Optional.empty();
        }
        return isl;
    }

    @Nullable UUID resolveKnownPlayer(Player requester, String name) {
        Optional<UUID> resolved = api.players().resolveUuid(name);
        if (resolved.isPresent()) {
            return resolved.get();
        }
        messages.send(requester, "common.unknown-player", Placeholder.unparsed("player", name));
        return null;
    }

    String resolveDisplayName(UUID playerId) {
        return api.players().resolveName(playerId);
    }

    void teleportWithFeedback(Player p, CompletableFuture<Boolean> tpFuture, String unsafeKey) {
        api.teleports().teleportWithWarmup(p, () -> tpFuture).thenAccept(ok -> {
            if (!ok) {
                messages.send(p, unsafeKey);
            }
        });
    }

    Component localizedPermissionName(Locale locale, IslandPermission permission) {
        String key = "permissions." + permission.key().getKey();
        return api.messages().hasKey(locale, key)
                ? api.messages().render(locale, key)
                : Component.text(permission.key().asString());
    }

    Component localizedSettingName(Locale locale, IslandSetting setting) {
        String key = "settings." + setting.key().getKey();
        return api.messages().hasKey(locale, key)
                ? api.messages().render(locale, key)
                : Component.text(setting.key().getKey());
    }

    Component localizedGroupName(Locale locale, FlagGroup group) {
        return api.messages().hasKey(locale, group.displayKey())
                ? api.messages().render(locale, group.displayKey())
                : Component.text(group.id().getKey());
    }

    List<FlagGroup> orderedGroups(boolean forSettings) {
        List<FlagGroup> groups = new ArrayList<>();
        for (FlagGroup group : api.permissions().allGroups()) {
            boolean matches = forSettings
                    ? api.permissions().allSettings().stream().anyMatch(s -> s.group().equals(group))
                    : api.permissions().allPermissions().stream().anyMatch(p -> p.group().equals(group));
            if (matches) {
                groups.add(group);
            }
        }
        groups.sort(Comparator.comparingInt(FlagGroup::order));
        return groups;
    }

    FlagGroup resolveGroup(@Nullable String rawGroup, boolean forSettings) {
        List<FlagGroup> candidates = orderedGroups(forSettings);
        if (rawGroup != null && !rawGroup.isBlank()) {
            String trimmed = rawGroup.trim().toLowerCase(Locale.ROOT);
            for (FlagGroup g : candidates) {
                if (g.id().getKey().equalsIgnoreCase(trimmed) || g.id().asString().equalsIgnoreCase(trimmed)) {
                    return g;
                }
            }
        }
        if (!candidates.isEmpty()) {
            return candidates.getFirst();
        }
        return forSettings ? BuiltInFlagGroups.ENVIRONMENT : BuiltInFlagGroups.BLOCKS;
    }

    Component renderGroupTabs(Player player, String cmdPrefix, FlagGroup activeGroup, boolean forSettings) {
        List<Component> tabs = new ArrayList<>();
        for (FlagGroup g : orderedGroups(forSettings)) {
            boolean active = g.equals(activeGroup);
            Component label = localizedGroupName(player.locale(), g);
            tabs.add(messages.render(player.locale(),
                            active ? "common.group-tab-active" : "common.group-tab",
                            Placeholder.component("name", label))
                    .clickEvent(ClickEvent.runCommand(cmdPrefix + " " + g.id().getKey())));
        }
        return Component.join(JoinConfiguration.separator(Component.space()), tabs);
    }

    Component triStateComponent(Locale locale, TriState state) {
        return switch (state) {
            case ALLOW -> messages.render(locale, "common.state-allow");
            case DENY -> messages.render(locale, "common.state-deny");
            case INHERIT -> messages.render(locale, "common.state-inherit");
        };
    }

    Component triStateButtons(Locale locale, String cmdPrefix, TriState current) {
        Component allow = triButton(locale, current == TriState.ALLOW, "allow", NamedTextColor.GREEN, "[✓*]", "[✓]")
                .clickEvent(ClickEvent.runCommand(cmdPrefix + " allow"));
        Component deny = triButton(locale, current == TriState.DENY, "deny", NamedTextColor.RED, "[✗*]", "[✗]")
                .clickEvent(ClickEvent.runCommand(cmdPrefix + " deny"));
        Component inherit = triButton(locale, current == TriState.INHERIT, "inherit", NamedTextColor.GRAY, "[○*]", "[○]")
                .clickEvent(ClickEvent.runCommand(cmdPrefix + " inherit"));
        return allow.append(Component.space()).append(deny).append(Component.space()).append(inherit);
    }

    private Component triButton(Locale locale, boolean active, String id, NamedTextColor color, String activeFallback, String inactiveFallback) {
        String key = "common.tri-btn." + id + (active ? "-active" : "");
        if (messages.hasKey(locale, key)) {
            return messages.render(locale, key);
        }
        return styleTriBtn(Component.text(active ? activeFallback : inactiveFallback, color), active);
    }

    private static Component styleTriBtn(Component c, boolean active) {
        return active ? c.decorate(TextDecoration.BOLD) : c;
    }

    Component boolComponent(Locale locale, boolean value) {
        return messages.render(locale, value ? "common.state-yes" : "common.state-no");
    }

    Component formatMinutesComponent(Locale locale, @Nullable Integer minutes) {
        if (minutes == null || minutes <= 0) {
            return messages.render(locale, "common.permanent");
        }
        if (minutes >= 60 && minutes % 60 == 0) {
            long hours = minutes / 60L;
            return messages.hasKey(locale, "common.unit-hours")
                    ? messages.render(locale, "common.unit-hours", Placeholder.unparsed("hours", String.valueOf(hours)))
                    : Component.text(hours + "h");
        }
        return messages.hasKey(locale, "common.unit-minutes")
                ? messages.render(locale, "common.unit-minutes", Placeholder.unparsed("minutes", String.valueOf(minutes)))
                : Component.text(minutes + "m");
    }

    Component formatRemaining(Locale locale, IslandCoop coop, Instant now) {
        if (coop.expiresAt() == null) {
            return messages.render(locale, "common.permanent");
        }
        Duration rem = Duration.between(now, coop.expiresAt());
        if (rem.isNegative() || rem.isZero()) {
            return messages.hasKey(locale, "common.unit-seconds")
                    ? messages.render(locale, "common.unit-seconds", Placeholder.unparsed("seconds", "0"))
                    : Component.text("0s");
        }
        long sec = rem.toSeconds();
        if (sec >= 3600) {
            long hours = sec / 3600L;
            long mins = (sec % 3600L) / 60L;
            return messages.hasKey(locale, "common.unit-hours-minutes")
                    ? messages.render(locale, "common.unit-hours-minutes",
                            Placeholder.unparsed("hours", String.valueOf(hours)),
                            Placeholder.unparsed("minutes", String.valueOf(mins)))
                    : Component.text(hours + "h" + mins + "m");
        }
        if (sec >= 60) {
            long mins = sec / 60L;
            return messages.hasKey(locale, "common.unit-minutes")
                    ? messages.render(locale, "common.unit-minutes", Placeholder.unparsed("minutes", String.valueOf(mins)))
                    : Component.text(mins + "m");
        }
        return messages.hasKey(locale, "common.unit-seconds")
                ? messages.render(locale, "common.unit-seconds", Placeholder.unparsed("seconds", String.valueOf(sec)))
                : Component.text(sec + "s");
    }

    static String extractTemplateKey(NamespacedKey key) {
        return "minecraft".equals(key.getNamespace()) ? key.getKey() : key.asString();
    }

    static boolean containsCauseMessage(@Nullable Throwable err, String token) {
        Throwable cur = err;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains(token)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    static @Nullable String extractCauseValue(@Nullable Throwable err, String prefixToken) {
        Throwable cur = err;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains(prefixToken)) {
                int idx = msg.indexOf(prefixToken);
                return msg.substring(idx + prefixToken.length()).trim();
            }
            cur = cur.getCause();
        }
        return null;
    }

    static <E extends Enum<E>> @Nullable E parseEnum(Class<E> enumType, String raw) {
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static TriState parseTriState(String raw) {
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "ALLOW", "TRUE", "ON", "YES" -> TriState.ALLOW;
            case "DENY", "FALSE", "OFF", "NO" -> TriState.DENY;
            default -> TriState.INHERIT;
        };
    }
}
