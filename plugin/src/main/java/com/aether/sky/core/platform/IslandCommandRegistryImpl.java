package com.aether.sky.core.platform;

import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.help.CommandMeta;
import com.aether.command.help.HelpRenderer;
import com.aether.command.spi.CommandMessages;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * {@link IslandCommandRegistry} implementation backed by {@code aether-command} v2's {@link AetherCommands},
 * seamlessly supporting {@code @Sub} annotated handlers, Route DSL specs, and raw Brigadier branches with
 * unified permission-filtered paginated help and leak-free hot-unload.
 */
public final class IslandCommandRegistryImpl implements IslandCommandRegistry {

    public static final String ADMIN_SLOT = "admin";
    public static final String GM_SLOT_PREFIX = "gm:";

    private final AetherCommands delegate;
    private final AddonManager addons;
    private final Set<String> definedSlots = ConcurrentHashMap.newKeySet();

    public IslandCommandRegistryImpl(AddonManager addons) {
        this(addons, null, null);
    }

    public IslandCommandRegistryImpl(
            AddonManager addons,
            @Nullable Plugin plugin,
            @Nullable MessageBundle messages
    ) {
        this.addons = Objects.requireNonNull(addons, "addons");
        AetherCommands.Builder builder = AetherCommands.builder(plugin);
        if (messages != null) {
            builder.messages(AetherCommandBridge.messages(messages, Map.of(
                    CommandMessages.KEY_NO_PERMISSION, "admin.no-permission",
                    CommandMessages.KEY_PLAYER_ONLY, "admin.player-only"
            )));
        }
        if (plugin != null) {
            builder.confirmUi(AetherCommandBridge.dialogConfirm(null));
        }
        this.delegate = builder.build();
        this.delegate.resultRenderer(AetherCommandBridge.operationResults());
        this.delegate.registerContext(GameModeAddon.class, ctx -> {
            if (ctx.slotId().startsWith(GM_SLOT_PREFIX)) {
                return addons.getGameMode(ctx.slotId().substring(GM_SLOT_PREFIX.length())).orElse(null);
            }
            return null;
        });
    }

