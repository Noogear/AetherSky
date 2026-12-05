package com.aether.sky.addon.bank.proxy;

import com.aether.sky.addon.bank.BankConfig;
import com.aether.sky.addon.bank.IslandBankServiceImpl;
import com.aether.sky.api.AetherSkyProvider;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;

import java.util.Comparator;
import java.util.Locale;
import java.util.function.Supplier;

/** Loads the typed adapter only after verifying the runtime Vault interface. */
public final class VaultProxyHost implements Listener, AutoCloseable {
    private static final String VAULT = "net.milkbowl.vault.economy.Economy";

    interface Binding {
        void bind(Object delegate, boolean active, boolean providerThreadSafe);
        void debug(boolean enabled);
        String status();
    }

    private static final class Link {
        static Binding create(AetherSkyProvider api, IslandBankServiceImpl bank, Supplier<BankConfig> config,
                              CallerPolicyResolver policy, TargetIslandResolver islands, GlobalWalletCalls calls) {
            return new DirectVaultEconomyProxy(api, bank, config, policy, new SmartEconomyRouter(api, bank, islands), calls);
        }
    }

    private final AetherSkyProvider api;
    private final IslandBankServiceImpl bank;
    private final Supplier<BankConfig> config;
    private final CallerPolicyResolver policy;
    private final TargetIslandResolver islands;
    private final GlobalWalletCalls calls;
    private volatile Binding binding;
    private Class<?> service;
    private volatile boolean registered;
    private boolean closed;
    private Boolean debug;

    public VaultProxyHost(AetherSkyProvider api, IslandBankServiceImpl bank, Supplier<BankConfig> config,
                          CallerPolicyResolver policy, TargetIslandResolver islands) {
        this.api = api;
        this.bank = bank;
        this.config = config;
        this.policy = policy;
        this.islands = islands;
        this.calls = new GlobalWalletCalls(api.plugin());
    }

    public boolean isRegistered() { return registered; }

    public synchronized void debug(boolean value) {
        debug = value;
        if (binding != null) binding.debug(value);
    }

    public String status() {
        Binding current = binding;
        return current == null ? "inactive" : current.status();
    }

    @EventHandler public void onRegister(ServiceRegisterEvent event) { changed(event.getProvider()); }
    @EventHandler public void onUnregister(ServiceUnregisterEvent event) { changed(event.getProvider()); }

    private void changed(RegisteredServiceProvider<?> provider) {
        if (VAULT.equals(provider.getService().getName()) && provider.getProvider() != binding) refresh();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public synchronized void refresh() {
        if (closed || Bukkit.getServer() == null) return;
        try {
            Class<?> vault = Class.forName(VAULT, false, VaultProxyHost.class.getClassLoader());
            if (service != null && service != vault) {
                unregister();
                binding.bind(null, false, false);
                binding = null;
            }
            service = vault;
            var manager = Bukkit.getServicesManager();
            var provider = manager.getRegistrations(vault).stream().filter(entry -> entry.getProvider() != binding)
                    .max(Comparator.comparing(RegisteredServiceProvider::getPriority)).orElse(null);
            var settings = config.get().proxy();
            boolean active = provider != null && config.get().enabled() && settings.enabled()
                    && (!settings.followCoreVaultToggle() || api.economy().isVaultHookEnabled());
            if (!active) {
                if (binding != null) bind(provider, false);
                unregister();
                return;
            }
            if (binding == null) {
                binding = Link.create(api, bank, config, policy, islands, calls);
                if (debug != null) binding.debug(debug);
            }
            bind(provider, true);
            if (!registered) {
                registered = true;
                manager.register((Class) vault, binding, api.plugin(), ServicePriority.Highest);
            }
        } catch (ClassNotFoundException ignored) {
            // Vault is optional.
        } catch (LinkageError | RuntimeException ex) {
            if (binding != null) binding.bind(null, false, false);
            unregister();
            api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not bind direct Vault adapter", ex);
        }
    }

    private void bind(RegisteredServiceProvider<?> provider, boolean active) {
        boolean trusted = provider != null && config.get().proxy().threadSafeProviders()
                .contains(provider.getPlugin().getName().toLowerCase(Locale.ROOT));
        binding.bind(provider == null ? null : provider.getProvider(), active, trusted);
    }

    private void unregister() {
        if (!registered) return;
        registered = false;
        if (Bukkit.getServer() != null && service != null) Bukkit.getServicesManager().unregister(service, binding);
    }

    @Override public synchronized void close() {
        closed = true;
        unregister();
        if (binding != null) binding.bind(null, false, false);
        calls.close();
    }
}
