package com.aether.sky.addon.chat;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.sync.ClusterSyncBus;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatAddonTest {

    @Test
    void teamChatPublishesCustomChannelAndRespectsCoopInclusion(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configFile = tempDir.resolve("config.yml");
        ChatConfig cfg = manager.load(ChatConfig.class, configFile).get();
        assertTrue(Files.exists(configFile));
        assertFalse(cfg.includeCoopInTeamChat());

        MessageBundle messages = MessageBundle.builder(manager, tempDir.resolve("lang"))
                .defaultLocale(Locale.US)
                .defaults(ResourceProvider.fromClassLoader(ChatAddon.class.getClassLoader()),
                        DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        UUID ownerId = UUID.randomUUID();
        UUID coopId = UUID.randomUUID();
        UUID islandId = UUID.randomUUID();

        Island island = mock(Island.class);
        IslandMembership membership = mock(IslandMembership.class);
        IslandCoop coop = new IslandCoop(coopId, ownerId, null, Instant.now(), null, true, false);
        when(island.id()).thenReturn(islandId);
        when(island.owner()).thenReturn(ownerId);
        when(island.membership()).thenReturn(membership);
        when(membership.members()).thenReturn(List.of());
        when(membership.coops()).thenReturn(List.of(coop));

        SpatialIndex spatial = mock(SpatialIndex.class);
        when(spatial.getIslandById(islandId)).thenReturn(Optional.of(island));

        ClusterSyncBus syncBus = mock(ClusterSyncBus.class);
        when(syncBus.isDistributed()).thenReturn(true);

        boolean[] includeCoop = {false};
        TeamChatService svc = new TeamChatService(spatial, messages, () -> new ChatConfig(includeCoop[0]));
        svc.setSyncBus(syncBus);
        svc.setContextResolver(mock(IslandContextResolver.class));

        Player owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(ownerId);
        when(owner.getName()).thenReturn("Owner");
        when(owner.isOnline()).thenReturn(true);
        when(owner.locale()).thenReturn(Locale.US);

        Player coopPlayer = mock(Player.class);
        when(coopPlayer.getUniqueId()).thenReturn(coopId);
        when(coopPlayer.isOnline()).thenReturn(true);
        when(coopPlayer.locale()).thenReturn(Locale.US);

        Server server = mock(Server.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(ownerId)).thenReturn(owner);
            bukkit.when(() -> Bukkit.getPlayer(coopId)).thenReturn(coopPlayer);

            assertTrue(svc.toggleTeamChat(ownerId));
            assertTrue(svc.isTeamChatEnabled(ownerId));

            assertTrue(svc.dispatchTeamMessage(owner, island, "hello team"));
            verify(syncBus).publishCustom(TeamChatService.SYNC_CHANNEL, islandId, ownerId, "Owner|hello team");
            verify(owner, times(1)).sendMessage(any(Component.class));
            verify(coopPlayer, never()).sendMessage(any(Component.class));

            // Enable coop inclusion and deliver remote sync message
            includeCoop[0] = true;
            svc.handleRemoteMessage(new ClusterSyncBus.CustomSyncMessage(
                    TeamChatService.SYNC_CHANNEL, islandId, ownerId, "node-b", "Owner|remote msg"));
            verify(owner, times(2)).sendMessage(any(Component.class));
            verify(coopPlayer, times(1)).sendMessage(any(Component.class));
        }
    }
}
