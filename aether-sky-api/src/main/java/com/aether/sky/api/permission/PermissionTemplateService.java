package com.aether.sky.api.permission;

import com.aether.sky.api.island.Island;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Service managing server-defined and player-created permission/setting templates with both
 * live-linked and one-shot snapshot application semantics.
 */
public interface PermissionTemplateService {

    Optional<PermissionTemplate> getTemplate(UUID templateId);

    Optional<PermissionTemplate> findTemplate(String keyOrName, @Nullable UUID ownerHint);

    Collection<PermissionTemplate> listTemplates(TemplateScope scope);

    Collection<PermissionTemplate> listPresets();

    Collection<PermissionTemplate> listOwnerTemplates(UUID ownerId);

    CompletableFuture<PermissionTemplate> createTemplate(
            String key,
            String displayName,
            TemplateScope scope,
            TemplateSource source,
            @Nullable UUID ownerId,
            Map<NamespacedKey, TriState> entries
    );

    CompletableFuture<PermissionTemplate> updateTemplate(UUID templateId, Map<NamespacedKey, TriState> entries);

    default CompletableFuture<PermissionTemplate> renameTemplate(UUID templateId, String newKey, String newDisplayName) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Template rename not supported."));
    }

    CompletableFuture<Void> deleteTemplate(UUID templateId);

    CompletableFuture<Void> applyToRole(Island island, UUID roleId, UUID templateId, TemplateBindingMode mode);

    CompletableFuture<Void> applyToMember(Island island, UUID memberId, UUID templateId, TemplateBindingMode mode);

    CompletableFuture<Void> applyToGuest(Island island, UUID templateId, TemplateBindingMode mode);

    CompletableFuture<Void> applyToSettings(Island island, UUID templateId, TemplateBindingMode mode);

    CompletableFuture<Integer> reloadPresets();

    default Set<UUID> linkedIslands(UUID templateId) {
        return Set.of();
    }
}
