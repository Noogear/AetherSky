package com.aether.sky.addon.bank;

import com.aether.sky.addon.bank.proxy.CallerPolicyResolver;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.economy.MoneyMath;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public final class BankConfig {
    public enum SubCentPolicy { PASS_THROUGH, ROUND_UP_MIN_CENT, REJECT }
    public enum AsyncMarshalMode { AUTO, ROUTED_WRITES, ECOSYSTEM_ASYNC_ONLY, OFF }
    public enum AmbiguousFallback { FALLBACK_PERSONAL, MOST_RECENT_VISITED }

    public record ProxySettings(boolean enabled, boolean followCoreVaultToggle, boolean exposeVaultBankApi,
                                boolean debugCallerTrace, boolean preventPersonalOverdraft, String defaultGameMode, SubCentPolicy subCentPolicy,
                                AsyncMarshalMode asyncMarshalMode, boolean marshalUnroutedAsyncWrites,
                                long syncMarshalTimeoutMs, Set<String> threadSafeProviders,
                                boolean allowCoopRouting, boolean preferExplicitPrimary, boolean preferOwnerOverMember,
                                AmbiguousFallback ambiguousFallback, boolean shopLocationContextHooks,
                                CallerPolicyResolver.Policy income, CallerPolicyResolver.Policy expense) {}

    private static final Set<String> DEFAULT_THREAD_SAFE = Set.of(
            "xconomy", "coinsengine", "ecobits", "ultraeconomy", "theneweconomy", "playerpoints");

    private final YamlConfiguration yaml;
    private final boolean enabled;
    private final long capacity;
    private final long minimum;
    private final long coalesceMillis;
    private final long coalesceAmount;
    private final long stalePendingMillis;
    private final ProxySettings proxy;

    BankConfig(YamlConfiguration yaml) {
        this.yaml = yaml;
        this.enabled = yaml.getBoolean("bank.enabled", true);
        long cap = money("bank.default-capacity", 10_000_000);
        this.capacity = cap == 0 ? Long.MAX_VALUE : cap;
        this.minimum = Math.max(1, money("bank.min-transaction", 0.01));
        this.coalesceMillis = yaml.getBoolean("bank.ledger-coalescing.enabled", true)
                ? 1000L * Math.clamp(yaml.getInt("bank.ledger-coalescing.window-seconds", 5), 1, 300) : 0;
        this.coalesceAmount = money("bank.ledger-coalescing.max-coalesce-amount", 10_000);
        this.stalePendingMillis = TimeUnit.MINUTES.toMillis(Math.max(1, yaml.getInt("bank.stale-pending-minutes", 10)));
        String key = "vault-proxy.";
        String marshal = key + "async-wallet-marshalling.";
        String islands = key + "multi-island.";
        Set<String> trusted = yaml.contains(marshal + "thread-safe-providers")
                ? yaml.getStringList(marshal + "thread-safe-providers").stream()
                    .map(name -> name.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet())
                : DEFAULT_THREAD_SAFE;
        this.proxy = new ProxySettings(
                yaml.getBoolean(key + "enabled", true), yaml.getBoolean(key + "follow-core-vault-toggle", true),
                yaml.getBoolean(key + "expose-vault-bank-api", true), yaml.getBoolean(key + "debug-caller-trace"),
                yaml.getBoolean(key + "expense.prevent-personal-overdraft", true), yaml.getString(key + "default-gamemode", ""),
                readEnum(key + "sub-cent-policy", SubCentPolicy.PASS_THROUGH),
                readEnum(marshal + "mode", AsyncMarshalMode.AUTO),
                yaml.getBoolean(marshal + "marshal-unrouted-async-writes"),
                Math.clamp(yaml.getLong(marshal + "sync-timeout-ms", 2500), 1, 60_000), trusted,
                yaml.getBoolean(islands + "allow-coop-routing"), yaml.getBoolean(islands + "prefer-explicit-primary", true),
                yaml.getBoolean(islands + "prefer-owner-over-member", true),
                readEnum(islands + "ambiguous-fallback", AmbiguousFallback.FALLBACK_PERSONAL),
                yaml.getBoolean(islands + "shop-location-context-hooks", true),
                CallerPolicyResolver.compile(yaml.getConfigurationSection(key + "income"), true),
                CallerPolicyResolver.compile(yaml.getConfigurationSection(key + "expense"), false));
    }

    private <E extends Enum<E>> E readEnum(String key, E fallback) {
        String value = yaml.getString(key, fallback.name());
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid " + key + ": " + value, ex);
        }
    }

    public static BankConfig load(AddonContext context) throws IOException {
        var file = context.dataFolder().resolve("config.yml");
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            try (var input = context.resources().open("config.yml")) {
                if (input == null) throw new IOException("Missing AS-Bank config.yml");
                Files.copy(input, file);
            }
        }
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (org.bukkit.configuration.InvalidConfigurationException ex) {
            throw new IOException("Invalid AS-Bank configuration", ex);
        }
        return new BankConfig(yaml);
    }

    YamlConfiguration yaml() { return yaml; }
    public boolean enabled() { return enabled; }
    public long capacity() { return capacity; }
    public long minimum() { return minimum; }
    public long coalesceMillis() { return coalesceMillis; }
    public long coalesceAmount() { return coalesceAmount; }
    public long stalePendingMillis() { return stalePendingMillis; }
    public ProxySettings proxy() { return proxy; }

    public long money(String path, double fallback) {
        double value = yaml.getDouble(path, fallback);
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("Invalid amount at " + path);
        return MoneyMath.toScaled(value);
    }
}
