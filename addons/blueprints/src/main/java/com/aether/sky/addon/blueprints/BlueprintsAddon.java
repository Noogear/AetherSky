package com.aether.sky.addon.blueprints;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * {@code AS-Blueprints} modular addon providing multi-blueprint selection, schematic capture/pasting tools,
 * holographic/ghost-block previews, and pre-creation/reset {@link ActionHintRegistry} previews.
 */
public final class BlueprintsAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<BlueprintsConfig> configHandle;
    private MessageBundle messages;
    private BlueprintServiceImpl blueprintService;
    private SchematicCaptureService captureService;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(BlueprintsConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());

        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_blueprints", messages));

        this.blueprintService = new BlueprintServiceImpl(
                ctx.api(),
                ctx.dataFolder(),
                () -> configHandle != null ? configHandle.get() : BlueprintsConfig.DEFAULTS,
                messages
        );
        this.captureService = new SchematicCaptureService(
                ctx.api(),
                ctx.dataFolder(),
                () -> configHandle != null ? configHandle.get() : BlueprintsConfig.DEFAULTS,
                messages
        );

        blueprintService.syncFromAddons();
        ctx.registerService(BlueprintService.class, blueprintService, ServicePriority.NORMAL);
        ctx.registerListener(blueprintService);
        ctx.registerListener(captureService);
        ctx.registerListener(new BlueprintBridgeListener(
                ctx.api(),
                blueprintService,
                () -> configHandle != null ? configHandle.get() : BlueprintsConfig.DEFAULTS
        ));

        ctx.onCleanup(() -> {
            blueprintService.stopAllPreviews();
            captureService.stopAllDisplays();
        });

        registerActionHints(ctx);
        BlueprintCommands.registerAll(
                ctx.description().id(),
                ctx.api(),
                messages,
                blueprintService,
                captureService,
                () -> configHandle != null ? configHandle.get() : BlueprintsConfig.DEFAULTS
        );

        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            BlueprintUiIntegration.register(ctx, messages);
        }
    }

    @Override
    public void onReady() {
        if (blueprintService != null) {
            blueprintService.syncFromAddons();
        }
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (blueprintService != null) {
            blueprintService.syncFromAddons();
        }
    }

    @Override
    public void onDisable() {
        if (blueprintService != null) {
            blueprintService.stopAllPreviews();
        }
        if (captureService != null) {
            captureService.stopAllDisplays();
        }
    }

    private void registerActionHints(AddonContext ctx) {
        ActionHintRegistry.HintProvider provider = ac -> evaluateBlueprintHint(ctx, ac);
        ctx.registerActionHint(ActionHintRegistry.CREATE_ISLAND, provider);
        ctx.registerActionHint(ActionHintRegistry.RESET_ISLAND, provider);
    }

    private @Nullable ActionHintRegistry.ActionHint evaluateBlueprintHint(
            AddonContext ctx,
            ActionHintRegistry.ActionContext ac
    ) {
        GameModeAddon gm = ac.gameMode();
        Island island = ac.island();
        if (gm == null && island != null) {
            gm = ctx.api().addons().getGameMode(island.gameModeId()).orElse(null);
        }
        if (gm == null || !gm.supportsBlueprints()) {
            return null;
        }
        Object rawId = ac.params().get("blueprint");
        String bpId = rawId != null ? String.valueOf(rawId) : null;
        Optional<BlueprintBundle> bundleOpt = blueprintService.getBundle(gm.gameModeId(), bpId);
        if (bundleOpt.isEmpty()) {
            return null;
        }
        BlueprintBundle b = bundleOpt.get();
        if (b.maxUses() > 0 && ac.player() != null && !ac.player().hasPermission(SkyPermissions.BYPASS_BLUEPRINTS)) {
            int used = ctx.api().players().meta(ac.player().getUniqueId())
                    .getOrDefault(BlueprintBridgeListener.usageMetaKey(gm.gameModeId(), b.id()), 0);
            boolean exhausted = used >= b.maxUses();
            return new ActionHintRegistry.ActionHint(
                    ctx.description().id(),
                    null,
                    null,
                    null,
                    messages.render(ac.player().locale(), exhausted ? "blueprint.hint-uses-exhausted" : "blueprint.hint-uses",
                            Placeholder.unparsed("used", String.valueOf(used)),
                            Placeholder.unparsed("max", String.valueOf(b.maxUses()))),
                    exhausted
            );
        }
        return null;
    }
}
