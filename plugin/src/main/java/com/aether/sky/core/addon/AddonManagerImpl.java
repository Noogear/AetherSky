package com.aether.sky.core.addon;

import com.aether.config.annotation.Default;
import com.aether.config.core.ConfigManager;
import com.aether.config.bind.NamingStrategy;
import com.aether.config.bind.UnknownKeyPolicy;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.interpolate.InterpolationMode;
import com.aether.config.view.ConfigSection;
import com.aether.extension.AddonManifest;
import com.aether.extension.DagAddonClassLoader;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.AddonState;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Discovers, topologically sorts, loads, enables, and cleanly tears down JAR addons and external Paper plugin addons.
 */
public final class AddonManagerImpl implements AddonManager {

    private record AddonYml(
            String id,
            @Default("") String name,
            @Default("1.0.0") String version,
            String apiVersion,
            String main,
            List<String> depend,
            List<String> softDepend,
            List<String> authors
    ) {
    }

    public static final String HOST_API_VERSION = "1.0";

    private record LoadedEntry(
            AddonDescription description,
            AetherAddon instance,
            AddonContextImpl context,
            @Nullable DagAddonClassLoader classLoader,
            ClassLoader exportClassLoader
    ) {
    }

    private final Plugin hostPlugin;
    private final Path addonsDir;
    private final ConfigManager baseConfigManager;
    private final ConfigManager manifestConfigManager;
    private final AetherSkyProvider api;
    private final ComponentLogger logger;
    private final java.util.function.BooleanSupplier logConfigDiagnostics;

