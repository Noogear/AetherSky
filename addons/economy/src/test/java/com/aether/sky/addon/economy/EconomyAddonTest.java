package com.aether.sky.addon.economy;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.event.IslandPreRadiusChangeEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandPreVoidRescueEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SkyErrorCodes;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class EconomyAddonTest {

    @Test
    void configLoadsDefaultsAndVaultServiceFormatsWithoutVault(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configPath = tempDir.resolve("config.yml");
        EconomyConfig cfg = manager.load(EconomyConfig.class, configPath).get();

        assertTrue(Files.exists(configPath));
        assertTrue(cfg.enabled());
        assertEquals(0.0, cfg.createIslandCost());
        assertEquals(0.0, cfg.voidRescueCost());
        assertEquals("aethersky.economy.bypass", cfg.effectiveBypassPermission());

        VaultEconomyService svc = new VaultEconomyService(new VaultEconomyBridge(), () -> cfg);
        assertFalse(svc.isAvailable());
        assertEquals("$1,250.5", svc.format(1250.5));
    }

    @Test
    void listenerChargesRefundsAndEnforcesVoidRescueCost() {
        AtomicReference<Double> balance = new AtomicReference<>(150.0);
        EconomyService eco = new EconomyService() {
            @Override public boolean isAvailable() { return true; }
            @Override public double balance(UUID playerId) { return balance.get(); }
            @Override public boolean has(UUID playerId, double amount) { return balance.get() >= amount; }
            @Override public boolean withdraw(UUID playerId, double amount) {
                if (balance.get() < amount) return false;
                balance.set(balance.get() - amount);
                return true;
            }
            @Override public boolean deposit(UUID playerId, double amount) {
                balance.set(balance.get() + amount);
                return true;
            }
            @Override public String format(double amount) { return "$" + amount; }
        };

        EconomyConfig cfg = new EconomyConfig(
                true, EconomyConfig.ChargeTarget.ACTOR,
                25.0, 50.0, 10.0, 30.0, 40.0,
                "aethersky.economy.bypass", "$", "#,##0.##"
        );
        EconomyBridgeListener listener = new EconomyBridgeListener(() -> cfg, () -> eco, null);

        UUID owner = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        GameModeAddon gm = mock(GameModeAddon.class);
        Island island = mock(Island.class);
        IslandGeometry geom = mock(IslandGeometry.class);
        when(island.owner()).thenReturn(owner);
        when(island.geometry()).thenReturn(geom);

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(actor);
        when(player.hasPermission("aethersky.economy.bypass")).thenReturn(false);

        Server server = mock(Server.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(() -> Bukkit.getPlayer(actor)).thenReturn(player);
            bukkit.when(() -> Bukkit.getPlayer(owner)).thenReturn(null);

            // 1. Create charges base + bundle cost
            IslandPreCreateEvent preCreate = new IslandPreCreateEvent(
                    UUID.randomUUID(), owner, gm, "sky", null, false, Map.of(), false);
            preCreate.putAttribute(IslandLifecycleService.ATTR_BUNDLE_COST, 25.0);
            listener.onPreCreate(preCreate);
            assertFalse(preCreate.isCancelled());
            assertEquals(100.0, balance.get(), 0.001);

            // 2. Rollback refunds receipt
            listener.onOperationFailed(new IslandOperationFailedEvent(
                    preCreate.operationId(),
                    IslandOperationFailedEvent.OperationType.CREATE,
                    null,
                    owner,
                    SkyErrorCodes.INTERNAL_ERROR,
                    new RuntimeException("db"),
                    preCreate.attributes(),
                    false));
            assertEquals(150.0, balance.get(), 0.001);

            // 3. Radius expand delta * perBlock
            IslandPreRadiusChangeEvent expand = new IslandPreRadiusChangeEvent(UUID.randomUUID(), island, 16, 20, actor, false);
            listener.onPreRadiusChange(expand);
            assertFalse(expand.isCancelled());
            assertEquals(110.0, balance.get(), 0.001);

            // 4. Named home + Void Rescue
            listener.onPreHomeSet(new IslandPreHomeSetEvent(
                    UUID.randomUUID(), island, "shop", new IslandPoint("sky", 10, 65, 10, 0f, 0f), actor, false));
            assertEquals(80.0, balance.get(), 0.001);

            Location loc = new Location(mock(World.class), 0, -70, 0);
            IslandPreVoidRescueEvent rescueOk = new IslandPreVoidRescueEvent(UUID.randomUUID(), island, player, loc, false);
            listener.onPreVoidRescue(rescueOk);
            assertFalse(rescueOk.isCancelled());
            assertEquals(40.0, balance.get(), 0.001);

            // 5. Insufficient funds on reset (cost = 50 + 20 bundle = 70 > 40)
            IslandPreResetEvent resetFail = new IslandPreResetEvent(
                    UUID.randomUUID(), island, player, "bundle", null, false, Map.of(), false);
            resetFail.putAttribute(IslandLifecycleService.ATTR_BUNDLE_COST, 20.0);
            listener.onPreReset(resetFail);
            assertTrue(resetFail.isCancelled());
            assertEquals(SkyErrorCodes.INSUFFICIENT_FUNDS, resetFail.errorCode());
            assertEquals(EconomyBridgeListener.SOURCE_ID, resetFail.deniedBySource());
            assertEquals(Map.of("detail", "$70.0", "cost", "$70.0"), resetFail.errorParams());
            assertEquals(40.0, balance.get(), 0.001);

            // 6. adminBypass=true on radius change & home set must never charge or cancel (even when balance is insufficient)
            balance.set(0.0);
            IslandPreRadiusChangeEvent adminRadius = new IslandPreRadiusChangeEvent(
                    UUID.randomUUID(), island, 16, 40, null, true, false);
            listener.onPreRadiusChange(adminRadius);
            assertFalse(adminRadius.isCancelled());
            assertEquals(0.0, balance.get(), 0.001);

            IslandPreHomeSetEvent adminHome = new IslandPreHomeSetEvent(
                    UUID.randomUUID(), island, "vip_spot", new IslandPoint("sky", 10, 65, 10, 0f, 0f), null, true, false);
            listener.onPreHomeSet(adminHome);
            assertFalse(adminHome.isCancelled());
            assertEquals(0.0, balance.get(), 0.001);
        }
    }
}
