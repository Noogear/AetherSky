package com.aether.sky.core.addon;

import com.aether.config.annotation.Default;
import com.aether.config.annotation.Key;
import com.aether.config.core.ConfigManager;
import com.aether.config.bind.NamingStrategy;
import com.aether.config.bind.UnknownKeyPolicy;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.interpolate.InterpolationMode;
import com.aether.config.view.ConfigSection;
import com.aether.extension.AddonManifest;
import com.aether.extension.DagAddonClassLoader;
import com.aether.extension.DependencyGraphSorter;
import com.aether.kernel.ComponentContext;
import com.aether.kernel.ComponentLifecycle;
import com.aether.runtime.ResourceScope;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.AddonState;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Discovers, topologically sorts, loads, enables, and cleanly tears down JAR addons and external Paper plugin addons.
 */
public final class AddonManagerImpl implements AddonManager {

    static final List<String> BLOCKED_HOST_PREFIXES = List.of(
            "com.aether.sky.core.",
            "com.aether.sky.dist."
    );

    static final List<String> PARENT_FIRST_PREFIXES = List.of(
            "com.aether.sky.api.",
            "com.aether.action.",
            "com.aether.command.",
            "com.aether.common.",
            "com.aether.config.",
            "com.aether.database.",
            "com.aether.economy.",
            "com.aether.extension.",
            "com.aether.gui.",
            "com.aether.hologram.",
            "com.aether.hook.",
            "com.aether.item.",
            "com.aether.kernel.",
            "com.aether.loop.",
            "com.aether.math.",
            "com.aether.objective.",
            "com.aether.packet.",
            "com.aether.dialog.",
            "com.aether.protection.",
            "com.aether.registry.",
            "com.aether.runtime.",
            "com.aether.text.",
            "com.aether.world.",
            "com.github.benmanes.caffeine.",
            "com.zaxxer.hikari.",
            "redis.clients.jedis."
    );

    private static final Pattern PERMISSION_NODE_PATTERN = Pattern.compile("[a-z0-9._*-]+");

    private record PermissionYml(
            @Key("default") @Default("op") String defaultValue,
            @Default("") String description,
            List<String> bundles,
            Map<String, Boolean> children
    ) {
    }

    private record AddonYml(
            String id,
            @Default("") String name,
            @Default("1.0.0") String version,
            String apiVersion,
            int spiVersion,
            String coreMinVersion,
            String main,
            List<String> depend,
            List<String> softDepend,
            List<String> authors,
            Map<String, PermissionYml> permissions
    ) {
    }

    public static final String HOST_API_VERSION = "1.0";
    public static final int HOST_SPI_VERSION = 2;

    private record LoadedEntry(
            AddonDescription description,
            AetherAddon instance,
            AddonContextImpl context,
            @Nullable DagAddonClassLoader classLoader,
            ClassLoader exportClassLoader,
            boolean managedByJarManager
    ) {
    }

    private final class ManagedSkyAddon implements com.aether.extension.AddonManager.ManagedAddon,
            ComponentLifecycle.Enableable, ComponentLifecycle.Disposable {
        final AddonDescription description;
        final AetherAddon instance;
        final AddonContextImpl context;
        final DagAddonClassLoader classLoader;

        ManagedSkyAddon(AddonDescription description, AetherAddon instance, AddonContextImpl context, DagAddonClassLoader classLoader) {
            this.description = description;
            this.instance = instance;
            this.context = context;
            this.classLoader = classLoader;
        }

        @Override
        public void enable(ComponentContext compCtx) {
            compCtx.scope().track(context::cleanup);
            registerManifestPermissions(context, description);
            instance.attachContext(context);
            instance.onLoad(context);
            instance.setState(AddonState.LOADED);
            addons.put(description.id(), new LoadedEntry(description, instance, context, classLoader, classLoader, true));
            if (instance instanceof GameModeAddon gm) {
                activeGameMode = gm;
            }
            logger.info("Loaded addon {} v{}", description.name(), description.version());
        }

        @Override
        public void disable() {
            try {
                instance.onDisable();
                if (instance.state() != AddonState.FAILED) {
                    instance.setState(AddonState.DISABLED);
                }
            } catch (Throwable ex) {
                logger.warn("Error disabling addon '{}'", description.id(), ex);
            }
        }
    }

