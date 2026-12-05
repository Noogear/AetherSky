package com.aether.sky.addon.bank.proxy;

import com.aether.sky.addon.bank.BankConfig;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class CallerPolicyResolver {
    public enum Scope { CURRENT_ISLAND_ONLY, OWN_ISLAND_ALWAYS, CURRENT_OR_OFFLINE_OWN }
    public enum PaymentMode { BANK_ONLY, BANK_FIRST_THEN_PERSONAL, PERSONAL_FIRST_THEN_BANK }

    public record Policy(boolean active, boolean blacklist, Set<String> names, Rule defaults, Map<String, Rule> overrides) {
        Rule match(String caller) {
            return active && !caller.isEmpty() && blacklist != names.contains(caller)
                    ? overrides.getOrDefault(caller, defaults) : null;
        }
    }

    public record Rule(Scope scope, PaymentMode payment, double share, boolean respectMode,
                       boolean requireSpend, boolean rejectOverflow, boolean preventOverdraft) {}

    public record Match(String key, String displayName, @Nullable Rule rule) {}
    private record Policies(long version, Policy income, Policy expense) {}
    private record Compiled(long version, Match income, Match expense) {}

    private static final Set<String> IGNORED_PLUGINS = Set.of("vault", "vaultunlocked", "aethersky");
    private static final String[] IGNORED_PREFIXES = {"java.", "javax.", "jdk.", "sun.", "org.bukkit.",
            "io.papermc.", "com.destroystokyo.paper.", "net.minecraft.", "net.milkbowl.vault.", "net.milkbowl.vault2.",
            "com.aether.sky.", "com.aether.hook."};
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(StackWalker.Option.RETAIN_CLASS_REFERENCE), 16);
    private static final ClassValue<String> OWNER = new ClassValue<>() {
        @Override protected String computeValue(Class<?> type) { return resolveOwner(type); }
    };

    private static final class CallerSlot {
        final String key;
        final String displayName;
        volatile Compiled cached;

        CallerSlot(String displayName) {
            this.key = normalize(displayName);
            this.displayName = displayName;
        }

        Match match(Policies policies, boolean income) {
            Compiled value = cached;
            if (value == null || value.version() != policies.version()) {
                value = new Compiled(policies.version(), new Match(key, displayName, policies.income().match(key)),
                        new Match(key, displayName, policies.expense().match(key)));
                cached = value;
            }
            return income ? value.income() : value.expense();
        }
    }

    private final ClassValue<CallerSlot> slots = new ClassValue<>() {
        @Override protected CallerSlot computeValue(Class<?> type) { return new CallerSlot(OWNER.get(type)); }
    };

    static String resolveOwner(Class<?> type) {
        if (java.lang.reflect.Proxy.isProxyClass(type)) return "";
        String name = type.getName();
        if (name.contains(".hook.economy.VaultEconomyBridge")) return "";
        for (String prefix : IGNORED_PREFIXES) {
            if (name.startsWith(prefix)) return "";
        }
        try {
            JavaPlugin owner = JavaPlugin.getProvidingPlugin(type);
            if (owner == null) return "";
            String plugin = owner.getName();
            return IGNORED_PLUGINS.contains(normalize(plugin)) ? "" : plugin;
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            return "";
        }
    }

    private volatile Policies policies;

    public CallerPolicyResolver(BankConfig config) { reload(config); }

    public synchronized void reload(BankConfig config) {
        long version = policies == null ? 1 : policies.version() + 1;
        policies = new Policies(version, config.proxy().income(), config.proxy().expense());
    }

    public boolean hasActiveRules(boolean income) {
        var current = policies;
        return (income ? current.income() : current.expense()).active();
    }

    public Match resolveCaller(boolean income) {
        var current = policies;
        return WALKER.walk(frames -> frames.skip(2).map(frame -> slots.get(frame.getDeclaringClass()))
                .filter(slot -> !slot.key.isEmpty()).findFirst().map(slot -> slot.match(current, income)).orElse(null));
    }

    public Rule match(String caller, boolean income) {
        var current = policies;
        return (income ? current.income() : current.expense()).match(normalize(caller));
    }

    private final Map<String, String> explicitNames = new java.util.concurrent.ConcurrentHashMap<>();

    public Match explicit(String caller, boolean income) {
        String key = normalize(caller);
        String display = explicitNames.get(key);
        var manager = display == null && Bukkit.getServer() != null ? Bukkit.getPluginManager() : null;
        if (manager != null) {
            for (Plugin plugin : manager.getPlugins()) {
                if (plugin.getName().equalsIgnoreCase(key)) {
                    display = plugin.getName();
                    explicitNames.putIfAbsent(key, display);
                    break;
                }
            }
        }
        return new Match(key, display == null ? caller.trim() : display, match(key, income));
    }

    public static String normalize(@Nullable String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static Policy disabled() { return new Policy(false, false, Set.of(), null, Map.of()); }

    public static Policy compile(ConfigurationSection cfg, boolean income) {
        if (cfg == null || !cfg.getBoolean("enabled", true)) return disabled();
        String mode = cfg.getString("filter-mode", "WHITELIST");
        if (!Set.of("WHITELIST", "BLACKLIST").contains(mode.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Unknown Vault filter mode: " + mode);
        }
        boolean blacklist = "BLACKLIST".equalsIgnoreCase(mode);
        Set<String> names = cfg.getStringList(blacklist ? "blacklist-plugins" : "whitelist-plugins")
                .stream().map(CallerPolicyResolver::normalize).collect(Collectors.toUnmodifiableSet());
        Rule defaults = new Rule(
                income ? Scope.CURRENT_OR_OFFLINE_OWN : Scope.CURRENT_ISLAND_ONLY,
                PaymentMode.BANK_FIRST_THEN_PERSONAL, 1, !income, !income, false, true);
        Rule rules = rule(cfg, defaults);
        var overrides = cfg.getConfigurationSection("plugin-overrides");
        Map<String, Rule> compiled = new java.util.HashMap<>();
        if (overrides != null) {
            for (String key : overrides.getKeys(false)) {
                var section = overrides.getConfigurationSection(key);
                if (section != null) compiled.put(normalize(key), rule(section, rules));
            }
        }
        return new Policy(blacklist || !names.isEmpty(), blacklist, names, rules, Map.copyOf(compiled));
    }

    private static Rule rule(ConfigurationSection cfg, Rule fallback) {
        double share = cfg.getDouble("bank-share", cfg.getDouble("default-bank-share", fallback.share()));
        if (!Double.isFinite(share) || share < 0 || share > 1) throw new IllegalArgumentException("Invalid bank share: " + share);
        return new Rule(
                Scope.valueOf(cfg.getString("scope", fallback.scope().name()).toUpperCase(Locale.ROOT)),
                PaymentMode.valueOf(cfg.getString("payment-mode", fallback.payment().name()).toUpperCase(Locale.ROOT)),
                share, cfg.getBoolean("respect-player-mode", fallback.respectMode()),
                cfg.getBoolean("require-spend-permission", fallback.requireSpend()),
                "REJECT_OVERFLOW".equalsIgnoreCase(cfg.getString("on-bank-full",
                        fallback.rejectOverflow() ? "REJECT_OVERFLOW" : "OVERFLOW_TO_PERSONAL")),
                cfg.getBoolean("prevent-personal-overdraft", fallback.preventOverdraft()));
    }
}
