package com.aether.sky.addon.limits;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.player.PlayerMetaKey;
import com.aether.sky.api.spi.IslandModifierService;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LimitsAddonTest {

    @Test
    void limitsQuotaResolverCombinesConfigPermissionsAndModifiers(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configPath = tempDir.resolve("config.yml");
        LimitsConfig defaultCfg = manager.load(LimitsConfig.class, configPath).get();
        assertTrue(Files.exists(configPath));
        assertEquals(300, defaultCfg.afkIdleSeconds());
        assertTrue(defaultCfg.countStackedEntities());

        LimitsConfig limits = new LimitsConfig(
                1, 300, true, 100,
                Map.of("OBSERVER", 64, "HOPPER", 16),
                Map.of("VILLAGER", 12)
        );
        IslandModifierService modifiers = new IslandModifierService() {
            @Override
            public void registerProvider(String id, ModifierProvider provider) {}

            @Override
            public void unregisterProvider(String id) {}

            @Override
            public double resolveMultiplier(Island island, String modifierKey, double baseValue) {
                return baseValue;
            }

            @Override
            public int resolveBonus(Island island, String modifierKey) {
                if ("limit.members".equals(modifierKey)) return 4;
                if ("limit.block.observer".equals(modifierKey)) return 16;
                return 0;
            }
        };

        LimitsQuotaResolver resolver = new LimitsQuotaResolver(() -> limits, () -> modifiers);
        Island island = mock(Island.class);
        Player vip = mock(Player.class);
        PermissionAttachmentInfo pMembers = mock(PermissionAttachmentInfo.class);
        when(pMembers.getValue()).thenReturn(true);
        when(pMembers.getPermission()).thenReturn("aethersky.limit.members.12");
        PermissionAttachmentInfo pObs = mock(PermissionAttachmentInfo.class);
        when(pObs.getValue()).thenReturn(true);
        when(pObs.getPermission()).thenReturn("aethersky.limit.block.observer.96");
        when(vip.getEffectivePermissions()).thenReturn(Set.of(pMembers, pObs));

        assertEquals(16, resolver.resolveQuota(vip, island, "members", 8));
        assertEquals(112, resolver.resolveBlockLimit(island, vip, Material.OBSERVER));
        assertEquals(16, resolver.resolveBlockLimit(island, vip, Material.HOPPER));
        assertEquals(12, resolver.resolveEntityLimit(island, vip, EntityType.VILLAGER));
    }

    @Test
    void resetLimitEnforcesMaxResetsViaPlayerMeta() {
        LimitsConfig cfg = new LimitsConfig(1, 300, true, 0, Map.of(), Map.of());
        Map<NamespacedKey, Object> store = new ConcurrentHashMap<>();
        PlayerMetaContainer meta = new PlayerMetaContainer() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> Optional<T> get(PlayerMetaKey<T> key) {
                return Optional.ofNullable((T) store.get(key.key()));
            }

            @Override
            public <T> void set(PlayerMetaKey<T> key, T value) {
                if (value == null) store.remove(key.key());
                else store.put(key.key(), value);
            }

            @Override
            public void remove(PlayerMetaKey<?> key) {
                store.remove(key.key());
            }

            @Override
            public Set<NamespacedKey> keys() {
                return store.keySet();
            }
        };

        UUID ownerId = UUID.randomUUID();
        Player owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(ownerId);
        when(owner.hasPermission(com.aether.sky.api.permission.SkyPermissions.BYPASS_LIMITS)).thenReturn(false);

        Island island = mock(Island.class);
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        PlayerDataService pds = mock(PlayerDataService.class);
        when(api.players()).thenReturn(pds);
        when(pds.meta(ownerId)).thenReturn(meta);
        when(api.quotas()).thenReturn(new LimitsQuotaResolver(() -> cfg, () -> IslandModifierService.NOOP));

        LimitsListener listener = new LimitsListener(api, null, () -> cfg);

        IslandPreResetEvent firstPre = new IslandPreResetEvent(
                UUID.randomUUID(), island, owner, "default", null, false, Map.of(), false);
        listener.onPreReset(firstPre);
        assertFalse(firstPre.isCancelled());

        listener.onPostReset(new IslandPostResetEvent(UUID.randomUUID(), island, ownerId, Map.of(), false));
        assertEquals(1, meta.getOrDefault(LimitsFlags.RESET_COUNT, 0));

        IslandPreResetEvent secondPre = new IslandPreResetEvent(
                UUID.randomUUID(), island, owner, "default", null, false, Map.of(), false);
        listener.onPreReset(secondPre);
        assertTrue(secondPre.isCancelled());
        assertEquals(SkyErrorCodes.MAX_RESETS_EXCEEDED, secondPre.errorCode());
        assertEquals(LimitsListener.SOURCE_ID, secondPre.deniedBySource());
    }
}