    private final Plugin hostPlugin;
    private final Path addonsDir;
    private final ConfigManager baseConfigManager;
    private final ConfigManager manifestConfigManager;
    private final AetherSkyProvider api;
    private final ComponentLogger logger;
    private final java.util.function.BooleanSupplier logConfigDiagnostics;
    private final com.aether.extension.AddonManager<ManagedSkyAddon> jarManager;

    private final Map<String, LoadedEntry> addons = new LinkedHashMap<>();
    private volatile @Nullable GameModeAddon activeGameMode;

    public AddonManagerImpl(
            Plugin hostPlugin,
            Path addonsDir,
            ConfigManager baseConfigManager,
            AetherSkyProvider api,
            ComponentLogger logger
    ) {
        this(hostPlugin, addonsDir, baseConfigManager, api, logger, () -> true);
    }

    public AddonManagerImpl(
            Plugin hostPlugin,
            Path addonsDir,
            ConfigManager baseConfigManager,
            AetherSkyProvider api,
            ComponentLogger logger,
            java.util.function.BooleanSupplier logConfigDiagnostics
    ) {
        this.hostPlugin = hostPlugin;
        this.addonsDir = addonsDir;
        this.baseConfigManager = baseConfigManager;
        this.manifestConfigManager = baseConfigManager.fork()
                .naming(NamingStrategy.KEBAB_CASE)
                .unknownKeys(UnknownKeyPolicy.ERROR)
                .interpolation(InterpolationMode.DISABLED)
                .strictMode(true)
                .build();
        this.api = api;
        this.logger = logger;
        this.logConfigDiagnostics = logConfigDiagnostics;
        this.jarManager = new com.aether.extension.AddonManager<>(
                hostPlugin.getClass().getClassLoader(),
                api != null ? api.services() : null,
                BLOCKED_HOST_PREFIXES,
                PARENT_FIRST_PREFIXES,
                ex -> logger.error("Addon lifecycle error", ex)
        );
    }

    public void discoverAndLoadAll() {
        try {
            Files.createDirectories(addonsDir);
        } catch (IOException ex) {
            logger.error("Failed to create addons directory: {}", addonsDir, ex);
            return;
        }

        Map<String, AddonDescription> descById = new LinkedHashMap<>();
        List<com.aether.extension.AddonManager.DiscoveryEntry> discoveryEntries = new ArrayList<>();
        try (Stream<Path> stream = Files.list(addonsDir)) {
            List<Path> jars = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .toList();
            for (Path jar : jars) {
                AddonDescription desc = readDescription(jar);
                if (desc != null) {
                    AddonManifest manifest = new AddonManifest(
                            desc.id(), desc.name(), desc.version(), desc.apiVersion(),
                            desc.mainClass(), desc.depend(), desc.softDepend(), desc.authors()
                    );
                    if (!manifest.isApiCompatible(HOST_API_VERSION)) {
                        logger.error("Rejected addon '{}': requires API {} (host provides {})",
                                desc.id(), desc.apiVersion(), HOST_API_VERSION);
                        continue;
                    }
                    descById.put(desc.id(), desc);
                    discoveryEntries.add(new com.aether.extension.AddonManager.DiscoveryEntry(manifest, jar));
                }
            }
        } catch (IOException ex) {
            logger.error("Failed to scan addons directory {}", addonsDir, ex);
            return;
        }

        if (discoveryEntries.isEmpty()) {
            return;
        }

        Map<String, String> failures = jarManager.loadAll(
                discoveryEntries,
                addons.keySet(),
                (manifest, loader) -> instantiateJarAddon(descById.get(manifest.id()), loader)
        );
        failures.forEach((id, reason) ->
                logger.error("Rejected/failed addon '{}': {}", id, reason));
    }

