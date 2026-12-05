package com.aether.sky.addon.bank.proxy;

import example.shop.ShopStub;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class CallerPolicyResolverTest {
    @Test void discardsInfrastructureEvenWhenPaperReportsAnOwningPlugin() {
        var proxy = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Runnable.class}, (self, method, args) -> null);
        var vault = mock(JavaPlugin.class);
        var unlocked = mock(JavaPlugin.class);
        var core = mock(JavaPlugin.class);
        var shop = mock(JavaPlugin.class);
        when(vault.getName()).thenReturn("Vault");
        when(unlocked.getName()).thenReturn("VaultUnlocked");
        when(core.getName()).thenReturn("AetherSky");
        when(shop.getName()).thenReturn("ShopGUIPlus");
        try (var paper = mockStatic(JavaPlugin.class)) {
            paper.when(() -> JavaPlugin.getProvidingPlugin(proxy.getClass())).thenReturn(vault);
            paper.when(() -> JavaPlugin.getProvidingPlugin(ShopStub.VaultFrame.class)).thenReturn(unlocked);
            paper.when(() -> JavaPlugin.getProvidingPlugin(ShopStub.CoreFrame.class)).thenReturn(core);
            paper.when(() -> JavaPlugin.getProvidingPlugin(ShopStub.class)).thenReturn(shop);
            assertEquals("", CallerPolicyResolver.resolveOwner(proxy.getClass()));
            assertEquals("", CallerPolicyResolver.resolveOwner(ShopStub.VaultFrame.class));
            assertEquals("", CallerPolicyResolver.resolveOwner(ShopStub.CoreFrame.class));
            assertEquals("ShopGUIPlus", CallerPolicyResolver.resolveOwner(ShopStub.class));
            assertEquals("shopguiplus", CallerPolicyResolver.normalize(CallerPolicyResolver.resolveOwner(ShopStub.class)));
            paper.verify(() -> JavaPlugin.getProvidingPlugin(proxy.getClass()), never());
        }
    }
}
