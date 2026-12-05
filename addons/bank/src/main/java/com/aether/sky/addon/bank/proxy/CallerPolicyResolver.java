package com.aether.sky.addon.bank.proxy;

import com.aether.economy.AetherEconomySPI.FundingPolicy;
import com.aether.sky.addon.bank.BankConfig;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class CallerPolicyResolver {
    public enum Scope { CURRENT_ISLAND_ONLY, OWN_ISLAND_ALWAYS, CURRENT_OR_OFFLINE_OWN }

    public record Policy(boolean active, boolean blacklist, Set<String> names, Rule defaults, Map<String, Rule> overrides) {
        Rule match(String caller) {
            return active && !caller.isEmpty() && blacklist != names.contains(caller)
                    ? overrides.getOrDefault(caller, defaults) : null;
        }
    }

    public record Rule(Scope scope, FundingPolicy fundingPolicy, double share, boolean respectMode,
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

    public static Policy compile(BankConfig.Channel channel, boolean income) {
        if (!channel.enabled()) return disabled();
        boolean blacklist = channel.filterMode() == BankConfig.Filter.BLACKLIST;
        List<String> configured = blacklist ? channel.blacklistPlugins() : channel.whitelistPlugins();
        Set<String> names = configured == null ? Set.of()
                : configured.stream().map(CallerPolicyResolver::normalize).collect(Collectors.toUnmodifiableSet());
        var defaults = new Rule(
                channel.scope() != null ? channel.scope() : income ? Scope.CURRENT_OR_OFFLINE_OWN : Scope.CURRENT_ISLAND_ONLY,
                channel.fundingPolicy() != null ? channel.fundingPolicy() : FundingPolicy.TREASURY_FIRST,
                validateShare(channel.defaultBankShare() != null ? channel.defaultBankShare() : 1),
                channel.respectPlayerMode() != null ? channel.respectPlayerMode() : !income,
                channel.requireSpendPermission() != null ? channel.requireSpendPermission() : !income,
                channel.onBankFull() == BankConfig.MachineOverflow.REJECT_OVERFLOW,
                channel.preventPersonalOverdraft() == null || channel.preventPersonalOverdraft());
        Map<String, Rule> compiled = new java.util.HashMap<>();
        if (channel.pluginOverrides() != null) channel.pluginOverrides().forEach((plugin, override) ->
                compiled.put(normalize(plugin), new Rule(
                        override.scope() != null ? override.scope() : defaults.scope(),
                        override.fundingPolicy() != null ? override.fundingPolicy() : defaults.fundingPolicy(),
                        override.bankShare() != null ? validateShare(override.bankShare()) : defaults.share(),
                        override.respectPlayerMode() != null ? override.respectPlayerMode() : defaults.respectMode(),
                        override.requireSpendPermission() != null ? override.requireSpendPermission() : defaults.requireSpend(),
                        override.onBankFull() != null ? override.onBankFull() == BankConfig.MachineOverflow.REJECT_OVERFLOW : defaults.rejectOverflow(),
                        override.preventPersonalOverdraft() != null ? override.preventPersonalOverdraft() : defaults.preventOverdraft())));
        return new Policy(blacklist || !names.isEmpty(), blacklist, names, defaults, Map.copyOf(compiled));
    }

    private static double validateShare(double share) {
        if (!Double.isFinite(share) || share < 0 || share > 1) throw new IllegalArgumentException("Invalid bank share: " + share);
        return share;
    }
}
