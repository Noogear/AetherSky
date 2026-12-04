package com.aether.sky.addon.blueprints;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.player.PlayerMetaKey;
import com.aether.sky.api.world.PasteResult;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Decoupled event-driven blueprint eligibility, schematic resolution, usage tracking, and post-paste handler.
 */
final class BlueprintBridgeListener implements Listener {

    static final String SOURCE_ID = "as_blueprints";
    static final String ATTR_BUNDLE = "blueprint:bundle";
    static final String ATTR_USAGE_KEY = "blueprint:usage_key";
    static final String ATTR_SWITCHED_BUNDLE = "blueprint:switched";

    private final AetherSkyProvider api;
    private final BlueprintServiceImpl blueprints;
    private final Supplier<BlueprintsConfig> configSupplier;

    BlueprintBridgeListener(AetherSkyProvider api, BlueprintServiceImpl blueprints, Supplier<BlueprintsConfig> configSupplier) {
        this.api = api;
        this.blueprints = blueprints;
        this.configSupplier = configSupplier != null ? configSupplier : () -> BlueprintsConfig.DEFAULTS;
    }

    static PlayerMetaKey<Integer> usageMetaKey(String gameModeId, String bundleId) {
        String safe = ("uses_" + safeKey(gameModeId) + "_" + safeKey(bundleId)).toLowerCase(Locale.ROOT);
        if (safe.length() > 120) {
            safe = safe.substring(0, 120);
        }
        return PlayerMetaKey.ofInt(new NamespacedKey("as_blueprints", safe));
    }

