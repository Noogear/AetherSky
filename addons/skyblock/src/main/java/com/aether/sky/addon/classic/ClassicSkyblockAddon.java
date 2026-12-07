package com.aether.sky.addon.classic;

import com.aether.text.placeholder.registry.CachePolicy;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.text.CompiledMessage;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SizeBounds;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.world.WorldSpec;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Official Classic Skyblock {@link GameModeAddon} built strictly on {@code aether-sky-api}
 * (plus optional {@code AS-UI} mount integration) with zero shaded runtime libraries or
 * duplicate player command boilerplate.
 */
public final class ClassicSkyblockAddon extends GameModeAddon {

    public static final IslandMetaKey<String> STARTER_BLOCKS_KEY =
            IslandMetaKey.ofString(new NamespacedKey("as_skyblock", "starter_blocks"));

    private ConfigHandle<ClassicConfig> configHandle;
    private ConfigHandle<ClassicBlueprintsConfig> blueprintsHandle;
    private MessageBundle messages;
    private Path schematicDir;
    private volatile @Nullable SkyblockBlueprintUiIntegration blueprintUi;

    private final AtomicReference<ClassicBlueprintsConfig> cachedBlueprints = new AtomicReference<>();
    private CompletableFuture<Void> blueprintsIo = CompletableFuture.completedFuture(null);

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(ClassicConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());
        this.blueprintsHandle = ctx.configManager().load(ClassicBlueprintsConfig.class, ctx.dataFolder().resolve("blueprints.yml"));
        ctx.reportConfigDiagnostics(blueprintsHandle.lastDiagnostics());
        this.cachedBlueprints.set(blueprintsHandle.get());
        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
        this.schematicDir = ctx.dataFolder().resolve("schematics");
        try {
            ClassicConfig cfg = configHandle.get();
            validateSizeConfig(cfg);
            Path defSchem = resolveSafeSchematic(schematicDir, cfg.defaultSchematic());
            if (defSchem != null) {
                StarterSchematicWriter.ensureStarterSchematic(defSchem, cfg.effectiveStarterAnchorBlock());
            }
            if (cfg.netherEnabled()) {
                Path netherSchem = resolveSafeSchematic(schematicDir, cfg.netherSchematic());
                if (netherSchem != null) {
                    StarterSchematicWriter.ensureNetherStarterSchematic(netherSchem);
                }
            }
            if (cfg.endEnabled()) {
                Path endSchem = resolveSafeSchematic(schematicDir, cfg.endSchematic());
                if (endSchem != null) {
                    StarterSchematicWriter.ensureEndStarterSchematic(endSchem);
                }
            }
        } catch (Exception ex) {
            ctx.logger().warn("Failed to seed starter schematic: {}", ex.getMessage());
        }
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_skyblock", messages));
        ctx.registerListener(new ClassicMechanicsListener(ctx.api(), gameModeId(), this::config));
        ctx.registerListener(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onStarterPaste(IslandSchematicPasteEvent event) {
                if (!event.island().gameModeId().equals(gameModeId())
                        || event.environment() != World.Environment.NORMAL
                        || event.result().blockCounts().isEmpty()) {
                    return;
                }
                StringBuilder sb = new StringBuilder();
                int count = 0;
                for (Map.Entry<String, Integer> e : event.result().blockCounts().entrySet()) {
                    if (count++ >= 64) {
                        break;
                    }
                    if (!sb.isEmpty()) {
                        sb.append(',');
                    }
                    sb.append(e.getKey()).append('=').append(e.getValue());
                }
                event.island().meta().set(STARTER_BLOCKS_KEY, sb.toString());
            }
        });
        ensureBlueprintUiMounted(ctx);
        registerPlaceholders(ctx);
        if (ctx.commandRegistry() != null) {
            String ownerId = ctx.description() != null ? ctx.description().id() : "as_skyblock";
            ctx.onCleanup(ctx.commandRegistry().attachAdmin(ownerId, new SkyblockAdminCommands(ctx, this)));
        }
    }

    private record SkyblockAdminCommands(AddonContext ctx, ClassicSkyblockAddon addon) {
        @Sub(value = "skyblock resets <player> <count>", category = "admin", desc = "as_skyblock:skyblock.admin-resets-desc")
        @Perm(SkyPermissions.ADMIN_PLAYER)
        private int resetsCommand(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                @Arg(min = 0, max = 10000) int count
        ) {
            Locale loc = sender instanceof Player p ? p.locale() : null;
            Optional<UUID> pidOpt = ctx.api().players().resolveUuid(player);
            if (pidOpt.isEmpty()) {
                ctx.api().messages().send(sender, loc, "admin.unknown-player", Placeholder.unparsed("player", player));
                return 0;
            }
            UUID pid = pidOpt.get();
            int clamped = Math.max(0, count);
            ctx.api().players().meta(pid).set(PlayerMetaKeys.resetCount(addon.gameModeId()), clamped);
            ctx.api().placeholders().invalidatePlayer(pid, "skyblock");
            ctx.api().messages().send(sender, loc, "admin.resets-updated",
                    Placeholder.unparsed("player", ctx.api().players().resolveName(pid)),
                    Placeholder.unparsed("gamemode", addon.gameModeId()),
                    Placeholder.unparsed("count", String.valueOf(clamped)));
            return 1;
        }
    }

    private void registerPlaceholders(AddonContext ctx) {
        var keys = ctx.api().placeholders().contextKeys();
        ctx.placeholders("skyblock")
                .player("player_resets", CachePolicy.none(), c -> c.player() == null ? "" : String.valueOf(
                        ctx.api().players().meta(c.player().getUniqueId()).getOrDefault(PlayerMetaKeys.resetCount(gameModeId()), 0)))
                .player("player_max_resets", keys.ISLAND_ID, CachePolicy.player(1_000), c -> c.player() == null ? ""
                        : String.valueOf(resolveMaxResets(ctx, c.player(), c.get(keys.ISLAND))))
                .player("player_resets_remaining", keys.ISLAND_ID, CachePolicy.player(1_000), c -> {
                    if (c.player() == null) return "";
                    int max = resolveMaxResets(ctx, c.player(), c.get(keys.ISLAND));
                    if (max <= 0) return "∞";
                    int used = ctx.api().players().meta(c.player().getUniqueId()).getOrDefault(PlayerMetaKeys.resetCount(gameModeId()), 0);
                    return String.valueOf(Math.max(0, max - used));
                })
                .register();
    }

    private int resolveMaxResets(AddonContext ctx, OfflinePlayer offlinePlayer, @Nullable Island island) {
        int baseMax = config().maxResets();
        if (baseMax <= 0) {
            return 0;
        }
        Island targetIsland = island != null
                ? island
                : ctx.api().spatial().getIslandByMember(offlinePlayer.getUniqueId()).orElse(null);
        return ctx.api().quotas().resolveQuota(offlinePlayer.getPlayer(), targetIsland, gameModeId(), "resets", baseMax);
    }

    @Override
    public void onReady() {
        ensureBlueprintUiMounted(context());
    }

    @Override
    public void onDisable() {
        this.blueprintUi = null;
    }

    private void ensureBlueprintUiMounted(@Nullable AddonContext ctx) {
        if (ctx == null || this.blueprintUi != null) {
            return;
        }
        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            this.blueprintUi = SkyblockBlueprintUiIntegration.tryRegister(ctx, this);
        }
    }

    @Override
    public boolean supportsBlueprints() {
        return true;
    }

    @Override
    public boolean openBlueprintManager(Player player) {
        ensureBlueprintUiMounted(context());
        SkyblockBlueprintUiIntegration ui = this.blueprintUi;
        return ui != null && ui.openList(player);
    }

    public synchronized CompletableFuture<Boolean> saveBlueprintsConfigAsync(ClassicBlueprintsConfig updated) {
        if (blueprintsHandle == null) {
            return CompletableFuture.completedFuture(false);
        }
        cachedBlueprints.set(updated);
        var saved = enqueueBlueprintIo(() -> {
            try {
                blueprintsHandle.save(updated);
                return true;
            } catch (Exception ex) {
                context().logger().warn("Failed to save blueprints.yml: {}", ex.getMessage());
                return false;
            }
        });
        context().api().blueprints().reloadBundles();
        return saved;
    }

    private synchronized <T> CompletableFuture<T> enqueueBlueprintIo(java.util.function.Supplier<T> operation) {
        var next = blueprintsIo.thenApplyAsync(_ -> operation.get(), context().api().executors().io());
        blueprintsIo = next.handle((_, _) -> null);
        return next;
    }

    public ClassicConfig config() {
        return configHandle.get();
    }

    public MessageBundle messages() {
        return messages;
    }

    public ClassicBlueprintsConfig blueprintsConfig() {
        ClassicBlueprintsConfig cached = cachedBlueprints.get();
        if (cached != null) {
            return cached;
        }
        return blueprintsHandle != null ? blueprintsHandle.get() : ClassicBlueprintsConfig.defaultsFor(config());
    }

    @Override
    public void onReload() {
        onReloadAsync();
    }

    @Override
    public CompletableFuture<Void> onReloadAsync() {
        var io = context().api().executors().io();
        CompletableFuture<Void> configStage = configHandle != null
                ? configHandle.reloadAsync(io).thenRun(() -> {
                    context().reportConfigDiagnostics(configHandle.lastDiagnostics());
                    validateSizeConfig(configHandle.get());
                })
                : CompletableFuture.completedFuture(null);

        CompletableFuture<Void> blueprintsStage = configStage.thenCompose(_ -> enqueueBlueprintIo(() -> {
            if (blueprintsHandle != null) {
                blueprintsHandle.reload();
                context().reportConfigDiagnostics(blueprintsHandle.lastDiagnostics());
                cachedBlueprints.set(blueprintsHandle.get());
            }
            return null;
        }));

        CompletableFuture<Void> messagesStage;
        if (messages != null) {
            messages.setDefaultLocale(context().api().messages().defaultLocale());
            messagesStage = messages.reloadAsync(io).thenApply(r -> null);
        } else {
            messagesStage = CompletableFuture.completedFuture(null);
        }

        return CompletableFuture.allOf(blueprintsStage, messagesStage)
                .thenCompose(v -> context().api().blueprints().reloadBundles())
                .thenApply(count -> null);
    }

    private void validateSizeConfig(ClassicConfig cfg) {
        int spacingCap = cfg.spacingChunks();
        if (cfg.defaultSizeChunks() < cfg.minSizeChunks()) {
            context().logger().warn("Classic config defaultSizeChunks ({}) < minSizeChunks ({}); clamping initial size to {}.",
                    cfg.defaultSizeChunks(), cfg.minSizeChunks(), cfg.minSizeChunks());
        }
        if (cfg.defaultSizeChunks() > cfg.maxSizeChunks()) {
            context().logger().warn("Classic config defaultSizeChunks ({}) > maxSizeChunks ({}); clamping initial size.",
                    cfg.defaultSizeChunks(), cfg.maxSizeChunks());
        }
        if (cfg.maxSizeChunks() > spacingCap) {
            context().logger().warn("Classic config maxSizeChunks ({}) exceeds non-overlapping spacingChunks cap ({}); clamping to {}.",
                    cfg.maxSizeChunks(), spacingCap, spacingCap);
        }
    }

    @Override
    public String gameModeId() {
        return "skyblock";
    }

    @Override
    public String primaryCommand() {
        return configHandle != null ? configHandle.get().effectivePrimaryCommand() : "is";
    }

    @Override
    public List<String> commandAliases() {
        return configHandle != null ? configHandle.get().effectiveCommandAliases() : List.of("island", "skyblock");
    }

    @Override
    public String commandDescription() {
        return configHandle != null ? configHandle.get().effectiveCommandDescription() : "Classic Skyblock island command";
    }

    @Override
    public int maxMembers() {
        return configHandle != null ? configHandle.get().maxMembers() : 8;
    }

    @Override
    public int maxHomes() {
        return configHandle != null ? configHandle.get().maxHomes() : 5;
    }

    @Override
    public int inviteExpireSeconds() {
        return configHandle != null ? configHandle.get().inviteExpireSeconds() : 60;
    }

    @Override
    public int createCooldownSeconds() {
        return configHandle != null ? configHandle.get().createCooldownSeconds() : 300;
    }

    @Override
    public int resetCooldownSeconds() {
        return configHandle != null ? configHandle.get().resetCooldownSeconds() : 300;
    }

    @Override
    public int maxResets() {
        return configHandle != null ? configHandle.get().maxResets() : 0;
    }

    @Override
    public boolean teleportOnCreate() {
        return configHandle == null || configHandle.get().teleportOnCreate();
    }

    @Override
    public boolean teleportOnReset() {
        return configHandle == null || configHandle.get().teleportOnReset();
    }

    @Override
    public boolean teleportOnAccept() {
        return configHandle == null || configHandle.get().teleportOnAccept();
    }

    @Override
    public boolean allowBlueprintChoiceOnReset() {
        return configHandle == null || configHandle.get().resetAllowBlueprintChoice();
    }

    @Override
    public WorldSpec primaryWorldSpec() {
        ClassicConfig cfg = configHandle.get();
        return new WorldSpec(cfg.worldName(), cfg.environment(), true, cfg.worldSeed(), cfg.primaryDefaultBiome(), false);
    }

    @Override
    public List<WorldSpec> extraWorldSpecs() {
        ClassicConfig cfg = configHandle.get();
        List<WorldSpec> specs = new ArrayList<>();
        if (cfg.netherEnabled()) {
            specs.add(new WorldSpec(cfg.netherWorldName(), World.Environment.NETHER, true, cfg.netherSeed(), cfg.netherDefaultBiome(), false));
        }
        if (cfg.endEnabled()) {
            specs.add(new WorldSpec(cfg.endWorldName(), World.Environment.THE_END, true, cfg.endSeed(), cfg.endDefaultBiome(), false));
        }
        return Collections.unmodifiableList(specs);
    }

    @Override
    public int spacingChunks() {
        return configHandle.get().spacingChunks();
    }

    @Override
    public int minSizeChunks() {
        return configHandle.get().minSizeChunks();
    }

    @Override
    public int defaultSizeChunks() {
        return configHandle.get().defaultSizeChunks();
    }

    @Override
    public int maxSizeChunks() {
        return configHandle.get().maxSizeChunks();
    }

    @Override
    public int defaultIslandY() {
        return configHandle.get().islandCenterY();
    }

    @Override
    public Path schematicsDirectory() {
        return schematicDir;
    }

    @Override
    public Map<String, BlueprintBundle> blueprintBundles() {
        return blueprintsConfig().effectiveBundles(configHandle.get());
    }

    @Override
    public Optional<BlueprintBundle> blueprintBundle(String id) {
        Map<String, BlueprintBundle> bundles = blueprintBundles();
        if (id == null || id.isBlank()) {
            return Optional.ofNullable(bundles.get("default"));
        }
        return Optional.ofNullable(bundles.get(id.trim()));
    }

    @Override
    public @Nullable Path resolveSchematic(String bundleId, World.Environment environment) {
        Optional<BlueprintBundle> bundle = blueprintBundle(bundleId);
        if (bundle.isPresent()) {
            String file = bundle.get().schematics().get(environment);
            if (file != null && !file.isBlank()) {
                Path safe = resolveSafeSchematic(schematicDir, file);
                if (safe != null) {
                    return safe;
                }
            }
        }
        return dimensionSchematic(environment);
    }

    @Override
    public Path defaultSchematic() {
        Path safe = resolveSafeSchematic(schematicDir, configHandle.get().defaultSchematic());
        return safe != null ? safe : schematicDir.toAbsolutePath().normalize().resolve("classic_island.schem");
    }

    @Override
    public Map<String, Path> availableSchematics() {
        Map<String, Path> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : configHandle.get().effectiveSchematics().entrySet()) {
            Path safe = resolveSafeSchematic(schematicDir, entry.getValue());
            if (safe != null) {
                out.put(entry.getKey(), safe);
            }
        }
        for (Map.Entry<String, BlueprintBundle> entry : blueprintBundles().entrySet()) {
            String ow = entry.getValue().schematics().get(World.Environment.NORMAL);
            Path safe = resolveSafeSchematic(schematicDir, ow);
            if (safe != null) {
                out.putIfAbsent(entry.getKey(), safe);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    @Override
    public @Nullable Path dimensionSchematic(World.Environment environment) {
        ClassicConfig cfg = configHandle.get();
        return switch (environment) {
            case NORMAL -> defaultSchematic();
            case NETHER -> cfg.netherEnabled() ? resolveSafeSchematic(schematicDir, cfg.netherSchematic()) : null;
            case THE_END -> cfg.endEnabled() ? resolveSafeSchematic(schematicDir, cfg.endSchematic()) : null;
            default -> null;
        };
    }

    /**
     * Resolves a schematic filename safely inside {@code dir}, rejecting traversal and path separators.
     */
    public static @Nullable Path resolveSafeSchematic(Path dir, @Nullable String rawName) {
        if (dir == null || rawName == null || rawName.isBlank()) {
            return null;
        }
        String trimmed = rawName.trim();
        if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) < 0x20) {
                return null;
            }
        }
        Path base = dir.toAbsolutePath().normalize();
        Path resolved = base.resolve(trimmed).normalize();
        if (!resolved.startsWith(base) || resolved.equals(base)) {
            return null;
        }
        return resolved;
    }

    @Override
    public void onIslandCreated(Island island, @Nullable Player creator) {
        ClassicConfig cfg = configHandle.get();
        if (cfg.welcomeHologramEnabled() && context().api().visuals().holograms().isAvailable()) {
            String rawOwner = creator != null ? creator.getName() : island.owner().toString().substring(0, 8);
            String safeOwner = MiniMessage.miniMessage().escapeTags(rawOwner);
            IslandPoint holoPoint = IslandPoint.of(
                    island.geometry().primaryWorld(),
                    island.geometry().centerX() + 0.5,
                    island.geometry().centerY() + cfg.welcomeHologramOffsetY(),
                    island.geometry().centerZ() + 0.5
            );
            List<CompiledMessage> templates = cfg.effectiveHologramLines().stream()
                    .map(line -> CompiledMessage.compile(line.replace("<owner>", safeOwner)))
                    .toList();
            context().api().visuals().holograms().create(island.id(), holoPoint, templates);
        }
    }

    @Override
    public void onIslandReset(Island island, @Nullable Player actor) {
        if (context().api().visuals().holograms().isAvailable()) {
            context().api().visuals().holograms().removeAllForIsland(island.id());
        }
    }
}