    private ManagedSkyAddon instantiateJarAddon(AddonDescription desc, DagAddonClassLoader loader) throws Exception {
        for (String depId : desc.depend()) {
            LoadedEntry ext = addons.get(depId);
            if (ext != null && !ext.managedByJarManager()) {
                loader.addDependencyLoader(ext.exportClassLoader());
            }
        }
        for (String softId : desc.softDepend()) {
            LoadedEntry ext = addons.get(softId);
            if (ext != null && !ext.managedByJarManager()) {
                loader.addDependencyLoader(ext.exportClassLoader());
            }
        }
        Class<?> mainCls = Class.forName(desc.mainClass(), true, loader);
        if (!AetherAddon.class.isAssignableFrom(mainCls)) {
            throw new IllegalStateException("Main class " + desc.mainClass() + " must extend AetherAddon");
        }
        AetherAddon instance = (AetherAddon) mainCls.getDeclaredConstructor().newInstance();
        if (instance instanceof GameModeAddon) {
            GameModeAddon existing = activeGameMode;
            if (existing != null) {
                throw new IllegalStateException("AetherSky supports only a single GameModeAddon per server instance; already loaded '"
                        + existing.gameModeId() + "', refusing addon '" + desc.id() + "'.");
            }
        }
        Path dataDir = addonsDir.resolve(desc.id());
        Files.createDirectories(dataDir);
        AddonContextImpl ctx = new AddonContextImpl(
                hostPlugin,
                desc,
                dataDir,
                baseConfigManager.fork().build(),
                loader::openLocalResource,
                api,
                ComponentLogger.logger("AetherSky/" + desc.name()),
                logConfigDiagnostics
        );
        return new ManagedSkyAddon(desc, instance, ctx, loader);
    }

    public void enableAll() {
        var descriptions = addons.values().stream().map(LoadedEntry::description).toList();
        var sorted = DependencyGraphSorter.sort(
                descriptions,
                AddonDescription::id,
                AddonDescription::depend,
                AddonDescription::softDepend,
                Set.of(),
                java.util.Comparator.comparing(
                        description -> !(addons.get(description.id()).instance() instanceof GameModeAddon))
        );
        for (AddonDescription description : sorted.ordered()) {
            LoadedEntry entry = addons.get(description.id());
            if (entry == null) continue;
            if (description.depend().stream().anyMatch(id -> !addons.containsKey(id))) {
                logger.error("Failed to enable addon '{}': a dependency failed to enable.", description.id());
                withdraw(description.id());
            } else {
                enableSingle(entry);
            }
        }
    }

    private void enableSingle(LoadedEntry entry) {
        AetherAddon addon = entry.instance();
        if (addon.state() != AddonState.LOADED) {
            return;
        }
        try {
            addon.onEnable(entry.context());
            addon.setState(AddonState.ENABLED);
            if (addon instanceof GameModeAddon gm) {
                String primaryWorld = gm.primaryWorldSpec().worldName();
                api.worlds().registerGameModeWorld(primaryWorld, gm.gameModeId(), gm.primaryWorldSpec().environment());
                gm.extraWorldSpecs().forEach(spec -> {
                    api.worlds().registerGameModeWorld(spec.worldName(), gm.gameModeId(), spec.environment());
                    api.spatial().registerWorldAlias(primaryWorld, spec.worldName());
                });
            }
            logger.info("Enabled addon {} v{}", entry.description().name(), entry.description().version());
        } catch (Throwable ex) {
            logger.error("Failed to enable addon '{}'; rolling back.", entry.description().id(), ex);
            withdraw(entry.description().id());
        }
    }

    public void markReadyAll() {
        for (LoadedEntry entry : addons.values()) {
            if (entry.instance().state() == AddonState.ENABLED) {
                try {
                    entry.instance().onReady();
                    entry.instance().setState(AddonState.READY);
                } catch (Throwable ex) {
                    logger.error("Error in onReady() for addon '{}'", entry.description().id(), ex);
                }
            }
        }
    }

    public void withdraw(String addonId) {
        LoadedEntry removed = addons.remove(addonId);
        if (removed == null) {
            return;
        }
        if (removed.instance() == activeGameMode) {
            activeGameMode = null;
        }
        removed.instance().setState(AddonState.FAILED);
        if (removed.managedByJarManager()) {
            jarManager.unload(addonId);
            return;
        }
        try {
            removed.instance().onDisable();
        } catch (Throwable ignored) {
        }
        removed.context().cleanup();
        if (removed.classLoader() != null) {
            try {
                removed.classLoader().close();
            } catch (IOException ignored) {
            }
        }
    }