    private static String safeKey(String raw) {
        return raw == null ? "default" : raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPreCreate(IslandPreCreateEvent event) {
        GameModeAddon gm = event.gameMode();
        if (!gm.supportsBlueprints()) {
            return;
        }
        String requestedName = event.schematicName();
        if (requestedName == null || requestedName.isBlank()) {
            String fallbackBp = configSupplier.get().firstLoginDefaultBlueprint();
            if (fallbackBp != null && !fallbackBp.isBlank()) {
                requestedName = fallbackBp.trim();
            }
        }
        BlueprintBundle bundle = resolveBundle(gm, requestedName);
        if (!event.adminBypass() && event.schematicName() != null && !event.schematicName().isBlank()
                && bundle == null && !gm.blueprintBundles().isEmpty()) {
            event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_NOT_FOUND,
                    Map.of("detail", event.schematicName().trim()), null);
            return;
        }
        Player onlineOwner = Bukkit.getServer() != null ? Bukkit.getPlayer(event.ownerId()) : null;
        if (!event.adminBypass() && bundle != null && bundle.requirePermission() && Bukkit.getServer() != null
                && (onlineOwner == null
                || (!onlineOwner.hasPermission("aethersky.admin.bypass")
                && !onlineOwner.hasPermission(bundle.effectivePermission(gm.gameModeId()))))) {
            event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_NO_PERMISSION,
                    Map.of("detail", bundle.effectivePermission(gm.gameModeId())), null);
            return;
        }
        PlayerMetaKey<Integer> usageKey = bundle != null
                ? usageMetaKey(gm.gameModeId(), bundle.id())
                : null;
        if (!event.adminBypass() && bundle != null && bundle.maxUses() > 0 && usageKey != null) {
            int used = api.players().meta(event.ownerId()).getOrDefault(usageKey, 0);
            if (used >= bundle.maxUses()
                    && (onlineOwner == null || !onlineOwner.hasPermission("aethersky.admin.bypass"))) {
                event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_MAX_USES,
                        Map.of("detail", String.valueOf(bundle.maxUses())), null);
                return;
            }
        }

        Path schem = event.schematicPath() != null
                ? event.schematicPath()
                : resolveSchematic(gm, requestedName, bundle);
        if (schem != null) {
            event.setSchematicPath(schem);
        }
        if (bundle != null) {
            event.setBundleId(bundle.id());
            event.putAttribute(ATTR_BUNDLE, bundle);
            event.putAttribute(IslandLifecycleService.ATTR_BUNDLE_COST, bundle.cost());
            if (usageKey != null) {
                event.putAttribute(ATTR_USAGE_KEY, usageKey);
            }
            if (bundle.pasteOptions() != null) {
                event.putAttribute(IslandLifecycleService.ATTR_PASTE_OPTIONS, bundle.pasteOptions());
            }
            Integer h = bundle.heightFor(World.Environment.NORMAL);
            if (h != null && event.centerYOverride() == null) {
                event.setCenterYOverride(h);
            }
            if (bundle.initialRadius() > 0 && event.initialRadiusOverride() == null) {
                event.setInitialRadiusOverride(bundle.initialRadius());
            }
            if (bundle.maxRadius() > 0 && event.maxRadiusOverride() == null) {
                event.setMaxRadiusOverride(bundle.maxRadius());
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPreReset(IslandPreResetEvent event) {
        GameModeAddon gm = api.addons().getGameMode(event.island().gameModeId()).orElse(null);
        if (gm == null || !gm.supportsBlueprints()) {
            return;
        }
        String previousBundleId = event.island().meta().get(IslandLifecycleService.KEY_BUNDLE_ID).orElse(null);
        String effectiveKey = (event.schematicName() != null && !event.schematicName().isBlank())
                ? event.schematicName()
                : previousBundleId;
        BlueprintBundle bundle = resolveBundle(gm, effectiveKey);
        if (!event.adminBypass() && event.schematicName() != null && !event.schematicName().isBlank()
                && bundle == null && !gm.blueprintBundles().isEmpty()) {
            event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_NOT_FOUND,
                    Map.of("detail", event.schematicName().trim()), null);
            return;
        }
        boolean switchedBundle = bundle != null && event.schematicName() != null && !event.schematicName().isBlank()
                && !bundle.id().equals(previousBundleId);
        Player actor = event.actor();
        if (!event.adminBypass() && bundle != null && bundle.requirePermission() && actor != null
                && !actor.hasPermission("aethersky.admin.bypass")
                && !actor.hasPermission(bundle.effectivePermission(gm.gameModeId()))) {
            event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_NO_PERMISSION,
                    Map.of("detail", bundle.effectivePermission(gm.gameModeId())), null);
            return;
        }
        PlayerMetaKey<Integer> usageKey = (actor != null && bundle != null)
                ? usageMetaKey(gm.gameModeId(), bundle.id())
                : null;
        if (!event.adminBypass() && switchedBundle && bundle.maxUses() > 0 && usageKey != null) {
            int used = api.players().meta(actor.getUniqueId()).getOrDefault(usageKey, 0);
            if (used >= bundle.maxUses() && !actor.hasPermission("aethersky.admin.bypass")) {
                event.cancel(SOURCE_ID, SkyErrorCodes.BLUEPRINT_MAX_USES,
                        Map.of("detail", String.valueOf(bundle.maxUses())), null);
                return;
            }
        }

        Path schem = event.schematicPath() != null
                ? event.schematicPath()
                : resolveSchematic(gm, effectiveKey, bundle);
        if (schem != null) {
            event.setSchematicPath(schem);
        }
        if (bundle != null) {
            event.setBundleId(bundle.id());
            event.putAttribute(ATTR_BUNDLE, bundle);
            event.putAttribute(ATTR_SWITCHED_BUNDLE, switchedBundle);
            event.putAttribute(IslandLifecycleService.ATTR_BUNDLE_COST, switchedBundle ? bundle.cost() : 0.0);
            if (switchedBundle && usageKey != null) {
                event.putAttribute(ATTR_USAGE_KEY, usageKey);
            }
            if (bundle.pasteOptions() != null) {
                event.putAttribute(IslandLifecycleService.ATTR_PASTE_OPTIONS, bundle.pasteOptions());
            }
            Integer h = bundle.heightFor(World.Environment.NORMAL);
            if (h != null && event.pasteYOverride() == null) {
                event.setPasteYOverride(h);
            }
        }

        if (previousBundleId != null) {
            BlueprintBundle prevBundle = resolveBundle(gm, previousBundleId);
            Path fallbackSchem = resolveSchematic(gm, previousBundleId, prevBundle);
            if (fallbackSchem != null) {
                event.putAttribute(IslandLifecycleService.ATTR_FALLBACK_SCHEMATIC, fallbackSchem);
                if (prevBundle != null) {
                    Integer prevH = prevBundle.heightFor(World.Environment.NORMAL);
                    if (prevH != null) {
                        event.putAttribute(IslandLifecycleService.ATTR_FALLBACK_Y, prevH);
                    }
                    if (prevBundle.pasteOptions() != null) {
                        event.putAttribute(IslandLifecycleService.ATTR_FALLBACK_PASTE_OPTIONS, prevBundle.pasteOptions());
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPostCreate(IslandPostCreateEvent event) {
        handlePostPaste(event.island(), event.island().owner(), event.attributes());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPostReset(IslandPostResetEvent event) {
        UUID actorId = event.actorId() != null ? event.actorId() : event.island().owner();
        handlePostPaste(event.island(), actorId, event.attributes());
    }

    @SuppressWarnings("unchecked")
    private void handlePostPaste(Island island, UUID actorId, Map<String, Object> attrs) {
        Object rawBundle = attrs.get(ATTR_BUNDLE);
        if (!(rawBundle instanceof BlueprintBundle bundle)) {
            return;
        }
        Object rawUsageKey = attrs.get(ATTR_USAGE_KEY);
        if (rawUsageKey instanceof PlayerMetaKey<?> keyObj && bundle.maxUses() > 0) {
            PlayerMetaKey<Integer> usageKey = (PlayerMetaKey<Integer>) keyObj;
            var meta = api.players().meta(actorId);
            int nextUse = meta.getOrDefault(usageKey, 0) + 1;
            meta.set(usageKey, nextUse);
        }

        Object rawWorld = attrs.get(IslandLifecycleService.ATTR_PASTE_WORLD);
        Object rawRes = attrs.get(IslandLifecycleService.ATTR_PASTE_RESULT);
        if (!(rawWorld instanceof World world) || !(rawRes instanceof PasteResult res)) {
            return;
        }

        Integer bundleHeight = bundle.heightFor(World.Environment.NORMAL);
        int baseY = bundleHeight != null
                ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, bundleHeight))
                : island.geometry().centerY();
        double offX = bundle.spawnOffsetX();
        double offY = bundle.spawnOffsetY();
        double offZ = bundle.spawnOffsetZ();
        if (bundle.detectBedrockAnchor() && res.anchorOffset() != null && offX == 0.0 && offZ == 0.0) {
            offX = res.anchorOffset()[0] + 0.5;
            offY = res.anchorOffset()[1] + 1.0;
            offZ = res.anchorOffset()[2] + 0.5;
        } else {
            offX = offX == 0.0 ? 0.5 : offX;
            offZ = offZ == 0.0 ? 0.5 : offZ;
        }
        IslandPoint customHome = new IslandPoint(
                world.getName(),
                island.geometry().centerX() + offX,
                baseY + offY,
                island.geometry().centerZ() + offZ,
                bundle.spawnYaw(),
                bundle.spawnPitch()
        );
        api.geometry().setHome(island, "default", customHome, actorId);

        if (bundle.defaultBiome() != null && !bundle.defaultBiome().isBlank() && Bukkit.getServer() != null) {
            NamespacedKey key = NamespacedKey.fromString(bundle.defaultBiome().trim().toLowerCase(Locale.ROOT));
            if (key != null) {
                Biome b = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
                if (b != null) {
                    api.geometry().setBiome(island, b);
                }
            }
        }

        if (!bundle.postPasteCommands().isEmpty() && Bukkit.getServer() != null && api.plugin() != null) {
            String actorName = api.players().resolveName(actorId);
            String ownerName = api.players().resolveName(island.owner());
            for (String rawCmd : bundle.postPasteCommands()) {
                if (rawCmd == null || rawCmd.isBlank()) {
                    continue;
                }
                String cmd = rawCmd.trim()
                        .replace("<player>", actorName)
                        .replace("[player]", actorName)
                        .replace("<owner>", ownerName)
                        .replace("[owner]", ownerName)
                        .replace("<uuid>", actorId.toString())
                        .replace("<bundle>", bundle.id())
                        .replace("<island_id>", island.id().toString())
                        .replace("<world>", world.getName())
                        .replace("<x>", String.valueOf(island.geometry().centerX()))
                        .replace("<y>", String.valueOf(baseY))
                        .replace("<z>", String.valueOf(island.geometry().centerZ()));
                boolean asPlayer = false;
                if (cmd.startsWith("[SUDO]")) {
                    cmd = cmd.substring(6).trim();
                    asPlayer = true;
                } else if (cmd.startsWith("[PLAYER]")) {
                    cmd = cmd.substring(8).trim();
                    asPlayer = true;
                }
                if (cmd.startsWith("/")) {
                    cmd = cmd.substring(1);
                }
                final String finalCmd = cmd;
                if (asPlayer) {
                    Player p = Bukkit.getPlayer(actorId);
                    if (p != null && p.getScheduler() != null) {
                        p.getScheduler().run(api.plugin(), t -> Bukkit.dispatchCommand(p, finalCmd), null);
                    }
                } else {
                    Bukkit.getGlobalRegionScheduler().execute(api.plugin(),
                            () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCmd));
                }
            }
        }
    }

    private @Nullable BlueprintBundle resolveBundle(GameModeAddon gm, @Nullable String name) {
        Optional<BlueprintBundle> found = blueprints.getBundle(gm.gameModeId(), name);
        if (found.isPresent()) {
            return found.get();
        }
        return gm.blueprintBundle(name).orElse(null);
    }

    private @Nullable Path resolveSchematic(GameModeAddon gm, @Nullable String name, @Nullable BlueprintBundle bundle) {
        Path base = gm.schematicsDirectory().toAbsolutePath().normalize();
        if (bundle != null) {
            String rel = bundle.schematicFor(World.Environment.NORMAL);
            if (rel != null && !rel.isBlank()) {
                Path candidate = base.resolve(rel.trim()).normalize();
                if (candidate.startsWith(base) && !candidate.equals(base) && Files.isRegularFile(candidate)) {
                    return candidate;
                }
                Optional<Path> fallback = blueprints.resolveSchematicFile(gm.gameModeId(), rel);
                if (fallback.isPresent()) {
                    return fallback.get();
                }
            }
        }
        if (name != null && !name.isBlank() && gm.blueprintBundles().isEmpty()) {
            Path p = gm.availableSchematics().get(name);
            if (p != null) {
                return p;
            }
            Optional<Path> resolved = blueprints.resolveSchematicFile(gm.gameModeId(), name);
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        return gm.defaultSchematic();
    }
}
