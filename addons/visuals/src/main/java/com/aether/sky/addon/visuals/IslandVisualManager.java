package com.aether.sky.addon.visuals;

import com.aether.action.Action;
import com.aether.action.ActionKeys;
import com.aether.action.ActionRegistry;
import com.aether.action.ActionResult;
import com.aether.action.ActionType;
import com.aether.action.EvalContext;
import com.aether.action.meta.ParamSpec;
import com.aether.config.paper.MessageBundle;
import com.aether.registry.RegistrationHandle;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.TypeRegistry;
import com.aether.text.AetherText;
import com.aether.text.CompiledMessage;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.VisualService;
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
import java.util.Locale;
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
            IslandMetaKey.ofString(new NamespacedKey("as_visuals", "custom_holograms"));
    public static final IslandMetaKey<String> KEY_CUSTOM_NPCS =
            IslandMetaKey.ofString(new NamespacedKey("as_visuals", "custom_npcs"));

    private static final Gson GSON = new GsonBuilder().create();
    private static final Type HOLO_LIST_TYPE = new TypeToken<List<PersistedHologram>>() {
    }.getType();
    private static final Type NPC_LIST_TYPE = new TypeToken<List<PersistedNpc>>() {
    }.getType();

    @FunctionalInterface
    public interface MenuOpener {
        void open(UiService ui, Player player, Island island);
    }

    public record MenuTarget(
            String id,
            List<String> aliases,
            MenuOpener opener,
            SchemaDescriptor schema
    ) implements SchemaDescriptor.Described {
        public MenuTarget {
            id = TypeRegistry.normalizeKey(id);
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
            schema = schema != null ? schema : SchemaDescriptor.builder(id)
                    .aliases(aliases)
                    .category("sky_menu_target")
                    .owner("as_visuals")
                    .build();
        }
    }

    private final TypeRegistry<MenuTarget> menuTargets = createDefaultMenuTargets();

    private static TypeRegistry<MenuTarget> createDefaultMenuTargets() {
        var reg = new TypeRegistry<MenuTarget>();
        registerBuiltinMenu(reg, "main", (ui, p, island) -> ui.openMainPanel(p, island, null));
        registerBuiltinMenu(reg, "members", UiService::openMembersMenu);
        registerBuiltinMenu(reg, "settings", UiService::openSettingsMenu);
        registerBuiltinMenu(reg, "permissions", (ui, p, island) -> ui.openPermissionsMenu(p, island, null), "perms");
        registerBuiltinMenu(reg, "border", UiService::openBorderMenu);
        registerBuiltinMenu(reg, "size", UiService::openSizeMenu);
        registerBuiltinMenu(reg, "homes", UiService::openHomesMenu);
        registerBuiltinMenu(reg, "coops", UiService::openCoopsMenu);
        registerBuiltinMenu(reg, "templates", UiService::openTemplatesMenu);
        registerBuiltinMenu(reg, "bans", UiService::openBansMenu);
        registerBuiltinMenu(reg, "visitors", UiService::openVisitorsMenu);
        return reg;
    }

    private static void registerBuiltinMenu(TypeRegistry<MenuTarget> reg, String id, MenuOpener opener, String... aliases) {
        List<String> aliasList = aliases == null ? List.of() : List.of(aliases);
        reg.register(id, new MenuTarget(id, aliasList, opener, null), "as_visuals", TypeRegistry.DEFAULT_PRIORITY, aliasList);
    }

    public TypeRegistry<MenuTarget> menuTargets() {
        return menuTargets;
    }

    public RegistrationHandle registerMenuTarget(String id, MenuOpener opener, String owner, int priority, String... aliases) {
        List<String> aliasList = aliases == null ? List.of() : List.of(aliases);
        return menuTargets.register(id, new MenuTarget(id, aliasList, opener, null), owner, priority, aliasList);
    }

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

    private final @Nullable Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final SpatialIndex spatialIndex;
    private final VisualService visuals;
    private final Supplier<VisualsConfig> configSupplier;
    private final @Nullable MessageBundle messages;
    private final Supplier<UiService> uiSupplier;
    private volatile @Nullable IslandContextResolver contextResolver;
    private final ActionRegistry actionRegistry;

    private final Map<UUID, UUID> persistedToRuntimeHolo = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> persistedToRuntimeNpc = new ConcurrentHashMap<>();
    private final Map<UUID, String> runtimeNpcCommands = new ConcurrentHashMap<>();

    public IslandVisualManager(
            Plugin plugin,
            SpatialIndex spatialIndex,
            VisualService visuals,
            Supplier<VisualsConfig> configSupplier
    ) {
        this(plugin, spatialIndex, visuals, configSupplier, null, () -> UiService.NOOP);
    }

    public void setContextResolver(@Nullable IslandContextResolver contextResolver) {
        this.contextResolver = contextResolver;
    }

    public IslandVisualManager(
            Plugin plugin,
            SpatialIndex spatialIndex,
            VisualService visuals,
            Supplier<VisualsConfig> configSupplier,
            @Nullable MessageBundle messages,
            @Nullable Supplier<UiService> uiSupplier
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.spatialIndex = spatialIndex;
        this.visuals = visuals;
        this.configSupplier = configSupplier;
        this.messages = messages;
        this.uiSupplier = uiSupplier != null ? uiSupplier : () -> UiService.NOOP;
        this.actionRegistry = ActionRegistry.sharedOrLocal(plugin);
        this.actionRegistry.registerIdempotent(ActionType.ui(
                ActionKeys.of("aethersky", "menu"),
                payload -> ctx -> {
                    handleMenuAction(ctx, payload);
                    return ActionResult.CONTINUE;
                },
                ParamSpec.string("menu", false)
        ));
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
        VisualsConfig cfg = configSupplier.get();
        if (!cfg.hologramsEnabled() || !visuals.holograms().isAvailable()) {
            throw new IllegalStateException("HOLOGRAMS_UNAVAILABLE");
        }
        List<PersistedHologram> current = new ArrayList<>(listHolograms(island));
        if (maxAllowed != Integer.MAX_VALUE) {
            int cap = maxAllowed >= 0 ? maxAllowed : cfg.maxHologramsPerIsland();
            if (cap > 0 && current.size() >= cap) {
                throw new IllegalStateException("MAX_HOLOGRAMS_REACHED:" + cap);
            }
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
        VisualsConfig cfg = configSupplier.get();
        if (!cfg.npcsEnabled() || !visuals.npcs().isAvailable()) {
            throw new IllegalStateException("NPCS_UNAVAILABLE");
        }
        List<PersistedNpc> current = new ArrayList<>(listNpcs(island));
        if (maxAllowed != Integer.MAX_VALUE) {
            int cap = maxAllowed >= 0 ? maxAllowed : cfg.maxNpcsPerIsland();
            if (cap > 0 && current.size() >= cap) {
                throw new IllegalStateException("MAX_NPCS_REACHED:" + cap);
            }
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

    public synchronized void hydrateAll() {
        clearRuntimeVisuals();
        VisualsConfig cfg = configSupplier.get();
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

    private void clearRuntimeVisuals() {
        if (!persistedToRuntimeHolo.isEmpty()) {
            for (UUID runtimeId : persistedToRuntimeHolo.values()) {
                visuals.holograms().remove(runtimeId);
            }
            persistedToRuntimeHolo.clear();
        }
        if (!persistedToRuntimeNpc.isEmpty()) {
            for (UUID runtimeId : persistedToRuntimeNpc.values()) {
                runtimeNpcCommands.remove(runtimeId);
                visuals.npcs().remove(runtimeId);
            }
            persistedToRuntimeNpc.clear();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPostCreate(IslandPostCreateEvent event) {
        VisualsConfig cfg = configSupplier.get();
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
        Island npcIsland = spatialIndex.getIslandById(event.npc().islandId()).orElse(null);
        String expanded = cmd
                .replace("<player>", p.getName())
                .replace("{player}", p.getName())
                .replace("<island_id>", event.npc().islandId().toString())
                .replace("{island_id}", event.npc().islandId().toString());
        if (npcIsland != null) {
            String islName = npcIsland.identity().name() != null ? npcIsland.identity().name() : "";
            expanded = expanded.replace("<island>", islName).replace("{island}", islName);
        }
        String[] parts = expanded.split(";;");
        List<Action> actions = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                String line = (trimmed.indexOf(':') > 0 || actionRegistry.hasAction(trimmed))
                        ? trimmed
                        : "command: " + trimmed;
                actions.add(actionRegistry.compile(line));
            }
        }
        Map<String, String> vars = Map.of("player", p.getName(), "island_id", event.npc().islandId().toString());
        EvalContext ctx = new EvalContext() {
            @Override public Player player() { return p; }
            @Override public @Nullable Plugin plugin() { return plugin; }
            @Override public Map<String, String> variables() { return vars; }
            @Override public @Nullable String variable(String key) { return vars.get(key); }
            @Override public @Nullable net.kyori.adventure.text.Component resolveLangKey(
                    String key, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... resolvers) {
                return (messages != null && messages.hasKey(p.locale(), key))
                        ? messages.message(p.locale(), key, resolvers) : null;
            }
        };
        Runnable runner = () -> {
            if (p.isOnline()) {
                Action.executeAll(actions, ctx);
            }
        };
        if (scheduler != null) {
            scheduler.runForEntity(p, runner, null);
        } else {
            runner.run();
        }
    }

    private void handleMenuAction(EvalContext ctx, String targetMenu) {
        Player p = ctx.player();
        UiService ui = uiSupplier.get();
        if (p == null || ui == null || !ui.isAvailable()) {
            return;
        }
        String key = targetMenu != null ? targetMenu.trim().toLowerCase(Locale.ROOT) : "main";
        Island island = spatialIndex.getIslandAt(p.getLocation())
                .or(() -> contextResolver != null ? contextResolver.resolveForPlayer(p) : java.util.Optional.empty())
                .orElse(null);
        if (island == null) {
            return;
        }
        MenuTarget target = menuTargets.find(key).or(() -> menuTargets.find("main")).orElse(null);
        if (target != null) {
            target.opener().open(ui, p, island);
        }
    }

    private void spawnRuntimeHologram(UUID islandId, PersistedHologram h) {
        if (!visuals.holograms().isAvailable()) {
            return;
        }
        UUID persistedId = UUID.fromString(h.id());
        UUID previousRuntimeId = persistedToRuntimeHolo.remove(persistedId);
        if (previousRuntimeId != null) {
            visuals.holograms().remove(previousRuntimeId);
        }
        List<CompiledMessage> templates = h.lines().stream().map(CompiledMessage::compile).toList();
        HologramHandle handle = visuals.holograms().create(
                islandId, new IslandPoint(h.world(), h.x(), h.y(), h.z(), 0f, 0f), templates);
        persistedToRuntimeHolo.put(persistedId, handle.id());
    }

    private void spawnRuntimeNpc(UUID islandId, PersistedNpc n) {
        if (!visuals.npcs().isAvailable()) {
            return;
        }
        UUID persistedId = UUID.fromString(n.id());
        UUID previousRuntimeId = persistedToRuntimeNpc.remove(persistedId);
        if (previousRuntimeId != null) {
            runtimeNpcCommands.remove(previousRuntimeId);
            visuals.npcs().remove(previousRuntimeId);
        }
        String skin = (n.skin() != null && !n.skin().isBlank()) ? n.skin() : null;
        NpcHandle handle = visuals.npcs().spawn(
                islandId,
                new IslandPoint(n.world(), n.x(), n.y(), n.z(), n.yaw(), n.pitch()),
                AetherText.render(n.displayName()),
                skin
        );
        persistedToRuntimeNpc.put(persistedId, handle.id());
        if (n.command() != null && !n.command().isBlank()) {
            runtimeNpcCommands.put(handle.id(), n.command());
        }
    }
}
