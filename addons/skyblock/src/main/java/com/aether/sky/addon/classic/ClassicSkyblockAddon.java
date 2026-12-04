package com.aether.sky.addon.classic;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.text.CompiledMessage;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.world.WorldSpec;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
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
import java.util.Map;
import java.util.Optional;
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
    private final Object blueprintsIoLock = new Object();
    private final AtomicReference<CompletableFuture<Void>> blueprintsSaveChain =
            new AtomicReference<>(CompletableFuture.completedFuture(null));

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
            validateRadiusConfig(cfg);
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

    public boolean saveBlueprintsConfig(ClassicBlueprintsConfig updated) {
        if (blueprintsHandle == null) {
            return false;
        }
        try {
            synchronized (blueprintsIoLock) {
                blueprintsHandle.save(updated);
                blueprintsHandle.reload();
                cachedBlueprints.set(blueprintsHandle.get());
            }
            context().api().blueprints().reloadBundles();
            return true;
        } catch (Exception ex) {
            context().logger().warn("Failed to save blueprints.yml: {}", ex.getMessage());
            return false;
        }
    }

    public CompletableFuture<Boolean> saveBlueprintsConfigAsync(ClassicBlueprintsConfig updated) {
        if (blueprintsHandle == null) {
            return CompletableFuture.completedFuture(false);
        }
        cachedBlueprints.set(updated);
        context().api().blueprints().reloadBundles();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        synchronized (blueprintsSaveChain) {
            CompletableFuture<Void> prev = blueprintsSaveChain.get();
            CompletableFuture<Void> next = prev.handle((v, e) -> null)
                    .thenRunAsync(() -> {
                        try {
                            synchronized (blueprintsIoLock) {
                                blueprintsHandle.save(updated);
                            }
                            result.complete(true);
                        } catch (Exception ex) {
                            context().logger().warn("Failed to save blueprints.yml async: {}", ex.getMessage());
                            result.complete(false);
                        }
                    }, context().api().executors().io());
            blueprintsSaveChain.set(next);
        }
        return result;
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
                    validateRadiusConfig(configHandle.get());
                })
                : CompletableFuture.completedFuture(null);

        CompletableFuture<Void> blueprintsStage = configStage.thenRunAsync(() -> {
            synchronized (blueprintsIoLock) {
                if (blueprintsHandle != null) {
                    blueprintsHandle.reload();
                    context().reportConfigDiagnostics(blueprintsHandle.lastDiagnostics());
                    cachedBlueprints.set(blueprintsHandle.get());
                }
            }
        }, io);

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

    private void validateRadiusConfig(ClassicConfig cfg) {
        int spacingCap = RadiusBounds.spacingCap(cfg.islandSpacing());
        if (cfg.defaultProtectionRadius() < cfg.minProtectionRadius()) {
            context().logger().warn("Classic config defaultProtectionRadius ({}) < minProtectionRadius ({}); clamping initial radius to {}.",
                    cfg.defaultProtectionRadius(), cfg.minProtectionRadius(), cfg.minProtectionRadius());
        }
        if (cfg.defaultProtectionRadius() > cfg.maxProtectionRadius()) {
            context().logger().warn("Classic config defaultProtectionRadius ({}) > maxProtectionRadius ({}); clamping initial radius.",
                    cfg.defaultProtectionRadius(), cfg.maxProtectionRadius());
        }
        if (cfg.maxProtectionRadius() > spacingCap) {
            context().logger().warn("Classic config maxProtectionRadius ({}) exceeds non-overlapping islandSpacing cap ({}); clamping to {}.",
                    cfg.maxProtectionRadius(), spacingCap, spacingCap);
        }
    }

    @Override
    public String gameModeId() {
        return "classic";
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
        return new WorldSpec(cfg.worldName(), cfg.environment(), true, cfg.worldSeed(), cfg.primaryDefaultBiome());
    }

    @Override
    public List<WorldSpec> extraWorldSpecs() {
        ClassicConfig cfg = configHandle.get();
        List<WorldSpec> specs = new ArrayList<>();
        if (cfg.netherEnabled()) {
            specs.add(new WorldSpec(cfg.netherWorldName(), World.Environment.NETHER, true, cfg.netherSeed(), cfg.netherDefaultBiome()));
        }
        if (cfg.endEnabled()) {
            specs.add(new WorldSpec(cfg.endWorldName(), World.Environment.THE_END, true, cfg.endSeed(), cfg.endDefaultBiome()));
        }
        return Collections.unmodifiableList(specs);
    }

    @Override
    public int islandSpacing() {
        return configHandle.get().islandSpacing();
    }

    @Override
    public int minProtectionRadius() {
        return configHandle.get().minProtectionRadius();
    }

    @Override
    public int defaultProtectionRadius() {
        return configHandle.get().defaultProtectionRadius();
    }

    @Override
    public int maxProtectionRadius() {
        return configHandle.get().maxProtectionRadius();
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
