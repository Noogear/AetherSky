package com.aether.sky.core.platform;

import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.RegistrationHandle;
import com.aether.command.argument.Suggest;
import com.aether.command.argument.SuggestionSource;
import com.aether.command.dsl.CommandSpec;
import com.aether.command.help.HelpRenderer;
import com.aether.command.spi.CommandMessages;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/** Binds AetherSky game modes to the shared declarative command engine. */
public final class IslandCommandRegistryImpl implements IslandCommandRegistry {

    public static final String ADMIN_SLOT = "admin";
    public static final String GM_SLOT_PREFIX = "gm:";

    private final AetherCommands delegate;
    private final AddonManager addons;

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
                    CommandMessages.KEY_NO_PERMISSION, "error.server-no-permission",
                    CommandMessages.KEY_PLAYER_ONLY, "admin.player-only"
            )));
        }
        if (plugin != null) {
            builder.confirmUi(AetherCommandBridge.dialogConfirm(null));
        }
        this.delegate = builder.build();
        this.delegate.resultRenderer(AetherCommandBridge.operationResults());
        this.delegate.registerContext(GameModeAddon.class, ctx -> {
            String slotId = ctx.slotId();
            return slotId.startsWith(GM_SLOT_PREFIX)
                    ? addons.getGameMode(slotId.substring(GM_SLOT_PREFIX.length())).orElse(null) : null;
        });
    }

    public void registerSharedSuggestions(AetherSkyProvider api) {
        delegate.registerSuggester("core", "sky:gamemodes", SuggestionSource.direct((ctx, builder) ->
                addons.gameModes().forEach(mode -> Suggest.prefix(builder, mode.gameModeId()))));
        delegate.registerSuggester("core", "sky:addons", SuggestionSource.direct((ctx, builder) ->
                addons.addons().forEach(addon -> Suggest.prefix(builder, addon.context().description().id()))));
        delegate.registerSuggester("core", "sky:worlds", SuggestionSource.direct((ctx, builder) -> {
            if (Bukkit.getServer() != null) {
                Bukkit.getWorlds().forEach(world -> Suggest.prefix(builder, world.getName()));
            }
        }));
        delegate.registerSuggester("core", "sky:dimensions", SuggestionSource.staticStrings("overworld", "nether", "end"));
        delegate.registerSuggester("core", "sky:states", SuggestionSource.staticStrings("allow", "deny", "inherit"));
        delegate.registerSuggester("core", "sky:template_modes", SuggestionSource.staticStrings("linked", "snapshot"));
        delegate.registerSuggester("core", "sky:permissions", SuggestionSource.direct((ctx, builder) ->
                api.permissions().allPermissions().forEach(permission -> Suggest.prefix(builder, permission.key().getKey()))));
        delegate.registerSuggester("core", "sky:settings", SuggestionSource.direct((ctx, builder) ->
                api.permissions().allSettings().forEach(setting -> Suggest.prefix(builder, setting.key().getKey()))));
        delegate.registerSuggester("core", "sky:flags", SuggestionSource.direct((ctx, builder) -> {
            var permissions = api.permissions();
            permissions.allPermissions().forEach(permission -> Suggest.prefix(builder, permission.key().getKey()));
            permissions.allSettings().forEach(setting -> Suggest.prefix(builder, setting.key().getKey()));
        }));
        delegate.registerSuggester("core", "sky:presets", SuggestionSource.direct((ctx, builder) ->
                api.templates().listPresets().forEach(template -> Suggest.prefix(builder, template.key()))));
        delegate.registerSuggester("core", "sky:templates", SuggestionSource.direct((ctx, builder) -> {
            var templates = api.templates();
            templates.listPresets().forEach(template -> Suggest.prefix(builder, template.key()));
            var player = ctx.player();
            if (player != null) {
                templates.listOwnerTemplates(player.getUniqueId()).forEach(template -> Suggest.prefix(builder, template.key()));
            }
        }));
    }

    public static String gameModeSlot(String gameModeId) {
        return GM_SLOT_PREFIX + gameModeId.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public AetherCommands commands() {
        return delegate;
    }

    public RegistrationHandle defineAdminRoot(String label, @Nullable String description, Collection<String> aliases) {
        return delegate.defineRootSlot(ADMIN_SLOT, label, aliases, description, null,
                true, 8, "core", Map.of());
    }

    @Override
    public RegistrationHandle defineGameModeRoot(
            GameModeAddon gameMode, @Nullable Object rootHandler, @Nullable String description, Collection<String> aliases
    ) {
        String owner = gameMode.context() != null ? gameMode.context().description().id() : gameMode.gameModeId();
        String slot = gameModeSlot(gameMode.gameModeId());
        RegistrationHandle handle = delegate.defineRootSlot(slot, gameMode.primaryCommand(), aliases,
                description, null, "prefs help", 8, owner, Map.of(GameModeAddon.class, gameMode));
        if (rootHandler == null) {
            return handle;
        }
        try {
            return delegate.attachToSlot(slot, owner, rootHandler).and(handle);
        } catch (RuntimeException ex) {
            handle.close();
            throw ex;
        }
    }

    @Override
    public RegistrationHandle attachGameMode(
            @Nullable Predicate<GameModeAddon> filter, String ownerAddonId, Object subcommandGroup
    ) {
        return delegate.attachToSlots(gameModeSlotFilter(filter), ownerAddonId, subcommandGroup);
    }

    @Override
    public RegistrationHandle attachGameModeSpec(@Nullable Predicate<GameModeAddon> filter, CommandSpec spec) {
        return delegate.attachSpec(gameModeSlotFilter(filter), spec);
    }

    @Override
    public RegistrationHandle attachAdmin(String ownerAddonId, Object subcommandGroup) {
        return delegate.attachToSlot(ADMIN_SLOT, ownerAddonId, subcommandGroup);
    }

    @Override
    public RegistrationHandle attachAdminSpec(CommandSpec spec) {
        return delegate.attachSpec(ADMIN_SLOT, spec);
    }

    @Override
    public HelpRenderer.HelpPage helpPage(
            String gameModeId, @Nullable CommandSender viewer, int page, int pageSize, @Nullable String category
    ) {
        return delegate.helpPage(gameModeSlot(gameModeId), viewer, page, pageSize, category);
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
        if (delegate.hasRootSlot(ADMIN_SLOT)) {
            int subCount = delegate.helpEntries(ADMIN_SLOT, null, null).size();
            parts.add("admin(" + subCount + " ext)");
        }
        for (GameModeAddon gm : addons.gameModes()) {
            String slot = gameModeSlot(gm.gameModeId());
            if (delegate.hasRootSlot(slot)) {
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
}
