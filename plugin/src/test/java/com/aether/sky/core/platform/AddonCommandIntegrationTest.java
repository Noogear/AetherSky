package com.aether.sky.core.platform;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.chat.TeamChatService;
import com.aether.sky.addon.perks.PerksFlags;
import com.aether.sky.addon.perks.PerksListener;
import com.aether.sky.addon.ui.UiAddon;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AddonCommandIntegrationTest {

    private final AetherSkyProvider api = mock(AetherSkyProvider.class, RETURNS_DEEP_STUBS);
    private final MessageBundle messages = mock(MessageBundle.class);
    private final GameModeAddon gameMode = mock(GameModeAddon.class);
    private final Player player = mock(Player.class);
    private final CommandSourceStack source = mock(CommandSourceStack.class);
    private final IslandCommandRegistryImpl registry;

    AddonCommandIntegrationTest() {
        var manager = mock(AddonManager.class);
        when(manager.activeGameMode()).thenReturn(Optional.of(gameMode));
        when(gameMode.gameModeId()).thenReturn("skyblock");
        when(gameMode.primaryCommand()).thenReturn("is");
        when(gameMode.supportsBlueprints()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(source.getSender()).thenReturn(player);
        registry = new IslandCommandRegistryImpl(manager);
        when(api.commandRegistry()).thenReturn(registry);
        registry.registerSharedSuggestions(api);
        registry.definePlayerRoot(gameMode, null, null, List.of());
        registry.defineAdminRoot("asky", null, List.of());
    }

    @Test
    void allCommandAddonsCompileAndTheirTypedRoutesAndOptionalTerminalsParse() throws Exception {
        register("biomes", "BiomesCommands");
        register("blueprints", "BlueprintCommands");
        register("visuals", "VisualCommands");
        register("warps", "WarpsCommands");
        register("chat", "ChatCommands");
        register("perks", "PerksCommands");
        registerAddon(new UiAddon(), "ui", "registerCommands");
        var dispatcher = dispatcher();

        // Enforce /asky <addon> ... admin prefix across all registered addon admin commands
        for (var entry : registry.commands().helpEntries(IslandCommandRegistryImpl.ADMIN_SLOT, null, null)) {
            if (!"core".equals(entry.ownerId())) {
                String owner = entry.ownerId();
                String literal = entry.literal();
                assertTrue(literal.equals(owner) || literal.startsWith(owner + " "),
                        () -> "Admin command for addon '" + owner + "' must start with '" + owner + "': " + literal);
            }
        }

        for (String command : List.of(
                "is island biome range 3 minecraft:plains", "asky biomes set Player minecraft:plains",
                "is island preview stop", "is island preview castle",
                "asky blueprints schem paste house", "asky blueprints schem paste house 90 true false true",
                "asky blueprints manage", "asky blueprints list", "asky blueprints info default",
                "is island hologram add a hello message", "is island npc spawn Shop keeper",
                "asky visuals npc spawn Player Guide", "asky visuals npc spawn Player Guide Skin say hi",
                "is warp", "is warp spawn", "is warp spawn Player", "is warp spawn Player secret", "is warp set spawn shop", "is warp public spawn on", "is warp move spawn", "is warp whitelist spawn add Player", "is warp search spawn shop",
                "asky warps delete Player spawn",
                "is chat", "is chat hello team", "is fly", "is fly off",
                "asky chat spy", "asky perks fly Player true", "asky ui Player panel"
        )) {
            var result = dispatcher.parse(command, source);
            assertFalse(result.getReader().canRead(), command);
            assertNotNull(result.getContext().getCommand(), command);
        }
    }

    @Test
    void chatAndFlyActuallyExecuteWithAndWithoutArguments() throws Exception {
        var chat = mock(TeamChatService.class);
        var perks = mock(PerksListener.class);
        var island = mock(Island.class);
        var meta = mock(PlayerMetaContainer.class);
        when(api.spatial().getIslandByMember(player.getUniqueId())).thenReturn(Optional.of(island));
        when(api.spatial().getIslandAt(player.getLocation())).thenReturn(Optional.of(island));
        when(api.players().meta(player.getUniqueId())).thenReturn(meta);
        when(meta.getOrDefault(PerksFlags.FLY_ENABLED, false)).thenReturn(false);
        when(perks.canFlyOnIsland(player, island)).thenReturn(true);
        register("chat", "ChatCommands", chat);
        register("perks", "PerksCommands", perks);
        var dispatcher = dispatcher();

        assertEquals(1, dispatcher.execute("is chat", source));
        assertEquals(1, dispatcher.execute("is chat hello team", source));
        verify(chat).toggleTeamChat(player.getUniqueId());
        verify(chat).dispatchTeamMessage(player, island, "hello team");

        assertEquals(1, dispatcher.execute("is fly", source));
        assertEquals(1, dispatcher.execute("is fly off", source));
        verify(meta).set(PerksFlags.FLY_ENABLED, true);
        verify(meta).set(PerksFlags.FLY_ENABLED, false);
    }

    @Test
    void migratedAddonCommandsDisappearFromAlreadyMountedTreesAndCanBeReattached() throws Exception {
        var reload = mock(Runnable.class);
        register("biomes", "BiomesCommands", reload);
        register("blueprints", "BlueprintCommands");
        register("visuals", "VisualCommands");
        register("warps", "WarpsCommands");
        var dispatcher = dispatcher();
        assertEquals(1, dispatcher.execute("asky biomes reload", source));
        verify(reload).run();

        for (var addon : List.of(
                new AddonRoute("biomes", "biome", "asky biomes reload", "as_biomes:admin"),
                new AddonRoute("blueprints", "preview", "is island preview stop", "as_blueprints:bundles"),
                new AddonRoute("visuals", "hologram", "is island hologram list", null),
                new AddonRoute("warps", "warp", "is warp", "as_warps:own_warps")
        )) {
            assertTrue(completions(dispatcher, addon.owner().equals("warps") ? "is " : "is island ").contains(addon.literal()));
            if (addon.suggester() != null) {
                assertNotNull(registry.commands().types().suggester(addon.suggester()));
            }
            assertTrue(registry.unregisterOwner(addon.owner()) > 0);
            assertFalse(completions(dispatcher, addon.owner().equals("warps") ? "is " : "is island ").contains(addon.literal()));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(addon.command(), source));
            if (addon.suggester() != null) {
                assertNull(registry.commands().types().suggester(addon.suggester()));
            }
        }

        var replacement = mock(Runnable.class);
        register("biomes", "BiomesCommands", replacement);
        assertTrue(completions(dispatcher, "is island ").contains("biome"));
        assertEquals(1, dispatcher.execute("asky biomes reload", source));
        verify(replacement).run();
        verifyNoMoreInteractions(reload);
    }

    private CommandDispatcher<CommandSourceStack> dispatcher() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(registry.buildPlayerRoot().orElseThrow());
        dispatcher.getRoot().addChild(registry.buildAdminRoot().orElseThrow());
        return dispatcher;
    }

    private List<String> completions(CommandDispatcher<CommandSourceStack> dispatcher, String input) {
        return dispatcher.getCompletionSuggestions(dispatcher.parse(input, source)).join().getList()
                .stream().map(suggestion -> suggestion.getText()).toList();
    }

    private void register(String owner, String className, Object... overrides) throws Exception {
        Class<?> commands = Class.forName("com.aether.sky.addon." + owner + "." + className);
        for (var method : commands.getDeclaredMethods()) {
            if (!method.getName().equals("registerAll")) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            Object[] args = new Object[types.length];
            args[0] = owner;
            args[1] = api;
            args[2] = messages;
            for (int i = 3; i < types.length; i++) {
                Class<?> type = types[i];
                args[i] = java.util.Arrays.stream(overrides).filter(type::isInstance).findFirst()
                        .orElseGet(() -> mock(type));
            }
            method.setAccessible(true);
            method.invoke(null, args);
            return;
        }
        fail("Missing command registration for " + owner);
    }

    private void registerAddon(Object addon, String owner, String methodName) throws Exception {
        var context = mock(AddonContext.class, RETURNS_DEEP_STUBS);
        when(context.commandRegistry()).thenReturn(registry);
        when(context.description().id()).thenReturn(owner);
        var method = addon.getClass().getDeclaredMethod(methodName, AddonContext.class);
        method.setAccessible(true);
        method.invoke(addon, context);
    }

    private record AddonRoute(String owner, String literal, String command, String suggester) {
    }
}
