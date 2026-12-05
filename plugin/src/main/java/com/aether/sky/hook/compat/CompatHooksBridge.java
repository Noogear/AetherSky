package com.aether.sky.hook.compat;

import com.aether.config.paper.MessageBundle;
import com.aether.text.placeholder.ExternalPlaceholderBackend;
import com.aether.hook.placeholder.ModularPlaceholderBridge;
import com.aether.protection.CustomBlockProtectionBridge;
import com.aether.protection.ProtectionAction;
import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.platform.PlaceholderRegistryImpl;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Isolated entry bridge for optional compatibility hooks backed by {@code aether-hook}
 * and {@code aether-protection}. Supports clean runtime reconfiguration on reload.
 */
public final class CompatHooksBridge {

    private static volatile @Nullable AutoCloseable placeholderHandle;
    private static volatile @Nullable AutoCloseable customBlockHandle;
    private static volatile @Nullable Plugin attachedPlugin;
    private static volatile @Nullable MessageBundle attachedMessages;

    private static final com.aether.hook.economy.VaultEconomyBridge VAULT = new com.aether.hook.economy.VaultEconomyBridge();
    private static @Nullable AutoCloseable vaultHandle;

    public static com.aether.hook.economy.VaultEconomyBridge vault() {
        return VAULT;
    }

    public static synchronized void reconcileVault(Plugin plugin, CoreConfig.HooksSection hooks) {
        if (hooks.vaultEconomyEnabled() && vaultHandle == null) {
            vaultHandle = VAULT.bindDynamic(plugin, provider -> provider.getClass().getName()
                    .equals(com.aether.hook.economy.VaultEconomyBridge.DIRECT_PROXY_CLASS), plugin.getSLF4JLogger());
        } else if (!hooks.vaultEconomyEnabled() && vaultHandle != null) {
            closeQuietly(vaultHandle);
            vaultHandle = null;
        }
    }

    private CompatHooksBridge() {
    }

    public static synchronized void reconcile(
            Plugin plugin,
            PlaceholderRegistryImpl placeholders,
            MessageBundle messages,
            @Nullable CoreConfig.HooksSection hooksConfig
    ) {
        CoreConfig.HooksSection hooks = hooksConfig != null ? hooksConfig : CoreConfig.HooksSection.DEFAULTS;
        reconcileVault(plugin, hooks);
        attachedPlugin = plugin;
        attachedMessages = messages;

        if (hooks.parseExternalPlaceholders()) {
            ExternalPlaceholderBackend backend = ModularPlaceholderBridge.attachExternalEngine(plugin);
            messages.setExternalPlaceholderBackend(backend);
        } else {
            messages.setExternalPlaceholderBackend(null);
            ModularPlaceholderBridge.detachExternalEngine(plugin);
        }

        placeholders.bridge().setOutboundCacheTtlMs(hooks.placeholderCacheTtlMs());

        if (hooks.placeholderApiEnabled()) {
            if (placeholderHandle == null) {
                try {
                    placeholderHandle = placeholders.bridge().attachToPlugin(plugin);
                } catch (Throwable ex) {
                    plugin.getComponentLogger().warn("PlaceholderAPI bridge attach failed: {}", String.valueOf(ex.getMessage()));
                }
            }
        } else {
            closePlaceholderHandle();
        }

        if (hooks.customItemProtectionEnabled()) {
            if (customBlockHandle == null) {
                try {
                    customBlockHandle = CustomBlockProtectionBridge.install(plugin, (player, loc, action, kind) -> {
                        if (!AetherSkyAPI.isAvailable()) {
                            return true;
                        }
                        if (!AetherSkyAPI.worlds().isIslandWorld(loc.getWorld().getName())
                                || AetherSkyAPI.get().isBypassing(player)) {
                            return true;
                        }
                        IslandPermission perm = mapPermission(action, kind);
                        Optional<Island> island = AetherSkyAPI.spatial().getIslandAt(loc);
                        return island.isPresent() && island.get().permissions().hasPermission(player.getUniqueId(), perm);
                    });
                } catch (Throwable ex) {
                    plugin.getComponentLogger().warn("Custom block protection bridge failed: {}", ex.getMessage());
                }
            }
        } else {
            closeCustomBlockHandle();
        }
    }

    private static IslandPermission mapPermission(
            ProtectionAction action,
            CustomBlockProtectionBridge.TargetKind kind
    ) {
        return switch (action) {
            case BREAK -> BuiltInPermissions.BLOCK_BREAK;
            case PLACE -> BuiltInPermissions.BLOCK_PLACE;
            case OPEN_CONTAINER -> BuiltInPermissions.CONTAINER_OPEN;
            case INTERACT -> kind == CustomBlockProtectionBridge.TargetKind.FURNITURE
                    ? BuiltInPermissions.INTERACT_ENTITY
                    : BuiltInPermissions.INTERACT_BLOCK;
        };
    }

    public static synchronized void unregisterAll() {
        closeQuietly(vaultHandle);
        vaultHandle = null;
        closePlaceholderHandle();
        closeCustomBlockHandle();
        MessageBundle msgs = attachedMessages;
        attachedMessages = null;
        if (msgs != null) {
            msgs.setExternalPlaceholderBackend(null);
        }
        Plugin plugin = attachedPlugin;
        attachedPlugin = null;
        if (plugin != null) {
            ModularPlaceholderBridge.detachExternalEngine(plugin);
        }
    }

    private static void closePlaceholderHandle() {
        AutoCloseable handle = placeholderHandle;
        placeholderHandle = null;
        closeQuietly(handle);
    }

    private static void closeCustomBlockHandle() {
        AutoCloseable handle = customBlockHandle;
        customBlockHandle = null;
        closeQuietly(handle);
    }

    private static void closeQuietly(@Nullable AutoCloseable handle) {
        if (handle != null) {
            try {
                handle.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
