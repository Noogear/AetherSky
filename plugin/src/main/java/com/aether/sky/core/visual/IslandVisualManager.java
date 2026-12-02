package com.aether.sky.core.visual;

import com.aether.config.paper.MessageTemplate;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.core.config.CoreConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Manages persisted island-scoped custom Holograms and NPCs stored in {@link com.aether.sky.api.island.IslandMetaContainer},
 * re-hydrating them on startup, cleaning them up on reset/delete, and dispatching NPC click commands.
 */
public final class IslandVisualManager implements Listener {

    public static final IslandMetaKey<String> KEY_CUSTOM_HOLOGRAMS =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "custom_holograms"));
    public static final IslandMetaKey<String> KEY_CUSTOM_NPCS =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "custom_npcs"));

    private static final Gson GSON = new GsonBuilder().create();
    private static final Type HOLO_LIST_TYPE = new TypeToken<List<PersistedHologram>>() {
    }.getType();
    private static final Type NPC_LIST_TYPE = new TypeToken<List<PersistedNpc>>() {
    }.getType();

    public record PersistedHologram(
            String id,
            String world,
            double x,
            double y,
            double z,
            List<String> lines
    ) {
    }

    public record PersistedNpc(
            String id,
            String world,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            String displayName,
            @Nullable String skin,
            @Nullable String command
    ) {
    }

    private final @Nullable AetherScheduler scheduler;
    private final SpatialIndex spatialIndex;
    private final VisualService visuals;
    private final Supplier<CoreConfig.VisualSection> configSupplier;

    private final Map<UUID, UUID> persistedToRuntimeHolo = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> persistedToRuntimeNpc = new ConcurrentHashMap<>();
    private final Map<UUID, String> runtimeNpcCommands = new ConcurrentHashMap<>();

    public IslandVisualManager(
            Plugin plugin,
            SpatialIndex spatialIndex,
            VisualService visuals,
            Supplier<CoreConfig.VisualSection> configSupplier
    ) {
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.spatialIndex = spatialIndex;
        this.visuals = visuals;
        this.configSupplier = configSupplier;
    }

    public List<PersistedHologram> listHolograms(Island island) {
        String raw = island.meta().get(KEY_CUSTOM_HOLOGRAMS).orElse(null);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<PersistedHologram> parsed = GSON.fromJson(raw, HOLO_LIST_TYPE);
            return parsed != null ? Collections.unmodifiableList(parsed) : List.of();
        } catch (Throwable ex) {
            return List.of();
        }
    }

    public List<PersistedNpc> listNpcs(Island island) {
        String raw = island.meta().get(KEY_CUSTOM_NPCS).orElse(null);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<PersistedNpc> parsed = GSON.fromJson(raw, NPC_LIST_TYPE);
            return parsed != null ? Collections.unmodifiableList(parsed) : List.of();
        } catch (Throwable ex) {
            return List.of();
        }
    }

    public PersistedHologram addHologram(Island island, IslandPoint point, List<String> lines, int maxAllowed) {
        CoreConfig.VisualSection cfg = configSupplier.get();
        if (!cfg.hologramsEnabled() || !visuals.holograms().isAvailable()) {
            throw new IllegalStateException("HOLOGRAMS_UNAVAILABLE");
        }
        List<PersistedHologram> current = new ArrayList<>(listHolograms(island));
        int cap = maxAllowed >= 0 ? maxAllowed : cfg.maxHologramsPerIsland();
        if (cap > 0 && current.size() >= cap) {
            throw new IllegalStateException("MAX_HOLOGRAMS_REACHED:" + cap);
        }
        UUID id = UUID.randomUUID();
        PersistedHologram entry = new PersistedHologram(id.toString(), point.worldName(), point.x(), point.y(), point.z(), List.copyOf(lines));
        current.add(entry);
        island.meta().set(KEY_CUSTOM_HOLOGRAMS, GSON.toJson(current));
        spawnRuntimeHologram(island.id(), entry);
        return entry;
    }

    public boolean removeHologram(Island island, String shortOrFullId) {
        List<PersistedHologram> current = new ArrayList<>(listHolograms(island));
        String needle = shortOrFullId.trim().toLowerCase();
        PersistedHologram removed = null;
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i).id().toLowerCase().startsWith(needle)) {
                removed = current.remove(i);
                break;
            }
        }
        if (removed == null) {
            return false;
        }
        if (current.isEmpty()) {
            island.meta().remove(KEY_CUSTOM_HOLOGRAMS);
        } else {
            island.meta().set(KEY_CUSTOM_HOLOGRAMS, GSON.toJson(current));
        }
        UUID runtimeId = persistedToRuntimeHolo.remove(UUID.fromString(removed.id()));
        if (runtimeId != null) {
            visuals.holograms().remove(runtimeId);
        }
        return true;
    }

    public void clearHolograms(Island island) {
        for (PersistedHologram h : listHolograms(island)) {
            UUID runtimeId = persistedToRuntimeHolo.remove(UUID.fromString(h.id()));
            if (runtimeId != null) {
                visuals.holograms().remove(runtimeId);
            }
        }
        island.meta().remove(KEY_CUSTOM_HOLOGRAMS);
        visuals.holograms().removeAllForIsland(island.id());
    }

    public PersistedNpc spawnNpc(
            Island island,
            IslandPoint point,
            String displayName,
            @Nullable String skin,
            @Nullable String command,
            int maxAllowed
    ) {
        CoreConfig.VisualSection cfg = configSupplier.get();
        if (!cfg.npcsEnabled() || !visuals.npcs().isAvailable()) {
            throw new IllegalStateException("NPCS_UNAVAILABLE");
        }
        List<PersistedNpc> current = new ArrayList<>(listNpcs(island));
        int cap = maxAllowed >= 0 ? maxAllowed : cfg.maxNpcsPerIsland();
        if (cap > 0 && current.size() >= cap) {
            throw new IllegalStateException("MAX_NPCS_REACHED:" + cap);
        }
        UUID id = UUID.randomUUID();
        String effectiveCmd = (command != null && !command.isBlank()) ? command.trim() : cfg.npcDefaultClickCommand();
        PersistedNpc entry = new PersistedNpc(
                id.toString(), point.worldName(), point.x(), point.y(), point.z(),
                point.yaw(), point.pitch(), displayName, skin, effectiveCmd
        );
        current.add(entry);
        island.meta().set(KEY_CUSTOM_NPCS, GSON.toJson(current));
        spawnRuntimeNpc(island.id(), entry);
        return entry;
    }

    public boolean removeNpc(Island island, String shortOrFullId) {
        List<PersistedNpc> current = new ArrayList<>(listNpcs(island));
        String needle = shortOrFullId.trim().toLowerCase();
        PersistedNpc removed = null;
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i).id().toLowerCase().startsWith(needle)) {
                removed = current.remove(i);
                break;
            }
        }
        if (removed == null) {
            return false;
        }
        if (current.isEmpty()) {
            island.meta().remove(KEY_CUSTOM_NPCS);
        } else {
            island.meta().set(KEY_CUSTOM_NPCS, GSON.toJson(current));
        }
        UUID runtimeId = persistedToRuntimeNpc.remove(UUID.fromString(removed.id()));
        if (runtimeId != null) {
            runtimeNpcCommands.remove(runtimeId);
            visuals.npcs().remove(runtimeId);
        }
        return true;
    }

    public void clearNpcs(Island island) {
        for (PersistedNpc n : listNpcs(island)) {
            UUID runtimeId = persistedToRuntimeNpc.remove(UUID.fromString(n.id()));
            if (runtimeId != null) {
                runtimeNpcCommands.remove(runtimeId);
                visuals.npcs().remove(runtimeId);
            }
        }
        island.meta().remove(KEY_CUSTOM_NPCS);
        visuals.npcs().removeAllForIsland(island.id());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onReady(AetherSkyReadyEvent event) {
        CoreConfig.VisualSection cfg = configSupplier.get();
        for (Island island : spatialIndex.allActiveIslands()) {
            if (cfg.hologramsEnabled() && visuals.holograms().isAvailable()) {
                for (PersistedHologram h : listHolograms(island)) {
                    spawnRuntimeHologram(island.id(), h);
                }
            }
            if (cfg.npcsEnabled() && visuals.npcs().isAvailable()) {
                for (PersistedNpc n : listNpcs(island)) {
                    spawnRuntimeNpc(island.id(), n);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPostCreate(IslandPostCreateEvent event) {
        CoreConfig.VisualSection cfg = configSupplier.get();
        if (!cfg.defaultIslandNpcEnabled() || !cfg.npcsEnabled() || !visuals.npcs().isAvailable()) {
            return;
        }
        Island isl = event.island();
        IslandPoint pt = new IslandPoint(
                isl.geometry().primaryWorld(),
                isl.geometry().centerX() + cfg.defaultIslandNpcOffsetX(),
                isl.geometry().centerY() + cfg.defaultIslandNpcOffsetY(),
                isl.geometry().centerZ() + cfg.defaultIslandNpcOffsetZ(),
                0.0f, 0.0f
        );
        try {
            spawnNpc(isl, pt, cfg.defaultIslandNpcName(), cfg.defaultIslandNpcSkin(), cfg.defaultIslandNpcCommand(), 0);
        } catch (Throwable ignored) {
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPostReset(IslandPostResetEvent event) {
        clearHolograms(event.island());
        clearNpcs(event.island());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPostDelete(IslandPostDeleteEvent event) {
        clearHolograms(event.island());
        clearNpcs(event.island());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNpcInteract(IslandNpcInteractEvent event) {
        if (event.interactionType() == IslandNpcInteractEvent.InteractionType.ATTACK) {
            return;
        }
        String cmd = runtimeNpcCommands.get(event.npc().id());
        if (cmd == null || cmd.isBlank()) {
            cmd = configSupplier.get().npcDefaultClickCommand();
        }
        if (cmd == null || cmd.isBlank()) {
            return;
        }
        Player p = event.player();
        String clean = cmd.startsWith("/") ? cmd.substring(1) : cmd;
        String finalCmd = clean.replace("<player>", p.getName());
        scheduler.runForEntity(p, () -> {
            if (p.isOnline()) {
                p.performCommand(finalCmd);
            }
        }, null);
    }

    private void spawnRuntimeHologram(UUID islandId, PersistedHologram h) {
        if (!visuals.holograms().isAvailable()) {
            return;
        }
        List<MessageTemplate> templates = h.lines().stream().map(MessageTemplate::of).toList();
        HologramHandle handle = visuals.holograms().create(
                islandId, new IslandPoint(h.world(), h.x(), h.y(), h.z(), 0f, 0f), templates);
        persistedToRuntimeHolo.put(UUID.fromString(h.id()), handle.id());
    }

    private void spawnRuntimeNpc(UUID islandId, PersistedNpc n) {
        if (!visuals.npcs().isAvailable()) {
            return;
        }
        String skin = (n.skin() != null && !n.skin().isBlank()) ? n.skin() : null;
        NpcHandle handle = visuals.npcs().spawn(
                islandId,
                new IslandPoint(n.world(), n.x(), n.y(), n.z(), n.yaw(), n.pitch()),
                MiniMessage.miniMessage().deserialize(n.displayName()),
                skin
        );
        persistedToRuntimeNpc.put(UUID.fromString(n.id()), handle.id());
        if (n.command() != null && !n.command().isBlank()) {
            runtimeNpcCommands.put(handle.id(), n.command());
        }
    }
}