    public static String gameModeSlot(String gameModeId) {
        return GM_SLOT_PREFIX + gameModeId.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public AetherCommands commands() {
        return delegate;
    }

    public AutoCloseable defineAdminRoot(
            Supplier<LiteralArgumentBuilder<CommandSourceStack>> baseBuilder,
            @Nullable String description,
            Collection<String> aliases
    ) {
        AutoCloseable handle = delegate.defineRawRootSlot(ADMIN_SLOT, baseBuilder, description, aliases, "core", Map.of());
        definedSlots.add(ADMIN_SLOT);
        return () -> {
            definedSlots.remove(ADMIN_SLOT);
            handle.close();
        };
    }

    @Override
    public AutoCloseable defineGameModeRoot(
            GameModeAddon gameMode,
            Supplier<LiteralArgumentBuilder<CommandSourceStack>> baseBuilder,
            @Nullable String description,
            Collection<String> aliases
    ) {
        Objects.requireNonNull(gameMode, "gameMode");
        String owner = gameMode.context() != null ? gameMode.context().description().id() : gameMode.gameModeId();
        String slot = gameModeSlot(gameMode.gameModeId());
        AutoCloseable handle = delegate.defineRawRootSlot(
                slot, baseBuilder, description, aliases, owner, Map.of(GameModeAddon.class, gameMode)
        );
        definedSlots.add(slot);
        return () -> {
            definedSlots.remove(slot);
            handle.close();
        };
    }

    @Override
    public AutoCloseable attachGameModeSubcommand(
            @Nullable Predicate<GameModeAddon> targetFilter,
            SubcommandMeta meta,
            Function<GameModeAddon, LiteralArgumentBuilder<CommandSourceStack>> branchFactory
    ) {
        Objects.requireNonNull(meta, "meta");
        Objects.requireNonNull(branchFactory, "branchFactory");
        Predicate<String> slotFilter = gameModeSlotFilter(targetFilter);
        CommandMeta cmdMeta = toCommandMeta("gm:*", meta);
        return delegate.attachRawBranch(slotFilter, cmdMeta, slot -> {
            String gmId = slot.substring(GM_SLOT_PREFIX.length());
            GameModeAddon gm = addons.getGameMode(gmId).orElse(null);
            return gm != null ? branchFactory.apply(gm) : null;
        });
    }

    @Override
    public AutoCloseable attachAdminSubcommand(
            SubcommandMeta meta,
            Supplier<LiteralArgumentBuilder<CommandSourceStack>> branchFactory
    ) {
        Objects.requireNonNull(meta, "meta");
        Objects.requireNonNull(branchFactory, "branchFactory");
        return delegate.attachRawBranch(ADMIN_SLOT::equals, toCommandMeta(ADMIN_SLOT, meta), slot -> branchFactory.get());
    }

    @Override
    public AutoCloseable attachGameModeAnnotated(
            @Nullable Predicate<GameModeAddon> targetFilter,
            String ownerAddonId,
            Object subcommandGroup
    ) {
        Objects.requireNonNull(subcommandGroup, "subcommandGroup");
        return delegate.attachToSlots(gameModeSlotFilter(targetFilter), ownerAddonId, subcommandGroup);
    }

    @Override
    public AutoCloseable attachAdminAnnotated(String ownerAddonId, Object subcommandGroup) {
        Objects.requireNonNull(subcommandGroup, "subcommandGroup");
        return delegate.attachToSlot(ADMIN_SLOT, ownerAddonId, subcommandGroup);
    }

    @Override
    public HelpPage helpPage(
            String gameModeId,
            @Nullable CommandSender viewer,
            int page,
            int pageSize,
            @Nullable String category
    ) {
        HelpRenderer.HelpPage raw = delegate.helpPage(
                gameModeSlot(gameModeId), viewer, page, pageSize, category
        );
        List<SubcommandMeta> entries = raw.entries().stream()
                .map(e -> new SubcommandMeta(
                        e.literal(), e.usage(), e.descriptionKey(), e.permission(), e.category(), e.ownerId()))
                .toList();
        return new HelpPage(raw.page(), raw.totalPages(), raw.totalEntries(), entries);
    }

    @Override
    public int unregisterOwner(String ownerAddonId) {
        return delegate.unregisterOwner(ownerAddonId);
    }

    public Optional<LiteralCommandNode<CommandSourceStack>> buildGameModeRoot(String gameModeId) {
        return delegate.buildRootNode(gameModeSlot(gameModeId));
    }

    public Optional<LiteralCommandNode<CommandSourceStack>> buildAdminRoot() {
        return delegate.buildRootNode(ADMIN_SLOT);
    }

    public void attachToLifecycle(Plugin plugin) {
        delegate.attachToLifecycle(plugin);
    }

    public String registeredSlotSummary() {
        List<String> parts = new java.util.ArrayList<>();
        if (definedSlots.contains(ADMIN_SLOT)) {
            int subCount = delegate.helpEntries(ADMIN_SLOT, null, null).size();
            parts.add("admin(" + subCount + " ext)");
        }
        for (GameModeAddon gm : addons.gameModes()) {
            String slot = gameModeSlot(gm.gameModeId());
            if (definedSlots.contains(slot)) {
                int subCount = delegate.helpEntries(slot, null, null).size();
                parts.add(slot + "[" + gm.primaryCommand() + "](" + subCount + " sub)");
            }
        }
        return parts.isEmpty() ? "(none)" : String.join(", ", parts);
    }

    private Predicate<String> gameModeSlotFilter(@Nullable Predicate<GameModeAddon> targetFilter) {
        return slot -> {
            if (!slot.startsWith(GM_SLOT_PREFIX)) {
                return false;
            }
            String gmId = slot.substring(GM_SLOT_PREFIX.length());
            Optional<GameModeAddon> gm = addons.getGameMode(gmId);
            return gm.isPresent() && (targetFilter == null || targetFilter.test(gm.get()));
        };
    }

    private static CommandMeta toCommandMeta(String slot, SubcommandMeta meta) {
        return new CommandMeta(
                slot,
                meta.literal(),
                List.of(),
                meta.usage(),
                meta.descriptionKey(),
                meta.permission(),
                meta.category(),
                meta.ownerAddonId()
        );
    }
}
