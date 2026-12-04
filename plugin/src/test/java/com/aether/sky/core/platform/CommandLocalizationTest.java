package com.aether.sky.core.platform;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry.SubcommandMeta;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.command.CoreAdminCommands;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.config.CoreConfig;
import com.aether.text.SafeMiniMessage;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.NamespacedKey;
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
    private static final Pattern RAW_META = Pattern.compile(
            "new (?:IslandCommandRegistry\\.)?SubcommandMeta\\(\\s*\"[^\"]+\"\\s*,\\s*\"[^\"]+\"\\s*,\\s*\"([^\"]+)\"");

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
                        var desc = DESCRIPTION.matcher(annotations.group(1));
                        assertTrue(desc.find(), () -> addon + " command has no description key: " + annotations.group());
                        keys.add(desc.group(1));
                    }
                    RAW_META.matcher(sources).results().map(match -> match.group(1)).forEach(keys::add);
                    if (keys.isEmpty()) {
                        continue;
                    }
                    for (String file : LANGUAGES) {
                        var yaml = new YamlConfiguration();
                        yaml.load(addon.resolve("src/main/resources").resolve(file).toFile());
                        for (String key : keys) {
                            assertTrue(key.matches("as_[a-z0-9]+:[a-z0-9.-]+"), key);
                            String[] parts = key.split(":", 2);
                            assertTrue(sources.toString().contains("mountNamespace(\"" + parts[0] + "\""), key);
                            assertTrue(yaml.isString(parts[1]), () -> addon + "/" + file + " is missing " + key);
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
        when(addons.getGameMode("classic")).thenReturn(Optional.of(gameMode));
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

        try (var nativeArguments = mockStatic(ArgumentTypes.class);
             var mounted = messages.mountNamespace("as_warps", warps);
             var branch = registry.attachAdminSubcommand(new SubcommandMeta("delwarp", "delwarp <name>",
                     "as_warps:warps.admin-delwarp-desc", "addon.delwarp", "teleport", "warps"),
                     () -> Commands.literal("delwarp"))) {
            nativeArguments.when(ArgumentTypes::namespacedKey).thenReturn(NamespacedKeyArgument.INSTANCE);
            var dispatcher = new CommandDispatcher<CommandSourceStack>();
            dispatcher.getRoot().addChild(registry.buildGameModeRoot("classic").orElseThrow());
            dispatcher.getRoot().addChild(registry.buildAdminRoot().orElseThrow());
            var playerEntries = registry.commands().helpEntries("gm:classic", null, null);
            var adminEntries = registry.commands().helpEntries(IslandCommandRegistryImpl.ADMIN_SLOT, null, null);
            for (String file : LANGUAGES) {
                var yaml = new YamlConfiguration();
                try (var reader = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream("/" + file)),
                        StandardCharsets.UTF_8)) {
                    yaml.load(reader);
                }
                for (var entry : java.util.stream.Stream.concat(playerEntries.stream(), adminEntries.stream()).toList()) {
                    if (entry.ownerId().equals("core")) {
                        assertTrue(entry.descriptionKey().matches("cmd\\.[a-z-]+(?:\\.[a-z-]+)?"), entry::toString);
                        assertTrue(yaml.isString(entry.descriptionKey()), () -> file + " is missing " + entry.descriptionKey());
                    }
                }
            }
            int addonPage = 1 + (adminEntries.size() - 1) / 8;
            for (Locale locale : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
                boolean zh = locale.equals(Locale.SIMPLIFIED_CHINESE);
                var player = mock(Player.class);
                when(player.locale()).thenReturn(locale);
                when(player.hasPermission(anyString())).thenReturn(true);
                when(player.getUniqueId()).thenReturn(UUID.randomUUID());
                var source = mock(CommandSourceStack.class);
                when(source.getSender()).thenReturn(player);

                dispatcher.execute("is help 1 island", source);
                List<Component> island = collect(player);
                assertTrue(SafeMiniMessage.plainText(island.getFirst()).contains(zh ? "命令帮助" : "Help"));
                assertTrue(island.stream().flatMap(CommandLocalizationTest::clicks)
                        .anyMatch(ClickEvent.runCommand("/is help 2 island")::equals));
                assertTrue(island.stream().flatMap(CommandLocalizationTest::clicks)
                        .anyMatch(ClickEvent.suggestCommand("/is border ")::equals));

                dispatcher.execute("asky help " + addonPage, source);
                List<Component> admin = collect(player);
                String addonDescription = SafeMiniMessage.plainText(warps.render(locale, "warps.admin-delwarp-desc"));
                assertFalse(addonDescription.isBlank());
                assertTrue(admin.stream().map(SafeMiniMessage::plainText).anyMatch(line -> line.contains(addonDescription)));
                assertTrue(java.util.stream.Stream.concat(island.stream(), admin.stream()).map(SafeMiniMessage::plainText)
                        .noneMatch(line -> line.contains("AetherSky »") || line.contains("cmd.") || line.contains("<desc>")));

                dispatcher.execute("is reset missing", source);
                Component reset = collect(player).getFirst();
                String resetText = SafeMiniMessage.plainText(reset);
                assertTrue(resetText.contains(zh ? "重置当前空岛地形" : "resets the terrain"));
                assertEquals(1, resetText.split("AetherSky", -1).length - 1);
                assertTrue(clicks(reset).anyMatch(ClickEvent.runCommand("/is reset missing")::equals));

                dispatcher.execute("is delete", source);
                Component delete = collect(player).getFirst();
                assertTrue(SafeMiniMessage.plainText(delete).contains(zh ? "永久删除" : "permanently deletes"));
                assertTrue(clicks(delete).anyMatch(ClickEvent.runCommand("/is delete")::equals));

                when(player.hasPermission("aethersky.admin")).thenReturn(false);
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("asky help", source));
            }
        }
    }

    private static final class NamespacedKeyArgument {
        private static final com.mojang.brigadier.arguments.ArgumentType<NamespacedKey> INSTANCE =
                reader -> NamespacedKey.fromString(reader.readUnquotedString());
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
}