    public void disableAll() {
        List<LoadedEntry> reverse = new ArrayList<>(addons.values());
        Collections.reverse(reverse);
        for (LoadedEntry entry : reverse) {
            if (entry.managedByJarManager()) continue;
            try {
                entry.instance().onDisable();
                entry.instance().setState(AddonState.DISABLED);
            } catch (Throwable ex) {
                logger.warn("Error disabling addon '{}'", entry.description().id(), ex);
            }
            entry.context().cleanup();
        }
        jarManager.close();
        addons.clear();
        activeGameMode = null;
    }

    @Override
    public void registerExternal(Plugin ownerPlugin, AddonDescription description, AetherAddon addon) {
        if (addons.containsKey(description.id())) {
            throw new IllegalArgumentException("Addon already registered: " + description.id());
        }
        if (addon instanceof GameModeAddon) {
            GameModeAddon existing = activeGameMode;
            if (existing != null) {
                throw new IllegalStateException("AetherSky supports only a single GameModeAddon per server instance; already loaded '"
                        + existing.gameModeId() + "', refusing addon '" + description.id() + "'.");
            }
        }
        Path dataDir = ownerPlugin.getDataPath();
        AddonContextImpl ctx = new AddonContextImpl(
                ownerPlugin,
                description,
                dataDir,
                baseConfigManager.fork().build(),
                PaperDiagnostics.resourceProvider(ownerPlugin),
                api,
                ownerPlugin.getComponentLogger(),
                logConfigDiagnostics
        );
        try {
            registerManifestPermissions(ctx, description);
            addon.attachContext(ctx);
            addon.onLoad(ctx);
            addon.setState(AddonState.LOADED);
        } catch (Throwable ex) {
            ctx.cleanup();
            throw ex;
        }
        LoadedEntry entry = new LoadedEntry(description, addon, ctx, null, ownerPlugin.getClass().getClassLoader(), false);
        addons.put(description.id(), entry);
        // Attach late-registered external plugin classloader to any JAR addon declaring it in softDepend
        for (LoadedEntry existing : addons.values()) {
            if (existing.classLoader() != null && existing.description().softDepend().contains(description.id())) {
                existing.classLoader().addDependencyLoader(entry.exportClassLoader());
            }
        }
        if (addon instanceof GameModeAddon gm) {
            activeGameMode = gm;
        }
        enableSingle(entry);
    }

    @Override
    public void reloadAll() {
        for (LoadedEntry entry : addons.values()) {
            try {
                entry.instance().onReload();
            } catch (Throwable ex) {
                logger.error("Failed to reload addon '{}'", entry.description().id(), ex);
            }
        }
    }

