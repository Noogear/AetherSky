package com.aether.sky.addon.advancements;

import com.aether.action.ActionRegistry;
import com.aether.action.ConditionExpr;
import com.aether.action.ReactionPlan;
import com.aether.action.ReactionSpec;
import com.aether.advancement.model.MemberLeavePolicy;
import com.aether.advancement.model.TeamDisbandPolicy;
import com.aether.objective.NearbyScanPolicy;
import com.aether.quests.api.ChallengeService;
import com.aether.quests.api.ProgressUiOpener;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.trigger.TriggerService;
import com.aether.trigger.action.TriggerActionLibrary;
import com.aether.trigger.scope.ScopeType;
import org.bukkit.Location;
import org.bukkit.block.Block;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigNode;
import com.aether.config.yaml.YamlFormat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Classload-isolated bridge for optional {@code AetherQuests} integration:
 * {@link NearbyScanPolicy}, island challenge packs, {@code %aethersky_chl_*%} placeholders,
 * and {@link ProgressUiOpener} shortcuts.
 */
final class QuestAddonSupport {
    private static final String DEFAULT_TIER = "challenges/tiers/novice.yml";
    private static final String DEFAULT_CHALLENGE = "challenges/items/novice/wheat_bundle.yml";

    private QuestAddonSupport() {}

    static AutoCloseable registerScanPolicy(AddonContext ctx, SkyIslandScopeProvider scopes) {
        return NearbyScanPolicy.register(ctx.api().plugin(), createScanPolicy(ctx.api().spatial(), scopes));
    }

    static NearbyScanPolicy createScanPolicy(SpatialIndex spatial, SkyIslandScopeProvider scopes) {
        return new NearbyScanPolicy() {
            @Override
            public boolean allowBlock(Player player, Block block) {
                if (player == null || block == null || block.getWorld() == null) return false;
                return isOnOwnIsland(spatial, scopes, player, block.getWorld().getName(), block.getX(), block.getZ());
            }

            @Override
            public boolean allowEntity(Player player, Entity entity) {
                if (player == null || entity == null) return false;
                return allowLocation(player, entity.getLocation());
            }

            @Override
            public boolean allowLocation(Player player, Location location) {
                if (player == null || location == null || location.getWorld() == null) return false;
                return isOnOwnIsland(spatial, scopes, player, location.getWorld().getName(),
                        location.getBlockX(), location.getBlockZ());
            }
        };
    }

    private static boolean isOnOwnIsland(SpatialIndex spatial, SkyIslandScopeProvider scopes,
                                         Player player, String worldName, int blockX, int blockZ) {
        var island = scopes.memberIsland(player.getUniqueId());
        return island != null && spatial.getIslandAt(worldName, blockX, blockZ)
                .filter(current -> current.id().equals(island.id()))
                .isPresent();
    }

    static @Nullable AutoCloseable bindPlaceholders(AddonContext ctx, String ownerId) {
        var service = ChallengeService.find(ctx.api().plugin());
        if (service == null) return null;
        return service.bindPlaceholders(ownerId, ctx.placeholders("chl"));
    }

    static AutoCloseable loadChallenges(AddonContext ctx) throws Exception {
        var owner = ctx.api().plugin();
        var service = ChallengeService.find(owner);
        if (service == null) return () -> {};
        var root = ctx.dataFolder();
        for (String resource : List.of(DEFAULT_CHALLENGE, DEFAULT_TIER)) {
            var target = root.resolve(resource);
            if (Files.notExists(target)) {
                Files.createDirectories(target.getParent());
                try (var input = ctx.resources().open(resource)) {
                    if (input == null) throw new IllegalStateException("Missing resource " + resource);
                    Files.copy(input, target);
                }
            }
        }
        var triggers = TriggerService.sharedOrLocal(owner);
        var pack = parsePack(root, ctx.description().id(), triggers.actions().registry(), triggers.bus());
        return service.registerPack(owner, ctx.description().id(), pack);
    }

    static ChallengeService.Pack parsePack(Path root, String defaultOwner, ActionRegistry actions) throws Exception {
        return parsePack(root, defaultOwner, actions, null);
    }

