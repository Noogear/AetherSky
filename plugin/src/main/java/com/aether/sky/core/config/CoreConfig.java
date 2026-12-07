package com.aether.sky.core.config;

import com.aether.database.DatabaseConfig;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.RequiresRestart;
import com.aether.config.annotation.Version;
import com.aether.config.paper.PaperCodecs;
import com.aether.economy.AetherEconomySPI.FundingPolicy;
import com.aether.text.ParticleSpec;
import com.aether.text.SoundSpec;
import com.aether.text.ThemePalette;
import com.aether.sky.api.visual.BorderColor;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Header({
        "AetherSky 核心配置文件",
        "原生 Paper & Folia 高性能空岛基础架构（Paper / Folia 26.3+）"
})
@Version(value = 4, key = "config-version", autoBackup = true)
public record CoreConfig(
        @Comment({"核心默认语言区域设置（例如 zh_CN、en_US）。"})
        @Default("zh_CN") Locale locale,

        @Comment({"核心管理员指令注册配置（修改后需重启服务器生效）。"})
        CommandSection commands,

        @Comment({"第三方插件联动开关与相关配置。"})
        HooksSection hooks,

        @Comment({"全局经济系统、扣费资金策略及基础操作收费配置。"})
        EconomySection economy,

        @Comment({"数据库存储后端与连接池配置（支持 SQLITE / MYSQL / MARIADB / POSTGRESQL）。"})
        DatabaseConfig database,

        @Comment({"世界建筑粘贴引擎选择与 Folia 运行模式配置。"})
        WorldEngineSection worldEngine,

        @Comment({"空岛保护规则、虚空救援、边界默认样式与跨维度传送门路由配置。"})
        ProtectionSection protection,

        @Comment({"新创建空岛的默认高度、数量上限、初始身份组、权限模板及世界默认规则。"})
        IslandDefaultsSection islandDefaults,

        @Comment({"临时协助者（Coop）默认模板、有效期与离线自动回收配置。"})
        CoopSection coop,

        @Comment({"玩家进服/重生落点、离开/重置背包清理策略及安全传送参数配置。"})
        PlayerLifecycleSection playerLifecycle,

        @Comment({"异步读写、建岛并发队列与延迟批量写盘等性能调优配置。"})
        PerformanceSection performance,

        @Comment({"跨服群组（Velocity / BungeeCord）多节点增量数据同步配置。"})
        ClusterSection cluster,

        @Comment({"软删除保留期、不活跃空岛自动清理、地形快照、审计日志及数据库定时备份配置。"})
        MaintenanceSection maintenance,

        @Comment({"扩展插件加载与配置校验提示开关。"})
        AddonSection addons,

        @Comment({"空岛创建、重置、传送、虚空救援、权限拦截与边长调整的音效与粒子反馈配置。"})
        FeedbackSection feedback,

        @Comment({"全局界面配色主题（同步应用于 AetherSky、AetherMinions、AetherChests 与 AetherPets）。"})
        ThemeSection theme
) {

    public ThemeSection effectiveTheme() {
        return theme != null ? theme : ThemeSection.DEFAULTS;
    }

    public FeedbackSection effectiveFeedback() {
        return feedback != null ? feedback : FeedbackSection.DEFAULTS;
    }

    public CommandSection effectiveCommands() {
        return commands != null ? commands : CommandSection.DEFAULTS;
    }

    public EconomySection effectiveEconomy() {
        return economy != null ? economy : EconomySection.DEFAULTS;
    }

    public HooksSection effectiveHooks() {
        return hooks != null ? hooks : HooksSection.DEFAULTS;
    }

    public WorldEngineSection effectiveWorldEngine() {
        return worldEngine != null ? worldEngine : WorldEngineSection.DEFAULTS;
    }

    public AddonSection effectiveAddons() {
        return addons != null ? addons : AddonSection.DEFAULTS;
    }


    public enum EngineMode {
        AUTO,
        FAST,
        COMPATIBLE
    }

    @RequiresRestart("核心管理员主指令与别名")
    public record CommandSection(
            @Comment({"核心管理员主指令名称（不带斜杠，默认 aethersky）。"})
            @Default("aethersky") String adminCommand,
            @Comment({"核心管理员指令别名列表（留空则使用默认别名 as、asky）。"})
            List<String> adminAliases,
            @Comment({"在 /help 中显示的管理员指令简介。"})
            @Default("AetherSky core administration command") String adminDescription
    ) {
        public static final CommandSection DEFAULTS = new CommandSection(
                "aethersky", List.of("as", "asky"), "AetherSky core administration command"
        );

        public String effectiveAdminCommand() {
            return adminCommand != null && !adminCommand.isBlank() ? adminCommand.trim() : "aethersky";
        }

        public List<String> effectiveAdminAliases() {
            if (adminAliases == null || adminAliases.isEmpty()) {
                return List.of("as", "asky");
            }
            return adminAliases.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .toList();
        }

        public String effectiveAdminDescription() {
            return adminDescription != null && !adminDescription.isBlank()
                    ? adminDescription.trim()
                    : "AetherSky core administration command";
        }
    }

    public record HooksSection(
            @Comment({"检测到 PlaceholderAPI 时，自动注册 %aethersky_*% 与 %rel_aethersky_*% 变量扩展。"})
            @Default("true") boolean placeholderApiEnabled,
            @Comment({"在消息、菜单与全息文字中解析第三方 PlaceholderAPI 变量（支持 %...% 与 <papi:...>）。"})
            @Default("true") boolean parseExternalPlaceholders,
            @Comment({"%aethersky_*% 变量结果的短时缓存时长（毫秒，数据变更时自动刷新；设为 0 关闭缓存）。"})
            @Range(min = 0, max = 30000, clamp = true)
            @Default("3000") long placeholderCacheTtlMs,
            @Comment({"启用 CraftEngine / ItemsAdder / Oraxen / Nexo 自定义方块与家具保护联动。"})
            @Default("true") boolean customItemProtectionEnabled,
            @Comment({"启用 Vault 经济插件联动（关闭后所有经济收费与金库代理将停用）。"})
            @Default("true") boolean vaultEconomyEnabled,
            @Comment({"当 Vault 经济插件不可用或未加载时，是否直接拒绝需要付费的操作（false = 降级放行/免费；true = 严格拒绝）。"})
            @Default("false") boolean economyFailClosed
    ) {
        public static final HooksSection DEFAULTS = new HooksSection(true, true, 3000L, true, true, false);
    }


    public record EconomySection(
            @Comment({"是否启用核心经济收费功能（关闭后以下各项费用均不扣款）。"})
            @Default("true") boolean enabled,
            @Comment({
                    "默认扣费资金策略（安装了 AS-Bank 岛屿金库时生效）：",
                    "TREASURY_FIRST（优先扣金库，不足用个人钱包补差）、WALLET_FIRST（优先扣个人，不足用金库补差）、",
                    "TREASURY_ONLY（仅扣金库）、WALLET_ONLY（仅扣个人钱包）。"
            })
            @Default("TREASURY_FIRST") FundingPolicy defaultFundingPolicy,
            @Comment({"金额显示前缀货币符号（未启用 use-vault-format 时生效）。"})
            @Default("$") String currencySymbol,
            @Comment({"金额显示的最大小数位数（0–8，整数按千位分组）。"})
            @Default("2") @Range(min = 0, max = 8) int currencyPrecision,
            @Comment({"是否优先使用 Vault 经济插件自身的金额格式化样式（true = 使用经济插件格式，false = 使用上方货币符号与数字格式）。"})
            @Default("false") boolean useVaultFormat,
            @Comment({"各项核心空岛操作的费用配置（设为 0.0 表示免费）。"})
            Costs costs
    ) {
        public static final EconomySection DEFAULTS = new EconomySection(
                true, FundingPolicy.TREASURY_FIRST, "$", 2, false, Costs.ZERO);

        public record Costs(
                @Comment({"创建空岛的基础费用（0.0 = 免费；蓝图自身费用会在此基础上叠加）。"})
                @Default("0.0") double createIsland,
                @Comment({"重置空岛的费用（0.0 = 免费）。"})
                @Default("0.0") double resetIsland,
                @Comment({"玩家每扩展 1 区块保护边长的单价（0.0 = 免费）。"})
                @Default("0.0") double expandBorderPerChunk,
                @Comment({"新增空岛回家点（/is home set）的费用（0.0 = 免费）。"})
                @Default("0.0") double createHome,
                @Comment({"触发虚空救援传送时扣除的费用（0.0 = 免费）。"})
                @Default("0.0") double voidRescue
        ) {
            public static final Costs ZERO = new Costs(0, 0, 0, 0, 0);
        }
    }

    public record WorldEngineSection(
            @Comment({"区块操作模式：AUTO（推荐，自动选用高速模式并在需要时安全回退）、FAST（优先高速模式）或 COMPATIBLE（最高兼容性模式）。"})
            @Default("AUTO") EngineMode mode,
            @Comment({"建筑生成与批量写入时，每 tick 最多处理的区块数量（越大越快，但单 tick 负载越高）。"})
            @Range(min = 1, max = 64) @Default("6") int writeChunksPerTick,
            @Comment({"清理废旧岛屿时，每 tick 最多处理的区块数量。"})
            @Range(min = 1, max = 64) @Default("8") int clearChunksPerTick,
            @Comment({"单 tick 建筑生成与批量写入的最大耗时上限（毫秒，0 表示不限）。"})
            @Range(min = 0, max = 50) @Default("8") int writeTimeBudgetMs,
            @Comment({"单 tick 清理废旧岛屿的最大耗时上限（毫秒，0 表示不限）。"})
            @Range(min = 0, max = 50) @Default("6") int clearTimeBudgetMs,
            @Comment({"常用结构模板的内存缓存数量上限（增大可减少重复读取硬盘）。"})
            @Range(min = 1, max = 128) @Default("16") int schematicCacheSize,
            @Comment({"清理废旧岛屿完成后，是否主动释放无人停留区块的内存占用。"})
            @Default("true") boolean unloadIdleChunksAfterClear,
            @Comment({"清理废旧岛屿时，是否一并清除第三方插件写入区块的附加数据，防止旧岛数据残留。"})
            @Default("true") boolean clearCustomChunkData,
            @Comment({"清理区块附加数据时需要保留的插件标识前缀白名单（小写）。"})
            List<String> preservedChunkDataNamespaces,
            @Comment({"生成或粘贴结构时，是否严格将方块与实体裁剪在目标空岛保护范围及世界高度内。"})
            @Default("true") boolean clipStructuresToIslandBounds
    ) {
        public WorldEngineSection {
            mode = mode != null ? mode : EngineMode.AUTO;
            preservedChunkDataNamespaces = preservedChunkDataNamespaces != null
                    ? List.copyOf(preservedChunkDataNamespaces) : List.of();
        }

        public static final WorldEngineSection DEFAULTS = new WorldEngineSection(
                EngineMode.AUTO, 6, 8, 8, 6, 16, true, true, List.of(), true);
    }

    public enum VoidRescueMode {
        CURRENT_OR_OWN,
        OWN_ISLAND,
        CURRENT_ISLAND,
        SPAWN
    }

    public record ProtectionSection(
            @Comment({"玩家在空岛世界中坠落到 void-teleport-y 以下时，自动将其传送回空岛或出生点。"})
            @Default("true") boolean voidTeleportEnabled,
            @Comment({"触发虚空救援的 Y 轴高度阈值（低于此高度即触发救援传送）。"})
            @Range(min = -256, max = 320)
            @Default("-64") int voidTeleportY,
            @Comment({"是否允许无绕过权限的玩家在任意空岛保护边界之外的虚空缓冲带内进行交互。"})
            @Default("false") boolean allowOffIslandInteract,
            @Comment({"是否禁止无绕过权限的玩家走出空岛保护边界进入虚空缓冲带。"})
            @Default("false") boolean restrictPlayerMovement,
            @Comment({"是否启用地狱门/末地门跨维度传送至对应的 <世界名>_nether 与 <世界名>_the_end 空岛维度（需目标世界存在）。"})
            @Default("false") boolean enablePortalRouting,
            @Comment({"同一玩家连续触发传送门路由的最小冷却时间（毫秒）。"})
            @Range(min = 250, max = 30000)
            @Default("1500") int portalCooldownMs,
            @Comment({"玩家进入空岛时默认显示的客户端边界颜色（BLUE / GREEN / RED / OFF）。"})
            @Default("BLUE") BorderColor defaultBorderColor,
            @Comment({"在空岛世界中禁用原版结构生成与 /locate 搜索，避免虚空世界卡顿。"})
            @Default("true") boolean disableVanillaStructuresInIslandWorlds,
            @Comment({"禁止在空岛末地维度中生成原版末影龙。"})
            @Default("true") boolean disableEndDragonInIslandEnd,
            @Comment({"是否允许非玩家实体通过空岛世界中的传送门。"})
            @Default("false") boolean allowEntityPortals,
            @Comment({"设为 true 时，拥有 aethersky.bypass.protection 权限的管理员需先执行 /asky bypass 才会开启保护绕过模式。"})
            @Default("false") boolean requireBypassToggle,
            @Comment({"可选：在空岛世界内划定一块公共主城出生区域，访客在该区域内受和平保护。"})
            SpawnRegion spawnRegion,
            @Comment({"空岛保护范围之外的世界级默认环境规则覆写（例如 pvp: false）。"})
            Map<String, Boolean> worldDefaultSettings,
            @Comment({"虚空救援传送目标策略：CURRENT_OR_OWN（优先当前岛，否则回自己岛）、OWN_ISLAND（回自己岛）、CURRENT_ISLAND（回当前岛）或 SPAWN（回主城）。"})
            @Default("CURRENT_OR_OWN") VoidRescueMode voidRescueMode,
            @Comment({"是否仅对当前岛屿的受信任成员/协助者触发救援（访客按策略坠落或送回主城）。"})
            @Default("false") boolean voidRescueMembersOnly,
            @Comment({"触发虚空救援时对玩家造成的生命值伤害（0.0 表示无伤害）。"})
            @Range(min = 0, max = 20)
            @Default("0.0") double voidRescueDamage,
            @Comment({"客户端世界边界红屏预警距离（格，0 为关闭；注意：同时启用 AS-Visuals 与 PacketEvents 时以 AS-Visuals 配置为准）。"})
            @Range(min = 0, max = 64)
            @Default("0") int borderWarningDistance,
            @Comment({"客户端世界边界红屏预警时间（秒，0 为关闭；注意：同时启用 AS-Visuals 与 PacketEvents 时以 AS-Visuals 配置为准）。"})
            @Range(min = 0, max = 300)
            @Default("0") int borderWarningTime,
            PersistentChunkProtection persistentChunkProtection
    ) {
        public static final ProtectionSection DEFAULTS = new ProtectionSection(
                true, -64, false, false, false, 1500, BorderColor.BLUE,
                true, true, false, false, SpawnRegion.DISABLED, Map.of(),
                VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0, 0, PersistentChunkProtection.DEFAULTS
        );

        public PersistentChunkProtection effectivePersistentChunkProtection() {
            return persistentChunkProtection != null ? persistentChunkProtection : PersistentChunkProtection.DEFAULTS;
        }

        public VoidRescueMode effectiveVoidRescueMode() {
            return voidRescueMode != null ? voidRescueMode : VoidRescueMode.CURRENT_OR_OWN;
        }

        public SpawnRegion effectiveSpawnRegion() {
            return spawnRegion != null ? spawnRegion : SpawnRegion.DISABLED;
        }

        public Map<String, Boolean> effectiveWorldDefaultSettings() {
            return worldDefaultSettings != null ? worldDefaultSettings : Map.of();
        }
    }

    public record PersistentChunkProtection(
            @Comment("是否保护已保留的区块和岛位。")
            @Default("true") boolean enabled,
            @Comment("保护世界出生点常驻加载区域。")
            @Default("true") boolean protectWorldSpawnChunks,
            @Comment("保护被服务器命令设为常驻加载的区块。")
            @Default("true") boolean protectForceLoadedChunks,
            @Comment("保护由其他插件标记为常驻加载的区块。")
            @Default("true") boolean protectPluginManagedChunks,
            @Comment("判断常驻区块时忽略的插件名称。")
            List<String> ignoredPlugins,
            @Comment("保护公共出生点区域。")
            @Default("true") boolean protectSpawnRegion,
            @Comment("允许使用管理员绕过模式建岛或扩岛。")
            @Default("true") boolean allowAdminBypass,
            @Comment("手动保留的岛位，每项格式为 gridX,gridZ。")
            List<String> reservedGridSlots,
            @Comment("一次建岛可跳过的最大岛位数。")
            @Range(min = 16, max = 100000, clamp = true)
            @Default("4096") int maxSlotSkip
    ) {
        public PersistentChunkProtection {
            ignoredPlugins = ignoredPlugins == null ? List.of("AetherSky") : List.copyOf(ignoredPlugins);
            reservedGridSlots = reservedGridSlots == null ? List.of() : List.copyOf(reservedGridSlots);
        }

        public static final PersistentChunkProtection DEFAULTS = new PersistentChunkProtection(
                true, true, true, true, List.of("AetherSky"), true, true, List.of(), 4096);
    }

    public record IslandDefaultsSection(
            @Comment({"当玩法模式（如 classic）未单独指定高度时，新建空岛的默认中心 Y 坐标。"})
            @Range(min = -32, max = 280)
            @Default("100") int defaultCenterY,
            @Comment({"每个玩法模式允许存在的活跃空岛总数上限（0 表示不限制）。"})
            @Range(min = 0, max = 10000000)
            @Default("0") int maxIslandsPerGameMode,
            @Comment({"空岛仍有其他团队成员时，是否禁止岛主直接删除空岛。"})
            @Default("false") boolean preventDeletionWithMembers,
            @Comment({"新创建空岛时默认生成的普通成员身份组名称。"})
            @Default("member") String defaultMemberRoleName,
            @Comment({"新创建空岛时普通成员身份组绑定的默认权限模板键名。"})
            @Default("roles/member") String defaultMemberPreset,
            @Comment({"新创建空岛时默认生成的副岛主/管理员身份组名称。"})
            @Default("co-owner") String defaultAdminRoleName,
            @Comment({"新创建空岛时副岛主身份组绑定的默认权限模板键名。"})
            @Default("roles/co-owner") String defaultAdminPreset,
            @Comment({"新创建空岛时默认绑定的访客权限模板键名（留空表示不绑定）。"})
            @Default("roles/guest") String defaultGuestTemplate,
            @Comment({"新创建空岛时默认绑定的环境规则模板键名（留空表示不绑定）。"})
            @Default("settings/default") String defaultSettingTemplate,
            @Comment({"新创建空岛时额外覆写的初始环境规则布尔值（例如 fire-spread: false）。"})
            Map<String, Boolean> defaultSettings,
            @Comment({"跳过启动时的空岛网格间距一致性安全检查（已有空岛世界请勿轻易设为 true，可能导致坐标错位！）。"})
            @Default("false") boolean overrideSpacingSafetyCheck,
            @Comment({"延迟粘贴额外维度结构：仅在玩家首次通过传送门进入地狱或末地时才粘贴对应岛屿结构。"})
            @Default("true") boolean lazyPasteExtraDimensions,
            @Comment({"存在多个玩法模式且玩家不在空岛世界内时，解析指令上下文所用的默认玩法模式 ID（如 classic；留空自动选择）。"})
            @Default("") String defaultGameMode,
            @Comment({"自动创建的空岛世界默认难度（PEACEFUL / EASY / NORMAL / HARD；留空沿用服务端默认设置）。"})
            @Default("") String defaultWorldDifficulty,
            @Comment({"自动创建的空岛世界默认应用的游戏规则（Paper 26.3 snake_case 键名，例如 fire_spread_radius_around_player: '0'、spawn_phantoms: 'false'）。"})
            Map<String, String> defaultWorldGameRules
    ) {
        public static final IslandDefaultsSection DEFAULTS = new IslandDefaultsSection(
                100, 0, false,
                "member", "roles/member",
                "co-owner", "roles/co-owner",
                "roles/guest", "settings/default", Map.of(),
                false, true, "", "", Map.of()
        );

        public Map<String, String> effectiveWorldGameRules() {
            return defaultWorldGameRules != null ? defaultWorldGameRules : Map.of();
        }
    }

    public record CoopSection(
            @Comment({"未指定模板时，临时协助者（Coop）默认使用的权限模板键名。"})
            @Default("roles/coop") String defaultTemplate,
            @Comment({"临时协助者默认授权时长（分钟；0 表示不自动按时过期，仅受离线回收规则控制）。"})
            @Range(min = 0, max = 43200)
            @Default("60") int defaultDurationMinutes,
            @Comment({"玩家可设置的临时协助者最长授权时长（分钟；0 表示不限制上限）。"})
            @Range(min = 0, max = 43200)
            @Default("1440") int maxDurationMinutes,
            @Comment({"岛主离线时是否自动撤销该岛屿的所有临时协助权限。"})
            @Default("true") boolean revokeOnOwnerOffline,
            @Comment({"当岛屿所有正式成员（含岛主）全部离线时，是否自动撤销临时协助权限。"})
            @Default("false") boolean revokeOnAllMembersOffline,
            @Comment({"当临时协助者本人离线时，是否自动撤销其临时协助权限。"})
            @Default("false") boolean revokeOnCoopOffline,
            @Comment({"定期扫描过期临时协助权限并刷新生效的间隔（秒）。"})
            @Range(min = 1, max = 300)
            @Default("10") int sweepIntervalSeconds,
            @Comment({"临时协助权限到期或因离线被撤销时，是否向在线的协助者与岛主发送提示。"})
            @Default("true") boolean notifyOnExpire
    ) {
        public static final CoopSection DEFAULTS = new CoopSection(
                "roles/coop", 60, 1440, true, false, false, 10, true
        );
    }

    public record ClearPolicy(
            @Comment({"是否清空玩家背包与装备栏物品。"})
            @Default("false") boolean clearInventory,
            @Comment({"是否清空玩家末影箱物品。"})
            @Default("false") boolean clearEnderChest,
            @Comment({"是否清零玩家经验值与等级。"})
            @Default("false") boolean clearExperience,
            @Comment({"是否清除玩家身上的药水效果。"})
            @Default("false") boolean clearEffects,
            @Comment({"是否将玩家生命值恢复至满血。"})
            @Default("false") boolean resetHealth,
            @Comment({"是否将玩家饥饿值与饱和度恢复至满状态。"})
            @Default("false") boolean resetHunger
    ) {
        public static final ClearPolicy NONE = new ClearPolicy(false, false, false, false, false, false);

        public boolean hasAnyClear() {
            return clearInventory || clearEnderChest || clearExperience || clearEffects || resetHealth || resetHunger;
        }
    }

    public record PlayerLifecycleSection(
            @Comment({"玩家主动退出空岛时执行的清理策略。"})
            ClearPolicy onLeave,
            @Comment({"玩家被踢出空岛时执行的清理策略。"})
            ClearPolicy onKicked,
            @Comment({"空岛被删除时对在线团队成员执行的清理策略。"})
            ClearPolicy onDelete,
            @Comment({"空岛被重置时对在线团队成员执行的清理策略。"})
            ClearPolicy onReset,
            @Comment({"玩家登录服务器时，若已拥有空岛是否自动传送回自己的空岛。"})
            @Default("false") boolean teleportOnJoinToOwnIsland,
            @Comment({"玩家在空岛世界中死亡重生时，是否传送回自己空岛的默认回家点。"})
            @Default("true") boolean teleportOnRespawnToIsland,
            @Comment({"寻找安全传送落点时的垂直方向（Y 轴）搜索半径（格）。"})
            @Range(min = 1, max = 32)
            @Default("8") int safeTeleportSearchRadiusY,
            @Comment({"重生时是否优先尊重玩家有效的床或重生锚出生点，无效时再回退至空岛回家点。"})
            @Default("true") boolean respectBedAndAnchorRespawn,
            @Comment({"垂直搜索未找到安全落点时，水平螺旋搜索的半径（格）。"})
            @Range(min = 0, max = 16)
            @Default("4") int safeTeleportSearchRadiusXZ,
            @Comment({"找不到安全落点时，是否在脚下生成 1 格临时安全方块（false 则取消不安全传送）。"})
            @Default("false") boolean createFallbackPlatformOnUnsafe,
            @Comment({"执行回家/拜访/地标传送前的原地站立读秒预热时间（秒，0 表示无预热立即传送）。"})
            @Range(min = 0, max = 30)
            @Default("0") int teleportWarmupSeconds,
            @Comment({"是否禁止玩家在空岛世界中下坠时执行传送指令。"})
            @Default("true") boolean preventTeleportWhenFalling,
            @Comment({"玩家首次进服且尚无空岛时，是否自动为其创建默认空岛。"})
            @Default("false") boolean createIslandOnFirstLogin,
            @Comment({"进出空岛时的提示展示方式：NONE（关闭）、CHAT（聊天栏）、ACTION_BAR（快捷栏上方）或 TITLE（屏幕中央标题）。"})
            @Default("ACTION_BAR") String enterExitDisplayMode,
            @Comment({"禁止非信任访客在他人空岛内执行的指令列表（不带斜杠，例如 sethome）。"})
            List<String> visitorBlockedCommands,
            @Comment({"禁止玩家在空岛世界坠落过程中执行的指令列表（不带斜杠，例如 spawn、home）。"})
            List<String> fallingBlockedCommands,
            @Comment({"进出空岛 TITLE 标题提示的淡入时间（毫秒）。"})
            @Range(min = 0, max = 5000)
            @Default("200") int enterTitleFadeInMs,
            @Comment({"进出空岛 TITLE 标题提示的停留时间（毫秒）。"})
            @Range(min = 0, max = 10000)
            @Default("1800") int enterTitleStayMs,
            @Comment({"进出空岛 TITLE 标题提示的淡出时间（毫秒）。"})
            @Range(min = 0, max = 5000)
            @Default("400") int enterTitleFadeOutMs,
            @Comment({"安全传送判定中视为危险脚下方块的材质列表（留空使用内置默认列表）。"})
            List<String> safeTeleportHazardFloors,
            @Comment({"安全传送判定中视为危险身体/头部占用方块的材质列表（留空使用内置默认列表）。"})
            List<String> safeTeleportHazardBody,
            @Comment({"开启 create-fallback-platform-on-unsafe 时，紧急垫脚使用的方块材质名。"})
            @Default("COBBLESTONE") String fallbackPlatformMaterial,
            @Comment({"传送读秒预热期间，玩家移动到其他方块时是否取消传送。"})
            @Default("true") boolean cancelWarmupOnMove,
            @Comment({"传送读秒预热期间，玩家受到伤害时是否取消传送。"})
            @Default("true") boolean cancelWarmupOnDamage,
            @Comment({"在空岛世界中触发防坠落传送与指令拦截所需的最小坠落高度（格）。"})
            @Range(min = 0.1, max = 64.0)
            @Default("2.5") float fallingThreshold,
            @Comment({"触发 create-island-on-first-login 自动建岛时使用的玩法模式 ID（如 classic；留空则使用默认玩法模式）。"})
            @Default("") String firstLoginGameMode
    ) {
        public static final PlayerLifecycleSection DEFAULTS = new PlayerLifecycleSection(
                ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE,
                false, true, 8, true, 4, false, 0, true, false, "ACTION_BAR", List.of(), List.of(),
                200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                true, true, 2.5f, ""
        );
    }

    public record PerformanceSection(
            @Comment({"同一时间允许并发执行的建岛任务上限（修改后需重启生效）。"})
            @RequiresRestart("最大并发建岛任务数")
            @Range(min = 1, max = 32)
            @Default("4") int maxConcurrentCreations,
            @Comment({"变更数据延迟批量写入数据库的刷新周期（秒）。"})
            @Range(min = 1, max = 300)
            @Default("5") int writeBehindFlushSeconds,
            @Comment({"异步数据库与文件读写线程池大小（修改后需重启生效）。"})
            @RequiresRestart("异步 I/O 线程数")
            @Range(min = 1, max = 16)
            @Default("4") int ioThreads,
            @Comment({"异步计算任务线程池大小（修改后需重启生效）。"})
            @RequiresRestart("异步计算线程数")
            @Range(min = 1, max = 16)
            @Default("4") int computeThreads,
            @Comment({"玩家因无权限被拦截时，同类提示消息的防刷屏冷却间隔（毫秒）。"})
            @Range(min = 500, max = 30000)
            @Default("2500") int denyNoticeCooldownMs
    ) {
    }

    public enum ClusterTransport {
        SQL,
        REDIS
    }

    public record SpawnRegion(
            @Comment({"是否启用空岛世界内的公共出生点保护区域。"})
            @Default("false") boolean enabled,
            @Comment({"公共出生点保护区域所在的世界名称。"})
            @Default("") String worldName,
            @Comment({"公共出生点区域中心 X 坐标。"})
            @Default("0") int centerX,
            @Comment({"公共出生点区域中心 Z 坐标。"})
            @Default("0") int centerZ,
            @Comment({"公共出生点保护区域的方形半径（单位：格）。"})
            @Range(min = 0, max = 2048)
            @Default("64") int radius,
            @Comment({"允许访客在公共出生点区域内使用的权限键列表（推荐使用连字符格式，如 teleport-home、elytra-glide、portal-use、interact-block；兼容下划线格式）。"})
            List<String> allowedPermissions
    ) {
        public static final List<String> DEFAULT_ALLOWED_PERMISSIONS =
                List.of("teleport_home", "elytra_glide", "portal_use", "interact_block");

        public static final SpawnRegion DISABLED = new SpawnRegion(
                false, "", 0, 0, 64, DEFAULT_ALLOWED_PERMISSIONS
        );

        public List<String> effectiveAllowedPermissions() {
            return allowedPermissions != null ? allowedPermissions : DEFAULT_ALLOWED_PERMISSIONS;
        }

        public boolean contains(String world, int blockX, int blockZ) {
            if (!enabled || world == null || worldName == null || worldName.isBlank() || !worldName.equals(world)) {
                return false;
            }
            return Math.abs(blockX - centerX) <= radius && Math.abs(blockZ - centerZ) <= radius;
        }
    }

    public record ClusterSection(
            @Comment({"是否启用跨服多节点数据同步（单服保持 false，修改后需重启生效）。"})
            @RequiresRestart("是否启用跨服集群同步")
            @Default("false") boolean enabled,
            @Comment({"当前子服在集群中的唯一节点 ID（每个子服必须不同，如 sky-1、sky-2）。"})
            @RequiresRestart("集群节点 ID")
            @Default("node-1") String nodeId,
            @Comment({"跨服同步传输方式：SQL（SQL 定时轮询同步）或 REDIS（Redis 实时推送与分布式锁）。"})
            @RequiresRestart("集群同步传输方式")
            @Default("SQL") ClusterTransport transport,
            @Comment({"SQL 模式下定时轮询数据库变更记录的间隔（毫秒）。"})
            @Range(min = 500, max = 60000)
            @Default("3000") int pollIntervalMs,
            @Comment({"SQL 模式下跨服同步变更记录在数据库中的保留时长（分钟）。"})
            @Range(min = 5, max = 1440)
            @Default("60") int retentionMinutes,
            @Comment({"Redis 服务器地址（transport 为 REDIS 时生效）。"})
            @RequiresRestart("Redis 服务器地址")
            @Default("127.0.0.1") String redisHost,
            @Comment({"Redis 服务器端口（默认 6379）。"})
            @RequiresRestart("Redis 服务器端口")
            @Range(min = 1, max = 65535)
            @Default("6379") int redisPort,
            @Comment({"可选：Redis 6+ ACL 用户名（传统仅密码认证请留空）。"})
            @RequiresRestart("Redis ACL 用户名")
            @Default("") String redisUsername,
            @Comment({"Redis 认证密码（无密码请留空）。"})
            @RequiresRestart("Redis 认证密码")
            @Default("") String redisPassword,
            @Comment({"连接后选择的 Redis 数据库编号（0 - 15）。"})
            @RequiresRestart("Redis 数据库编号")
            @Range(min = 0, max = 15)
            @Default("0") int redisDatabase,
            @Comment({"是否对 Redis 连接启用 TLS/SSL 加密。"})
            @RequiresRestart("Redis TLS 加密开关")
            @Default("false") boolean redisUseTls,
            @Comment({"Redis 连接与命令读写超时时间（毫秒）。"})
            @RequiresRestart("Redis 超时时间")
            @Range(min = 500, max = 30000)
            @Default("3000") int redisTimeoutMs,
            @Comment({"跨服消息广播使用的 Redis 频道名称（同一集群内各子服需保持一致）。"})
            @RequiresRestart("Redis 广播频道名")
            @Default("aethersky:sync") String redisChannel
    ) {
        public ClusterTransport effectiveTransport() {
            return transport != null ? transport : ClusterTransport.SQL;
        }
    }

    public record MaintenanceSection(
            @Comment({"是否启用空岛软删除（开启后删除的空岛会先进入保留期，期间可供管理员恢复）。"})
            @Default("true") boolean softDeleteEnabled,
            @Comment({"软删除空岛在彻底清除前的保留天数。"})
            @Range(min = 1, max = 365)
            @Default("30") int softDeleteRetentionDays,
            @Comment({"自动清理长期不活跃空岛的闲置天数阈值（设为 0 关闭自动清理）。"})
            @Range(min = 0, max = 3650)
            @Default("0") int autoPurgeInactiveDays,
            @Comment({"重置空岛前是否自动备份一份当前地形快照。"})
            @Default("false") boolean autoSnapshotBeforeReset,
            @Comment({"删除空岛前是否自动备份一份当前地形快照。"})
            @Default("false") boolean autoSnapshotBeforeDelete,
            @Comment({"每个空岛最多保留的地形快照份数（超出后自动删除最旧备份；0 表示不自动清理）。"})
            @Range(min = 0, max = 50)
            @Default("5") int maxSnapshotsPerIsland,
            @Comment({"空岛操作审计日志保留天数（设为 0 关闭自动清理）。"})
            @Range(min = 0, max = 3650)
            @Default("90") int auditRetentionDays,
            @Comment({"后台常规维护清理间隔（分钟）。"})
            @Range(min = 5, max = 1440)
            @Default("60") int housekeepingIntervalMinutes,
            @Comment({"数据库自动 JSON 快照备份间隔（分钟；设为 0 关闭自动备份）。"})
            @Range(min = 0, max = 43200)
            @Default("0") int autoBackupIntervalMinutes,
            @Comment({"backups/ 目录中最多保留的自动数据库备份份数（超出后自动删除最旧备份；0 表示不自动清理）。"})
            @Range(min = 0, max = 100)
            @Default("7") int autoBackupRetention,
            @Comment({"启动时是否异步检查 GitHub Releases 上的 AetherSky 新版本。"})
            @Default("true") boolean checkUpdates
    ) {
        public static final MaintenanceSection DEFAULTS = new MaintenanceSection(
                true, 30, 0, false, false, 5, 90, 60, 0, 7, true
        );
    }

    public record FeedbackSection(
            @Comment({"创建空岛完成时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:ui.toast.challenge_complete;0.9;1.0") SoundSpec islandCreateSound,
            @Comment({"创建空岛完成时的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
            @Default("HAPPY_VILLAGER;12;0.5;0.05") ParticleSpec islandCreateParticle,
            @Comment({"重置空岛完成时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.player.levelup;0.8;1.1") SoundSpec islandResetSound,
            @Comment({"重置空岛完成时的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
            @Default("PORTAL;16;0.6;0.05") ParticleSpec islandResetParticle,
            @Comment({"开始传送预热读秒时的提示音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:block.note_block.pling;0.6;1.2") SoundSpec teleportWarmupSound,
            @Comment({"传送成功到达目标点时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.enderman.teleport;0.7;1.0") SoundSpec teleportSuccessSound,
            @Comment({"传送预热被移动或受伤打断时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.villager.no;0.7;1.0") SoundSpec teleportCancelSound,
            @Comment({"传送成功时的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
            @Default("PORTAL;12;0.4;0.05") ParticleSpec teleportParticle,
            @Comment({"触发虚空救援时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.enderman.teleport;0.8;1.2") SoundSpec voidRescueSound,
            @Comment({"触发虚空救援时的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
            @Default("CLOUD;12;0.4;0.04") ParticleSpec voidRescueParticle,
            @Comment({"玩家因无权限被拦截时的提示音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.villager.no;0.5;1.1") SoundSpec permissionDenySound,
            @Comment({"调整空岛保护边长成功时的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
            @Default("minecraft:entity.player.levelup;0.7;1.3") SoundSpec sizeChangeSound,
            @Comment({"调整空岛保护边长成功时的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
            @Default("END_ROD;10;0.5;0.02") ParticleSpec sizeChangeParticle
    ) {
        public static final FeedbackSection DEFAULTS = new FeedbackSection(
                SoundSpec.parse("minecraft:ui.toast.challenge_complete;0.9;1.0"),
                ParticleSpec.parse("HAPPY_VILLAGER;12;0.5;0.05"),
                SoundSpec.parse("minecraft:entity.player.levelup;0.8;1.1"),
                ParticleSpec.parse("PORTAL;16;0.6;0.05"),
                SoundSpec.parse("minecraft:block.note_block.pling;0.6;1.2"),
                SoundSpec.parse("minecraft:entity.enderman.teleport;0.7;1.0"),
                SoundSpec.parse("minecraft:entity.villager.no;0.7;1.0"),
                ParticleSpec.parse("PORTAL;12;0.4;0.05"),
                SoundSpec.parse("minecraft:entity.enderman.teleport;0.8;1.2"),
                ParticleSpec.parse("CLOUD;12;0.4;0.04"),
                SoundSpec.parse("minecraft:entity.villager.no;0.5;1.1"),
                SoundSpec.parse("minecraft:entity.player.levelup;0.7;1.3"),
                ParticleSpec.parse("END_ROD;10;0.5;0.02")
        );

        public FeedbackSection {
            if (islandCreateSound == null) islandCreateSound = SoundSpec.NONE;
            if (islandCreateParticle == null) islandCreateParticle = ParticleSpec.NONE;
            if (islandResetSound == null) islandResetSound = SoundSpec.NONE;
            if (islandResetParticle == null) islandResetParticle = ParticleSpec.NONE;
            if (teleportWarmupSound == null) teleportWarmupSound = SoundSpec.NONE;
            if (teleportSuccessSound == null) teleportSuccessSound = SoundSpec.NONE;
            if (teleportCancelSound == null) teleportCancelSound = SoundSpec.NONE;
            if (teleportParticle == null) teleportParticle = ParticleSpec.NONE;
            if (voidRescueSound == null) voidRescueSound = SoundSpec.NONE;
            if (voidRescueParticle == null) voidRescueParticle = ParticleSpec.NONE;
            if (permissionDenySound == null) permissionDenySound = SoundSpec.NONE;
            if (sizeChangeSound == null) sizeChangeSound = SoundSpec.NONE;
            if (sizeChangeParticle == null) sizeChangeParticle = ParticleSpec.NONE;
        }
    }

    public record AddonSection(
            @Comment({"加载扩展插件配置时，是否在控制台输出配置校验提示。"})
            @Default("true") boolean logConfigDiagnostics
    ) {
        public static final AddonSection DEFAULTS = new AddonSection(true);
    }

    public record ThemeSection(
            @Comment({"主色调（十六进制 #RRGGBB 格式），用于标题、品牌前缀与主要高亮。"})
            @Default("#38BDF8") String primary,
            @Comment({"辅助强调色（#RRGGBB），用于标签、次级标题与关键数值。"})
            @Default("#5EEAD4") String accent,
            @Comment({"成功状态色（#RRGGBB），用于操作成功与已开启状态提示。"})
            @Default("#4ADE80") String ok,
            @Comment({"警告状态色（#RRGGBB），用于注意事项与待确认提示。"})
            @Default("#FACC15") String warn,
            @Comment({"错误状态色（#RRGGBB），用于操作失败、无权限与危险警告。"})
            @Default("#F87171") String err,
            @Comment({"弱化辅助色（#RRGGBB），用于分隔符、说明文字与次要信息。"})
            @Default("#94A3B8") String muted,
            @Comment({"指令高亮色（#RRGGBB），用于帮助列表与提示中的可执行指令。"})
            @Default("#FDE047") String cmd
    ) {
        public static final ThemeSection DEFAULTS = new ThemeSection(
                "#38BDF8", "#5EEAD4", "#4ADE80", "#FACC15", "#F87171", "#94A3B8", "#FDE047"
        );

        public ThemePalette toPalette() {
            return new ThemePalette(
                    ThemePalette.parseColor(primary, ThemePalette.DEFAULT.primary()),
                    ThemePalette.parseColor(accent, ThemePalette.DEFAULT.accent()),
                    ThemePalette.parseColor(ok, ThemePalette.DEFAULT.ok()),
                    ThemePalette.parseColor(warn, ThemePalette.DEFAULT.warn()),
                    ThemePalette.parseColor(err, ThemePalette.DEFAULT.err()),
                    ThemePalette.parseColor(muted, ThemePalette.DEFAULT.muted()),
                    ThemePalette.parseColor(cmd, ThemePalette.DEFAULT.cmd())
            );
        }
    }
}
