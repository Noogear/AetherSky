package com.aether.sky.addon.chat;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.event.IslandChatEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.sync.ClusterSyncBus;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Island team chat toggle, one-shot delivery, admin spy toggle, and custom {@link ClusterSyncBus} fan-out.
 */
public final class TeamChatService implements Listener {

    public static final String SPY_PERMISSION = SkyPermissions.ADMIN_SPY;
    public static final NamespacedKey SYNC_CHANNEL = new NamespacedKey("as_chat", "team");

    private final SpatialIndex spatial;
    private final MessageBundle messages;
    private final Set<UUID> toggledPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spyAdmins = ConcurrentHashMap.newKeySet();
    private volatile @Nullable ClusterSyncBus syncBus;
    private volatile @Nullable IslandContextResolver contextResolver;
    private volatile Supplier<ChatConfig> configSupplier = () -> ChatConfig.DEFAULTS;

    public TeamChatService(
            SpatialIndex spatial,
            MessageBundle messages,
            Supplier<ChatConfig> configSupplier
    ) {
        this.spatial = spatial;
        this.messages = messages;
        this.configSupplier = configSupplier != null ? configSupplier : () -> ChatConfig.DEFAULTS;
    }

    public void setContextResolver(@Nullable IslandContextResolver contextResolver) {
        this.contextResolver = contextResolver;
    }

    public void setSyncBus(@Nullable ClusterSyncBus syncBus) {
        this.syncBus = syncBus;
    }

    private void collectTeamRecipients(Island island, Set<UUID> recipients) {
        recipients.add(island.owner());
        for (IslandMember member : island.membership().members()) {
            recipients.add(member.playerId());
        }
        ChatConfig cfg = configSupplier.get();
        if (cfg != null && cfg.includeCoopInTeamChat()) {
            Instant now = Instant.now();
            for (IslandCoop coop : island.membership().coops()) {
                if (!coop.isExpired(now)) {
                    recipients.add(coop.playerId());
                }
            }
        }
    }

    public void handleRemoteMessage(ClusterSyncBus.CustomSyncMessage msg) {
        if (msg == null || msg.islandId() == null || msg.payload() == null || msg.payload().isBlank()) {
            return;
        }
        deliverRemoteTeamMessage(msg.islandId(), msg.payload());
    }

    public void deliverRemoteTeamMessage(UUID islandId, String payload) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        int sep = payload.indexOf('|');
        if (sep <= 0) {
            return;
        }
        String senderName = payload.substring(0, sep);
        String text = payload.substring(sep + 1);
        spatial.getIslandById(islandId).ifPresent(island -> {
            Set<UUID> recipients = new HashSet<>();
            collectTeamRecipients(island, recipients);
            for (UUID memberId : recipients) {
                Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(memberId) : null;
                if (online != null && online.isOnline()) {
                    online.sendMessage(messages.render(
                            online.locale(),
                            "chat.team-format",
                            Placeholder.unparsed("player", senderName),
                            Placeholder.unparsed("message", text)
                    ));
                }
            }
        });
    }

    public boolean isTeamChatEnabled(UUID playerId) {
        return toggledPlayers.contains(playerId);
    }

    public boolean toggleTeamChat(UUID playerId) {
        if (!toggledPlayers.add(playerId)) {
            toggledPlayers.remove(playerId);
            return false;
        }
        return true;
    }

    public void setTeamChat(UUID playerId, boolean enabled) {
        if (enabled) {
            toggledPlayers.add(playerId);
        } else {
            toggledPlayers.remove(playerId);
        }
    }

    public boolean toggleSpy(UUID adminId) {
        if (!spyAdmins.add(adminId)) {
            spyAdmins.remove(adminId);
            return false;
        }
        return true;
    }

    public void clearState() {
        toggledPlayers.clear();
        spyAdmins.clear();
    }

    public boolean dispatchTeamMessage(Player sender, Island island, String plainText) {
        if (plainText == null || plainText.isBlank()) {
            return false;
        }
        String effectiveText = plainText;
        try {
            if (Bukkit.getServer() != null) {
                boolean async = !Bukkit.isPrimaryThread();
                IslandChatEvent chatEvent = new IslandChatEvent(island, sender, plainText, async);
                Bukkit.getPluginManager().callEvent(chatEvent);
                if (chatEvent.isCancelled()) {
                    return false;
                }
                effectiveText = chatEvent.message();
            }
        } catch (Throwable ignored) {
        }
        if (effectiveText == null || effectiveText.isBlank()) {
            return false;
        }
        if (syncBus != null && syncBus.isDistributed()) {
            syncBus.publishCustom(SYNC_CHANNEL, island.id(), sender.getUniqueId(), sender.getName() + "|" + effectiveText);
        }
        plainText = effectiveText;
        Set<UUID> teamRecipients = new HashSet<>();
        collectTeamRecipients(island, teamRecipients);
        Component teamMsg = messages.render(
                sender.locale(),
                "chat.team-format",
                Placeholder.unparsed("player", sender.getName()),
                Placeholder.unparsed("message", plainText)
        );
        for (UUID memberId : teamRecipients) {
            Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(memberId) : null;
            if (online != null && online.isOnline()) {
                online.sendMessage(teamMsg);
            }
        }
        if (!spyAdmins.isEmpty() && Bukkit.getServer() != null) {
            Player ownerPlayer = Bukkit.getPlayer(island.owner());
            String ownerName = ownerPlayer != null
                    ? ownerPlayer.getName()
                    : island.id().toString().substring(0, 8);
            for (UUID adminId : spyAdmins) {
                if (teamRecipients.contains(adminId)) {
                    continue;
                }
                Player admin = Bukkit.getPlayer(adminId);
                if (admin != null && admin.isOnline() && admin.hasPermission(SPY_PERMISSION)) {
                    admin.sendMessage(messages.render(
                            admin.locale(),
                            "chat.spy-format",
                            Placeholder.unparsed("island", ownerName),
                            Placeholder.unparsed("player", sender.getName()),
                            Placeholder.unparsed("message", plainText)
                    ));
                }
            }
        }
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        if (!toggledPlayers.contains(sender.getUniqueId())) {
            return;
        }
        if (!sender.hasPermission(SkyPermissions.PLAYER_CHAT)) {
            event.setCancelled(true);
            toggledPlayers.remove(sender.getUniqueId());
            messages.sendArgs(sender, "error.server-no-permission", "permission", SkyPermissions.PLAYER_CHAT);
            return;
        }
        java.util.Optional<Island> target = contextResolver != null
                ? contextResolver.resolveForPlayer(sender)
                : java.util.Optional.empty();
        if (target.isEmpty()) {
            toggledPlayers.remove(sender.getUniqueId());
            return;
        }
        event.setCancelled(true);
        String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
        dispatchTeamMessage(sender, target.get(), plain);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        toggledPlayers.remove(pid);
        spyAdmins.remove(pid);
    }
}
