package com.aether.sky.core.platform;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.command.dsl.CommandSpec;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.command.CoreAdminCommands;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.config.CoreConfig;
import com.aether.text.SafeMiniMessage;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigNode;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.InputStreamReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class CommandLocalizationTest {
    private static final List<String> LANGUAGES = List.of("lang/en_US.yml", "lang/zh_CN.yml");
    private static final Path ADDONS = Path.of("../addons");
    private static final Pattern SUB = Pattern.compile("@Sub\\(([^)]*)\\)");
    private static final Pattern DESCRIPTION = Pattern.compile("\\bdesc\\s*=\\s*\"([^\"]+)\"");
    @Test
    void addonCommandsDeclareKeysInBothLanguagesAndMountTheirNamespace() throws Exception {
        try (var modules = Files.list(ADDONS)) {
            for (Path addon : modules.filter(path -> Files.isDirectory(path.resolve("src/main/java"))).toList()) {
                Path javaSources = addon.resolve("src/main/java");
                try (var files = Files.walk(javaSources)) {
                    var sources = new StringBuilder();
                    for (Path source : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                        sources.append(Files.readString(source)).append('\n');
                    }
                    var keys = new java.util.HashSet<String>();
                    var annotations = SUB.matcher(sources);
                    while (annotations.find()) {
                        if (annotations.group(1).contains("hidden = true")) {
                            continue;
                        }
                        var desc = DESCRIPTION.matcher(annotations.group(1));
                        assertTrue(desc.find(), () -> addon + " command has no description key: " + annotations.group());
                        keys.add(desc.group(1));
                    }
                    if (keys.isEmpty()) {
                        continue;
                    }
                    for (String file : LANGUAGES) {
                        ConfigNode.MapNode yaml;
                        try (var reader = Files.newBufferedReader(addon.resolve("src/main/resources").resolve(file), StandardCharsets.UTF_8)) {
                            yaml = YamlFormat.create().parse(file, reader, new ConfigDiagnostics());
                        }
                        for (String key : keys) {
                            assertTrue(key.matches("as_[a-z0-9]+:[a-z0-9.-]+"), key);
                            String[] parts = key.split(":", 2);
                            assertTrue(sources.toString().contains("mountNamespace(\"" + parts[0] + "\""), key);
                            assertTrue(isYamlString(yaml, parts[1]), () -> addon + "/" + file + " is missing " + key);
                        }
                    }
                }
            }
        }
    }

    @Test
    void localizedPlayerAndAdminHelpIncludeCoreAndMountedAddonBranches(@TempDir Path temp) throws Exception {
        MessageBundle messages = load(temp.resolve("core"), getClass().getClassLoader()::getResourceAsStream);
        MessageBundle warps = load(temp.resolve("warps"), path -> {
            try {
                return Files.newInputStream(ADDONS.resolve("warps/src/main/resources").resolve(path));
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        });
        var gameMode = mock(GameModeAddon.class);
        when(gameMode.gameModeId()).thenReturn("classic");
        when(gameMode.primaryCommand()).thenReturn("is");
        when(gameMode.registerCorePlayerCommands()).thenReturn(true);
        when(gameMode.allowBlueprintChoiceOnReset()).thenReturn(true);
        var addons = mock(AddonManager.class);
        when(addons.activeGameMode()).thenReturn(Optional.of(gameMode));
        var registry = new IslandCommandRegistryImpl(addons, null, messages);
        var core = mock(AetherSkyCore.class);
        var config = mock(CoreConfig.class);
        when(core.messages()).thenReturn(messages);
        when(core.commandRegistry()).thenReturn(registry);
        when(core.commandRegistryImpl()).thenReturn(registry);
        when(core.config()).thenReturn(config);
        when(config.effectiveCommands()).thenReturn(new CoreConfig.CommandSection("asky", List.of(), null));
        CoreIslandPlayerCommands.installBaselineSubcommands(registry, core);
        CoreIslandPlayerCommands.registerGameModeRoot(registry, core, gameMode);
        CoreAdminCommands.register(core);

        try (var mounted = messages.mountNamespace("as_warps", warps);
             var branch = registry.attachAdminSpec(CommandSpec.route("warps delete <player> <name>")
                     .desc("as_warps:warps.admin-delwarp-desc").perm(com.aether.sky.api.permission.SkyPermissions.ADMIN_MODERATE)
                     .category("teleport").owner("warps").exec(ctx -> 1))) {
            var dispatcher = new CommandDispatcher<CommandSourceStack>();
            dispatcher.getRoot().addChild(registry.buildPlayerRoot().orElseThrow());
            dispatcher.getRoot().addChild(registry.buildAdminRoot().orElseThrow());
            var playerEntries = registry.commands().helpEntries(IslandCommandRegistryImpl.PLAYER_SLOT, null, null);
            var adminEntries = registry.commands().helpEntries(IslandCommandRegistryImpl.ADMIN_SLOT, null, null);
            for (String file : LANGUAGES) {
                ConfigNode.MapNode yaml;
                try (var reader = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream("/" + file)),
                        StandardCharsets.UTF_8)) {
                    yaml = YamlFormat.create().parse(file, reader, new ConfigDiagnostics());
                }
                for (var entry : java.util.stream.Stream.concat(playerEntries.stream(), adminEntries.stream()).toList()) {
                    if (entry.ownerId().equals("core")) {
                        assertTrue(entry.descriptionKey().matches("cmd\\.[a-z-]+(?:\\.[a-z-]+)?"), entry::toString);
                        assertTrue(isYamlString(yaml, entry.descriptionKey()), () -> file + " is missing " + entry.descriptionKey());
                    }
                }
            }
            for (Locale locale : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
                boolean zh = locale.equals(Locale.SIMPLIFIED_CHINESE);
                var player = mock(Player.class);
                when(player.locale()).thenReturn(locale);
                when(player.hasPermission(anyString())).thenReturn(true);
                when(player.getUniqueId()).thenReturn(UUID.randomUUID());
                var source = mock(CommandSourceStack.class);
                when(source.getSender()).thenReturn(player);

                var resolver = mock(com.aether.sky.api.island.IslandContextResolver.class);
                var ui = mock(com.aether.sky.api.ui.UiService.class);
                var teleports = mock(com.aether.sky.api.island.TeleportService.class);
                when(core.contextResolver()).thenReturn(resolver);
                when(core.ui()).thenReturn(ui);
                when(core.teleports()).thenReturn(teleports);
                var players = mock(com.aether.sky.api.player.PlayerDataService.class);
                when(core.players()).thenReturn(players);
                when(players.meta(player.getUniqueId())).thenReturn(mock(com.aether.sky.api.player.PlayerMetaContainer.class));
                when(ui.isAvailable()).thenReturn(true);

                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_CREATE)).thenReturn(false);
                assertEquals(0, dispatcher.execute("is", source));
                String deniedCreate = SafeMiniMessage.plainText(collect(player).getFirst());
                assertTrue(deniedCreate.contains(com.aether.sky.api.permission.SkyPermissions.PLAYER_CREATE), deniedCreate);
                assertTrue(deniedCreate.contains(zh ? "没有权限使用此功能" : "do not have permission to use this feature"), deniedCreate);

                var owned = mock(com.aether.sky.api.island.Island.class);
                when(resolver.resolveForPlayer(player)).thenReturn(Optional.of(owned));
                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_PANEL)).thenReturn(false);
                assertEquals(1, dispatcher.execute("is", source));
                verify(teleports).teleportToIsland(player, owned, "default");

                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_HOME)).thenReturn(false);
                assertEquals(0, dispatcher.execute("is", source));
                String deniedPanel = SafeMiniMessage.plainText(collect(player).getFirst());
                assertTrue(deniedPanel.contains(com.aether.sky.api.permission.SkyPermissions.PLAYER_PANEL), deniedPanel);

                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_CREATE)).thenReturn(true);
                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_PANEL)).thenReturn(true);
                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.PLAYER_HOME)).thenReturn(true);

                dispatcher.execute("is prefs help 1 island", source);
                List<Component> island = collect(player);
                assertTrue(SafeMiniMessage.plainText(island.getFirst()).contains(zh ? "命令帮助" : "Help"));
                assertTrue(island.stream().flatMap(CommandLocalizationTest::clicks)
                        .anyMatch(ClickEvent.runCommand("/is prefs help 2 island")::equals));
                assertTrue(island.stream().flatMap(CommandLocalizationTest::clicks)
                        .anyMatch(ClickEvent.suggestCommand("/is island border ")::equals));

                dispatcher.execute("asky help 1 teleport", source);
                List<Component> admin = collect(player);
                String addonDescription = SafeMiniMessage.plainText(warps.render(locale, "warps.admin-delwarp-desc"));
                assertFalse(addonDescription.isBlank());
                assertTrue(admin.stream().map(SafeMiniMessage::plainText).anyMatch(line -> line.contains(addonDescription)));
                assertTrue(java.util.stream.Stream.concat(island.stream(), admin.stream()).map(SafeMiniMessage::plainText)
                        .noneMatch(line -> line.contains("AetherSky »") || line.contains("cmd.") || line.contains("<desc>")));

                when(gameMode.allowBlueprintChoiceOnReset()).thenReturn(false);
                assertEquals(0, dispatcher.execute("is island reset missing", source));
                assertTrue(collect(player).stream().flatMap(CommandLocalizationTest::clicks).findAny().isEmpty());
                when(gameMode.allowBlueprintChoiceOnReset()).thenReturn(true);

                dispatcher.execute("is island reset missing", source);
                Component reset = collect(player).getFirst();
                String resetText = SafeMiniMessage.plainText(reset);
                assertTrue(resetText.contains(zh ? "重置当前空岛地形" : "resets the terrain"));
                assertEquals(1, resetText.split("AetherSky", -1).length - 1);
                assertTrue(clicks(reset).anyMatch(ClickEvent.runCommand("/is island reset missing")::equals));

                dispatcher.execute("is island delete", source);
                Component delete = collect(player).getFirst();
                assertTrue(SafeMiniMessage.plainText(delete).contains(zh ? "永久删除" : "permanently deletes"));
                assertTrue(clicks(delete).anyMatch(ClickEvent.runCommand("/is island delete")::equals));

                var removedCoreResets = dispatcher.parse("asky player resets Player 2", source);
                assertTrue(removedCoreResets.getReader().canRead() || removedCoreResets.getContext().getCommand() == null,
                        "asky player resets must no longer live in Core (moved to /asky skyblock resets)");
                var createAdmin = dispatcher.parse("asky create Player", source);
                assertFalse(createAdmin.getReader().canRead());
                assertNotNull(createAdmin.getContext().getCommand());
                var warpsDeleteAdmin = dispatcher.parse("asky warps delete Player spawn", source);
                assertFalse(warpsDeleteAdmin.getReader().canRead());
                assertNotNull(warpsDeleteAdmin.getContext().getCommand());

                when(player.hasPermission(anyString())).thenReturn(false);
                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.ADMIN_MODERATE)).thenReturn(true);
                dispatcher.execute("asky help", source);
                assertTrue(collect(player).stream().map(SafeMiniMessage::plainText)
                        .anyMatch(line -> line.contains(addonDescription)));
                when(player.hasPermission(anyString())).thenReturn(false);
                when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.ADMIN_MODERATE)).thenReturn(false);
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("asky help", source));
            }
        }
    }

    private static MessageBundle load(Path directory, ResourceProvider resources) {
        return MessageBundle.builder(ConfigManager.builder().format(YamlFormat.create()).build(), directory)
                .defaults(resources, LANGUAGES.toArray(String[]::new)).load();
    }

    private static List<Component> collect(Player player) {
        var captor = ArgumentCaptor.forClass(Component.class);
        verify(player, atLeastOnce()).sendMessage(captor.capture());
        clearInvocations(player);
        return captor.getAllValues();
    }

    private static java.util.stream.Stream<ClickEvent> clicks(Component component) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.ofNullable(component.clickEvent()),
                component.children().stream().flatMap(CommandLocalizationTest::clicks));
    }

    private static boolean isYamlString(ConfigNode.MapNode root, String dotPath) {
        ConfigNode cur = root;
        for (String seg : dotPath.split("\\.")) {
            if (!(cur instanceof ConfigNode.MapNode m)) return false;
            cur = m.child(seg);
        }
        return cur instanceof ConfigNode.ScalarNode s && s.value() instanceof String;
    }
}
