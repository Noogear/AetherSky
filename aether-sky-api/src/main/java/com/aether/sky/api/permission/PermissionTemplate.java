package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;

/**
 * Reusable permission or setting preset template.
 */
public interface PermissionTemplate {

    UUID id();

    String key();

    String displayName();

    TemplateScope scope();

    TemplateSource source();

    @Nullable UUID ownerId();

    Map<NamespacedKey, TriState> entries();
}
