package com.aether.sky.addon.classic;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.MessageTemplate;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.world.WorldSpec;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Official Classic Skyblock {@link GameModeAddon} built strictly on {@code aether-sky-api}
 * to validate API completeness, Folia safety, FAWE/Native engines, and PacketEvents hooks.
 */
public final class ClassicSkyblockAddon extends GameModeAddon {

    private ConfigHandle<ClassicConfig> configHandle;
    private MessageBundle messages;
    private Path schematicDir;

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(ClassicConfig.class, ctx.dataFolder().resolve("config.yml"));
        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
        this.schematicDir = ctx.dataFolder().resolve("schematics");
        try {
            ClassicConfig cfg = configHandle.get();
            StarterSchematicWriter.ensureStarterSchematic(schematicDir.resolve(cfg.defaultSchematic()));
            if (cfg.netherEnabled()) {
                StarterSchematicWriter.ensureNetherStarterSchematic(schematicDir.resolve(cfg.netherSchematic()));
            }
            if (cfg.endEnabled()) {
                StarterSchematicWriter.ensureEndStarterSchematic(schematicDir.resolve(cfg.endSchematic()));
            }
        } catch (Exception ex) {
            ctx.logger().warn("Failed to seed starter schematic: {}", ex.getMessage());
        }
    }

    @Override
    public void onEnable(AddonContext ctx) {
        new ClassicIslandCommand(ctx, this).register();
    }

    public ClassicConfig config() {
        return configHandle.get();
    }

    public MessageBundle messages() {
        return messages;
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reloadAsync(context().api().executors().io());
        }
        if (messages != null) {
            messages.setDefaultLocale(context().api().messages().defaultLocale());
            messages.reloadAsync(context().api().executors().io());
        }
    }

    @Override
    public String gameModeId() {
        return "classic";
    }

    @Override
    public WorldSpec primaryWorldSpec() {
        ClassicConfig cfg = configHandle.get();
        return new WorldSpec(cfg.worldName(), cfg.environment(), true, 0L);
    }

    @Override
    public List<WorldSpec> extraWorldSpecs() {
        ClassicConfig cfg = configHandle.get();
        List<WorldSpec> specs = new ArrayList<>();
        if (cfg.netherEnabled()) {
            specs.add(WorldSpec.voidWorld(cfg.netherWorldName(), World.Environment.NETHER, cfg.netherDefaultBiome()));
        }
        if (cfg.endEnabled()) {
            specs.add(WorldSpec.voidWorld(cfg.endWorldName(), World.Environment.THE_END, cfg.endDefaultBiome()));
        }
        return Collections.unmodifiableList(specs);
    }

    @Override
    public int islandSpacing() {
        return configHandle.get().islandSpacing();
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
    public Path defaultSchematic() {
        return schematicDir.resolve(configHandle.get().defaultSchematic());
    }

    @Override
    public Map<String, Path> availableSchematics() {
        Map<String, Path> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : configHandle.get().effectiveSchematics().entrySet()) {
            out.put(entry.getKey(), schematicDir.resolve(entry.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    @Override
    public @Nullable Path dimensionSchematic(World.Environment environment) {
        ClassicConfig cfg = configHandle.get();
        return switch (environment) {
            case NORMAL -> defaultSchematic();
            case NETHER -> cfg.netherEnabled() ? schematicDir.resolve(cfg.netherSchematic()) : null;
            case THE_END -> cfg.endEnabled() ? schematicDir.resolve(cfg.endSchematic()) : null;
            default -> null;
        };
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
            List<MessageTemplate> templates = cfg.effectiveHologramLines().stream()
                    .map(line -> MessageTemplate.of(line.replace("<owner>", safeOwner)))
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
