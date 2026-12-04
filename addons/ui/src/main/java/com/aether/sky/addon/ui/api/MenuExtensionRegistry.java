package com.aether.sky.addon.ui.api;

/**
 * Un-relocated menu extension registry exposed by {@code AS-UI} in {@link com.aether.extension.ServiceRegistry}.
 */
public interface MenuExtensionRegistry {

    /**
     * Registers a {@link PanelButton} targeting {@code targetMenuId} (e.g. {@code "main"}).
     * Returned handle cleanly removes only that button on close/unload.
     */
    AutoCloseable registerButton(String targetMenuId, PanelButton button);

    /**
     * Unregisters all buttons belonging to {@code ownerAddonId}.
     */
    int unregisterOwner(String ownerAddonId);
}