    static ChallengeService.Pack parsePack(Path root, String defaultOwner, ActionRegistry actions,
                                           @Nullable com.aether.trigger.bus.TriggerBus bus) throws Exception {
        var parser = new com.aether.objective.ObjectiveParser(actions, bus);
        var yamlFormat = YamlFormat.create();
        var tiers = new ArrayList<ChallengeService.Tier>();
        Path tiersDir = root.resolve("challenges/tiers");
        if (Files.isDirectory(tiersDir)) {
            try (var files = Files.walk(tiersDir)) {
                for (var path : files.filter(QuestAddonSupport::isYamlFile).sorted().toList()) {
                    tiers.add(parseTier(readYamlMap(yamlFormat, path), defaultOwner, actions));
                }
            }
        }
        var definitions = new ArrayList<ChallengeService.Definition>();
        Path itemsDir = root.resolve("challenges/items");
        if (Files.isDirectory(itemsDir)) {
            try (var files = Files.walk(itemsDir)) {
                for (var path : files.filter(QuestAddonSupport::isYamlFile).sorted().toList()) {
                    definitions.add(parseDefinition(readYamlMap(yamlFormat, path), defaultOwner, actions, parser));
                }
            }
        }
        return new ChallengeService.Pack(tiers, definitions);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readYamlMap(YamlFormat format, Path path) throws Exception {
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            var diag = new ConfigDiagnostics();
            ConfigNode.MapNode root = format.parse(path.getFileName().toString(), reader, diag);
            if (diag.hasErrors()) {
                throw new IllegalArgumentException("Invalid YAML in " + path + ": " + diag.formatAll());
            }
            Object raw = root.rawValue();
            return raw instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        }
    }

    private static ChallengeService.Tier parseTier(Map<String, Object> yaml, String defaultOwner, ActionRegistry actions) {
        String id = stringOr(yaml, "id", "").trim();
        String owner = stringOr(yaml, "owner", defaultOwner);
        int order = intOr(yaml, "order", 0);
        int waiver = intOr(yaml, "waiver", 0);
        ScopeType scope = parseEnum(ScopeType.class, yaml.get("scope"), ScopeType.ISLAND);
        ConditionExpr requirements = combineRequirements(actions, yaml.get("requirements"), yaml.get("unlock-requirements"));
        ReactionPlan tierRewards = compilePlan(actions, yaml.get("tier-rewards"));
        String title = nullableString(yaml, "title");
        String description = nullableString(yaml, "description");
        String icon = nullableString(yaml, "icon");
        String lockedIcon = nullableString(yaml, "locked-icon");
        boolean enabled = boolOr(yaml, "enabled", true);
        return new ChallengeService.Tier(id, owner, order, waiver, scope, requirements, tierRewards,
                title, description, icon, lockedIcon, enabled);
    }

    private static ChallengeService.Definition parseDefinition(
            Map<String, Object> yaml,
            String defaultOwner,
            ActionRegistry actions,
            com.aether.objective.ObjectiveParser parser
    ) {
        String id = stringOr(yaml, "id", "").trim();
        String owner = stringOr(yaml, "owner", defaultOwner);
        String tierId = stringOr(yaml, "tier", "");
        ScopeType scope = parseEnum(ScopeType.class, yaml.get("scope"), ScopeType.ISLAND);
        var objectives = mapList(yaml.get("objectives")).stream()
                .map(QuestAddonSupport::typed)
                .map(parser::objective)
                .toList();
        boolean atomicSubmit = boolOr(yaml, "atomic-submit", false);
        boolean repeatable = boolOr(yaml, "repeatable", false);
        int maxTimes = intOr(yaml, "max-times", 0);
        long cooldownMillis = parseDuration(yaml.get("cooldown"));
        int points = intOr(yaml, "points", 0);

        Object rawFirst = yaml.containsKey("first-rewards") ? yaml.get("first-rewards") : yaml.get("rewards");
        ReactionPlan firstRewards = compilePlan(actions, rawFirst);
        ReactionPlan repeatRewards = compilePlan(actions, yaml.get("repeat-rewards"));
        ReactionPlan onComplete = compilePlan(actions, yaml.get("on-complete"));
        ReactionPlan onDeny = compilePlan(actions, yaml.get("on-deny"));
        ReactionPlan onCooldown = compilePlan(actions, yaml.get("on-cooldown"));
        ReactionPlan onMaxTimes = compilePlan(actions, yaml.get("on-max-times"));

        ConditionExpr requirements = combineRequirements(actions, yaml.get("requirements"), yaml.get("unlock-requirements"));
        double minOnlineRatio = doubleOr(yaml, "min-online-ratio", 0.0);
        MemberLeavePolicy leavePolicy = parseEnum(MemberLeavePolicy.class, yaml.get("leave-policy"), MemberLeavePolicy.KEEP);
        TeamDisbandPolicy disbandPolicy = parseEnum(TeamDisbandPolicy.class, yaml.get("disband-policy"), TeamDisbandPolicy.RESET);

        String title = nullableString(yaml, "title");
        String description = nullableString(yaml, "description");
        String icon = nullableString(yaml, "icon");
        boolean enabled = boolOr(yaml, "enabled", true);

        return new ChallengeService.Definition(
                id, owner, tierId, scope, objectives, atomicSubmit, repeatable, maxTimes, cooldownMillis, points,
                firstRewards, repeatRewards, onComplete, onDeny, onCooldown, onMaxTimes,
                requirements, minOnlineRatio, leavePolicy, disbandPolicy,
                title, description, icon, enabled
        );
    }