    private final Map<String, LoadedEntry> addons = new LinkedHashMap<>();
    private final Map<String, GameModeAddon> gameModes = new ConcurrentHashMap<>();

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
    }

    public void discoverAndLoadAll() {
        try {
            Files.createDirectories(addonsDir);
        } catch (IOException ex) {
            logger.error("Failed to create addons directory: {}", addonsDir, ex);
            return;
        }

        Map<AddonDescription, Path> discovered = new LinkedHashMap<>();
        try (Stream<Path> stream = Files.list(addonsDir)) {
            List<Path> jars = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .toList();
            for (Path jar : jars) {
                AddonDescription desc = readDescription(jar);
                if (desc != null) {
                    discovered.put(desc, jar);
                }
            }
        } catch (IOException ex) {
            logger.error("Failed to scan addons directory {}", addonsDir, ex);
            return;
        }

        if (discovered.isEmpty()) {
            return;
        }

        AddonTopologicalSorter.SortResult sort = AddonTopologicalSorter.sort(discovered.keySet(), addons.keySet());
        sort.rejectedWithReason().forEach((id, reason) ->
                logger.error("Rejected addon '{}': {}", id, reason));

        Map<String, Path> pathById = new LinkedHashMap<>();
        discovered.forEach((desc, path) -> pathById.put(desc.id(), path));

        for (AddonDescription desc : sort.ordered()) {
            Path jar = pathById.get(desc.id());
            loadSingleJar(desc, jar);
        }
    }

    private void loadSingleJar(AddonDescription desc, Path jar) {
        DagAddonClassLoader loader = null;
        AddonContextImpl ctx = null;
        try {
            AddonManifest manifest = new AddonManifest(
                    desc.id(), desc.name(), desc.version(), desc.apiVersion(),
                    desc.mainClass(), desc.depend(), desc.softDepend(), desc.authors()
            );
            if (!manifest.isApiCompatible(HOST_API_VERSION)) {
                throw new IllegalStateException(
                        "Addon '" + desc.id() + "' requires API version " + desc.apiVersion()
                                + " (host provides " + HOST_API_VERSION + ")");
            }
            List<ClassLoader> depLoaders = resolveDependencyLoaders(desc);
            loader = AddonClassLoader.create(desc.id(), jar, hostPlugin.getClass().getClassLoader(), depLoaders);
            Class<?> mainCls = Class.forName(desc.mainClass(), true, loader);
            if (!AetherAddon.class.isAssignableFrom(mainCls)) {
                throw new IllegalStateException("Main class " + desc.mainClass() + " must extend AetherAddon");
            }
            AetherAddon instance = (AetherAddon) mainCls.getDeclaredConstructor().newInstance();
            Path dataDir = addonsDir.resolve(desc.id());
            Files.createDirectories(dataDir);

            ctx = new AddonContextImpl(
                    hostPlugin,
                    desc,
                    dataDir,
                    baseConfigManager.fork().build(),
                    loader::openLocalResource,
                    api,
                    ComponentLogger.logger("AetherSky/" + desc.name()),
                    logConfigDiagnostics
            );
            instance.attachContext(ctx);
            instance.onLoad(ctx);
            instance.setState(AddonState.LOADED);
            addons.put(desc.id(), new LoadedEntry(desc, instance, ctx, loader, loader));
            if (instance instanceof GameModeAddon gm) {
                gameModes.put(gm.gameModeId(), gm);
            }
            logger.info("Loaded addon {} v{}", desc.name(), desc.version());
        } catch (Throwable ex) {
            logger.error("Failed to load addon '{}' from {}", desc.id(), jar.getFileName(), ex);
            if (ctx != null) {
                ctx.cleanup();
            }
            if (loader != null) {
                try {
                    loader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private List<ClassLoader> resolveDependencyLoaders(AddonDescription desc) {
        List<ClassLoader> depLoaders = new ArrayList<>();
        for (String depId : desc.depend()) {
            LoadedEntry dep = addons.get(depId);
            if (dep != null && !depLoaders.contains(dep.exportClassLoader())) {
                depLoaders.add(dep.exportClassLoader());
            }
        }
        for (String softId : desc.softDepend()) {
            LoadedEntry dep = addons.get(softId);
            if (dep != null && !depLoaders.contains(dep.exportClassLoader())) {
                depLoaders.add(dep.exportClassLoader());
            }
        }
        return depLoaders;
    }

    public void enableAll() {
        var descriptions = addons.values().stream().map(LoadedEntry::description).toList();
        var sorted = AddonTopologicalSorter.sort(descriptions, java.util.Set.of(), java.util.Comparator.comparing(
                description -> !(addons.get(description.id()).instance() instanceof GameModeAddon)));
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
        if (removed.instance() instanceof GameModeAddon gm) {
            gameModes.remove(gm.gameModeId(), gm);
        }
        try {
            removed.instance().onDisable();
        } catch (Throwable ignored) {
        }
        removed.instance().setState(AddonState.FAILED);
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
            try {
                entry.instance().onDisable();
                entry.instance().setState(AddonState.DISABLED);
            } catch (Throwable ex) {
                logger.warn("Error disabling addon '{}'", entry.description().id(), ex);
            }
            entry.context().cleanup();
            if (entry.classLoader() != null) {
                try {
                    entry.classLoader().close();
                } catch (IOException ignored) {
                }
            }
        }
        addons.clear();
        gameModes.clear();
    }

    @Override
    public void registerExternal(Plugin ownerPlugin, AddonDescription description, AetherAddon addon) {
        if (addons.containsKey(description.id())) {
            throw new IllegalArgumentException("Addon already registered: " + description.id());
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
        addon.attachContext(ctx);
        addon.onLoad(ctx);
        addon.setState(AddonState.LOADED);
        LoadedEntry entry = new LoadedEntry(description, addon, ctx, null, ownerPlugin.getClass().getClassLoader());
        addons.put(description.id(), entry);
        // Attach late-registered external plugin classloader to any JAR addon declaring it in softDepend
        for (LoadedEntry existing : addons.values()) {
            if (existing.classLoader() != null && existing.description().softDepend().contains(description.id())) {
                existing.classLoader().addDependencyLoader(entry.exportClassLoader());
            }
        }
        if (addon instanceof GameModeAddon gm) {
            gameModes.put(gm.gameModeId(), gm);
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
    public Optional<GameModeAddon> getGameMode(String gameModeId) {
        return Optional.ofNullable(gameModes.get(gameModeId));
    }

    @Override
    public Collection<GameModeAddon> gameModes() {
        return Collections.unmodifiableCollection(gameModes.values());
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
                        yml.authors()
                );
            }
        } catch (Exception ex) {
            logger.error("Failed to read addon.yml from {}", jarPath.getFileName(), ex);
            return null;
        }
    }
}