    @Override
    public CompletableFuture<Void> reloadAllAsync() {
        List<CompletableFuture<Void>> futures = new ArrayList<>(addons.size());
        for (LoadedEntry entry : addons.values()) {
            try {
                futures.add(entry.instance().onReloadAsync().exceptionally(ex -> {
                    logger.error("Failed to reload addon '{}'", entry.description().id(), ex);
                    return null;
                }));
            } catch (Throwable ex) {
                logger.error("Failed to reload addon '{}'", entry.description().id(), ex);
            }
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    @Override
    public boolean reloadAddon(String addonId) {
        LoadedEntry entry = addons.get(addonId);
        if (entry == null) {
            return false;
        }
        try {
            entry.instance().onReload();
            return true;
        } catch (Throwable ex) {
            logger.error("Failed to reload addon '{}'", addonId, ex);
            return false;
        }
    }

    @Override
    public CompletableFuture<Boolean> reloadAddonAsync(String addonId) {
        LoadedEntry entry = addons.get(addonId);
        if (entry == null) {
            return CompletableFuture.completedFuture(false);
        }
        try {
            return entry.instance().onReloadAsync()
                    .thenApply(v -> true)
                    .exceptionally(ex -> {
                        logger.error("Failed to reload addon '{}'", addonId, ex);
                        return false;
                    });
        } catch (Throwable ex) {
            logger.error("Failed to reload addon '{}'", addonId, ex);
            return CompletableFuture.completedFuture(false);
        }
    }

    @Override
    public boolean unloadAddon(String addonId) {
        if (!addons.containsKey(addonId)) {
            return false;
        }
        withdraw(addonId);
        return true;
    }

    @Override
    public Collection<AetherAddon> addons() {
        return addons.values().stream().map(LoadedEntry::instance).toList();
    }

    @Override
    public Optional<AetherAddon> getAddon(String id) {
        LoadedEntry entry = addons.get(id);
        return entry != null ? Optional.of(entry.instance()) : Optional.empty();
    }

    @Override
    public Optional<GameModeAddon> activeGameMode() {
        return Optional.ofNullable(activeGameMode);
    }

    @Nullable AddonDescription readDescription(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry("addon.yml");
            if (entry == null) {
                logger.warn("Skipping jar without addon.yml: {}", jarPath.getFileName());
                return null;
            }
            try (InputStreamReader reader = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection section = manifestConfigManager.parseSection(jarPath.getFileName().toString() + "!/addon.yml", reader, diag);
                if (!validateRawPermissionsShape(section, jarPath)) {
                    return null;
                }
                AddonYml yml = manifestConfigManager.binder().bind(AddonYml.class, section, null, null);
                if (diag.hasErrors()) {
                    logger.error("Invalid addon.yml in {}: {}", jarPath.getFileName(), diag.formatAll());
                    return null;
                }
                if (yml.id() == null || !yml.id().matches("[a-z0-9_-]+")
                        || yml.main() == null || yml.main().isBlank()
                        || yml.apiVersion() == null || !yml.apiVersion().matches("[0-9]{1,9}\\.[0-9]{1,9}")) {
                    logger.error("Invalid addon.yml in {}: expected id, main and api-version", jarPath.getFileName());
                    return null;
                }
                if (yml.spiVersion() != HOST_SPI_VERSION) {
                    logger.error("Addon {} declares SPI {}, expected {}. Install its matching addon JAR.",
                            jarPath.getFileName(), yml.spiVersion(), HOST_SPI_VERSION);
                    return null;
                }
                var meta = hostPlugin.getPluginMeta();
                String coreVersion = meta != null ? meta.getVersion() : "1.0.0-SNAPSHOT";
                if (!meetsCoreVersion(coreVersion, yml.coreMinVersion())) {
                    logger.error("Addon {} requires core-min-version {}, available {}.",
                            jarPath.getFileName(), yml.coreMinVersion(), coreVersion);
                    return null;
                }
                Map<String, AddonDescription.PermissionDeclaration> permissions = parsePermissions(yml.permissions(), jarPath);
                if (permissions == null) {
                    return null;
                }
                var manifest = new AddonManifest(yml.id(), yml.name(), yml.version(), yml.apiVersion(), yml.main(),
                        yml.depend(), yml.softDepend(), yml.authors());
                if (!manifest.isApiCompatible(HOST_API_VERSION)) {
                    logger.error("Addon {} requires API {}, available {}", yml.id(), yml.apiVersion(), HOST_API_VERSION);
                    return null;
                }
                if (diag.hasWarnings() && logConfigDiagnostics.getAsBoolean()) {
                    logger.warn("Diagnostics in {}!/addon.yml:\n{}", jarPath.getFileName(), diag.formatAll());
                }
                String display = yml.name().isBlank() ? yml.id() : yml.name();
                return new AddonDescription(
                        yml.id(),
                        display,
                        yml.version(),
                        yml.apiVersion(),
                        yml.main(),
                        yml.depend(),
                        yml.softDepend(),
                        yml.authors(),
                        permissions
                );
            }
        } catch (Exception ex) {
            logger.error("Failed to read addon.yml from {}", jarPath.getFileName(), ex);
            return null;
        }
    }

    private static boolean meetsCoreVersion(String running, String required) {
        if (required == null || !required.matches("[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}(?:-SNAPSHOT)?")) return false;
        String[] installed = running.split("[-+]", 2)[0].split("\\.");
        String[] minimum = required.split("-", 2)[0].split("\\.");
        if (installed.length != 3) return false;
        for (int i = 0; i < minimum.length; i++) {
            int comparison = Integer.compare(Integer.parseInt(installed[i]), Integer.parseInt(minimum[i]));
            if (comparison != 0) return comparison > 0;
        }
        return !running.contains("-") || required.endsWith("-SNAPSHOT");
    }

    private boolean validateRawPermissionsShape(ConfigSection section, Path jarPath) {
        ConfigNode.MapEntry permissionsEntry = section.node().entry("permissions");
        if (permissionsEntry == null || permissionsEntry.value() instanceof ConfigNode.NullNode) {
            return true;
        }
        if (!(permissionsEntry.value() instanceof ConfigNode.MapNode mapNode)) {
            logger.error("Invalid addon.yml in {}: 'permissions' must be a mapping", jarPath.getFileName());
            return false;
        }
        for (ConfigNode.MapEntry entry : mapNode.entries().values()) {
            if (!(entry.value() instanceof ConfigNode.MapNode) && !(entry.value() instanceof ConfigNode.NullNode)) {
                logger.error("Invalid addon.yml in {}: permission '{}' must be a mapping", jarPath.getFileName(), entry.key());
                return false;
            }
        }
        return true;
    }

    private @Nullable Map<String, AddonDescription.PermissionDeclaration> parsePermissions(
            @Nullable Map<String, PermissionYml> raw,
            Path jarPath
    ) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, AddonDescription.PermissionDeclaration> parsed = new LinkedHashMap<>(raw.size());
        for (var entry : raw.entrySet()) {
            String node = entry.getKey();
            if (node == null || !PERMISSION_NODE_PATTERN.matcher(node).matches()) {
                logger.error("Invalid permission node '{}' in {}", node, jarPath.getFileName());
                return null;
            }
            PermissionYml spec = entry.getValue();
            if (spec == null) {
                parsed.put(node, new AddonDescription.PermissionDeclaration(PermissionDefault.OP, "", List.of(), Map.of()));
                continue;
            }
            String rawDef = spec.defaultValue() != null ? spec.defaultValue().trim() : "op";
            PermissionDefault def = PermissionDefault.getByName(rawDef);
            if (def == null) {
                logger.error("Invalid permission default '{}' for '{}' in {}", rawDef, node, jarPath.getFileName());
                return null;
            }
            List<String> bundles = new ArrayList<>();
            if (spec.bundles() != null) {
                for (String bundle : spec.bundles()) {
                    if (bundle == null || !PERMISSION_NODE_PATTERN.matcher(bundle).matches()) {
                        logger.error("Invalid permission bundle '{}' for '{}' in {}", bundle, node, jarPath.getFileName());
                        return null;
                    }
                    bundles.add(bundle);
                }
            }
            Map<String, Boolean> children = new LinkedHashMap<>();
            if (spec.children() != null) {
                for (var child : spec.children().entrySet()) {
                    if (child.getKey() == null || !PERMISSION_NODE_PATTERN.matcher(child.getKey()).matches()
                            || child.getValue() == null) {
                        logger.error("Invalid permission child '{}' for '{}' in {}", child.getKey(), node, jarPath.getFileName());
                        return null;
                    }
                    children.put(child.getKey(), child.getValue());
                }
            }
            parsed.put(node, new AddonDescription.PermissionDeclaration(def, spec.description(), bundles, children));
        }
        return parsed;
    }

    private static void registerManifestPermissions(AddonContextImpl ctx, AddonDescription desc) {
        Map<String, AddonDescription.PermissionDeclaration> perms = desc.permissions();
        if (perms.isEmpty()) {
            return;
        }
        Set<String> remaining = new LinkedHashSet<>(perms.keySet());
        while (!remaining.isEmpty()) {
            List<String> ready = new ArrayList<>();
            for (String node : remaining) {
                AddonDescription.PermissionDeclaration decl = perms.get(node);
                boolean waitsForLocalParent = decl.bundles().stream()
                        .anyMatch(bundle -> !bundle.equals(node) && remaining.contains(bundle));
                if (!waitsForLocalParent) {
                    ready.add(node);
                }
            }
            if (ready.isEmpty()) {
                ready.addAll(remaining);
            }
            for (String node : ready) {
                AddonDescription.PermissionDeclaration decl = perms.get(node);
                ctx.registerBukkitPermission(node, decl.defaultValue(), decl.description(), decl.children(), decl.bundles());
                remaining.remove(node);
            }
        }
    }
}