    private static ConditionExpr combineRequirements(
            ActionRegistry actions,
            @Nullable Object first,
            @Nullable Object second
    ) {
        if (first == null && second == null) return ConditionExpr.ALWAYS_TRUE;
        if (first == null) return actions.compileCondition(second);
        if (second == null) return actions.compileCondition(first);
        return actions.compileCondition(Map.of("all", List.of(first, second)));
    }

    private static ReactionPlan compilePlan(ActionRegistry actions, @Nullable Object raw) {
        if (raw == null) return ReactionPlan.EMPTY;
        return actions.compilePlan(ReactionSpec.parseObject(raw));
    }

    private static long parseDuration(@Nullable Object raw) {
        if (raw == null) return 0L;
        if (raw instanceof Number number) {
            long seconds = number.longValue();
            if (seconds < 0L) throw new IllegalArgumentException("Negative cooldown: " + raw);
            return Math.multiplyExact(seconds, 1_000L);
        }
        String text = raw.toString().trim();
        return text.isEmpty() ? 0L : TriggerActionLibrary.ttlMillis(text);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, @Nullable Object raw, E fallback) {
        if (raw == null) return fallback;
        String normalized = raw.toString().trim().replace('-', '_').toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) return fallback;
        return Enum.valueOf(type, normalized);
    }

    private static String stringOr(Map<String, Object> yaml, String key, String fallback) {
        Object v = yaml.get(key);
        return v == null ? fallback : v.toString();
    }

    private static int intOr(Map<String, Object> yaml, String key, int fallback) {
        Object v = yaml.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s && !s.isBlank()) return Integer.parseInt(s.trim());
        return fallback;
    }

    private static double doubleOr(Map<String, Object> yaml, String key, double fallback) {
        Object v = yaml.get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s && !s.isBlank()) return Double.parseDouble(s.trim());
        return fallback;
    }

    private static boolean boolOr(Map<String, Object> yaml, String key, boolean fallback) {
        Object v = yaml.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s && !s.isBlank()) return Boolean.parseBoolean(s.trim());
        return fallback;
    }

    private static List<Map<?, ?>> mapList(@Nullable Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        var out = new ArrayList<Map<?, ?>>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) out.add(m);
        }
        return out;
    }

    private static @Nullable String nullableString(Map<String, Object> yaml, String key) {
        Object raw = yaml.get(key);
        if (raw == null) return null;
        String value = raw.toString();
        return value.isBlank() ? null : value;
    }

    private static boolean isYamlFile(Path path) {
        if (!Files.isRegularFile(path)) return false;
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return lower.endsWith(".yml") || lower.endsWith(".yaml");
    }

    private static Map<String, Object> typed(Map<?, ?> fields) {
        var object = new LinkedHashMap<String, Object>();
        fields.forEach((key, value) -> {
            if (!(key instanceof String name)) throw new IllegalArgumentException("Expected objective field name");
            object.put(name, value);
        });
        return object;
    }

    static boolean openChallenges(Plugin owner, Player player, String ownerId) {
        var opener = ProgressUiOpener.find(owner);
        if (opener == null) return false;
        opener.openForOwner(player, ProgressUiOpener.VIEW_CHALLENGES, ownerId);
        return true;
    }

    static boolean openQuests(Plugin owner, Player player) {
        var opener = ProgressUiOpener.find(owner);
        if (opener == null) return false;
        opener.open(player, ProgressUiOpener.VIEW_QUESTS, null);
        return true;
    }
}
