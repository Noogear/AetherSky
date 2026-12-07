package com.aether.sky.addon.maps;

import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.SkyPermissions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionDefault;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * {@code AS-Maps} modular addon rendering island protection rectangles onto BlueMap and exposing
 * a native Minecraft Cartography Table live map preview via Sparrow UI ({@code /is island map}).
 */
public final class MapsAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<MapsConfig> configHandle;
    private MessageBundle messages;
    private @Nullable BlueMapHook blueMapHook;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(MapsConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());
        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_maps", messages));
        reconcileBlueMap(ctx);
        ctx.onCleanup(ctx.commandRegistry().attachGameMode(null, "as_maps", new MapPreviewCommands(ctx)));
    }

    public final class MapPreviewCommands {
        private final AddonContext ctx;

        MapPreviewCommands(AddonContext ctx) {
            this.ctx = ctx;
        }

        @Sub(value = "island map", category = "island", desc = "as_maps:maps.cmd-preview")
        @Perm(value = SkyPermissions.PLAYER_INFO, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int openMapPreview(Player player, GameModeAddon mode) {
            Island island = ctx.api().spatial().getIslandByMember(player.getUniqueId(), mode.gameModeId())
                    .or(() -> ctx.api().spatial().getCurrentIslandOf(player.getUniqueId()))
                    .orElse(null);
            if (island == null) {
                messages.send(player, "maps.no-island");
                return 0;
            }
            UiMountService ui = ctx.api().services().find(UiMountService.class).orElse(null);
            if (ui == null) {
                messages.send(player, "maps.ui-unavailable");
                return 0;
            }
            openCartographyFor(ui, player, island, 1);
            return 1;
        }

        private void openCartographyFor(UiMountService ui, Player player, Island island, int zoom) {
            byte[] pixels = renderIslandMapPixels(island, player, zoom);
            String islandName = island.identity().name() != null ? island.identity().name() : island.id().toString().substring(0, 8);
            java.util.Locale locale = messages.resolveLocale(player);
            Component title = messages.render(locale, "maps.title",
                    Placeholder.unparsed("island", islandName),
                    Placeholder.unparsed("zoom", String.valueOf(zoom)));
            Component info = messages.render(locale, "maps.info",
                    Placeholder.unparsed("x", String.valueOf(island.geometry().centerX())),
                    Placeholder.unparsed("z", String.valueOf(island.geometry().centerZ())),
                    Placeholder.unparsed("size", String.valueOf(island.geometry().sizeChunks())),
                    Placeholder.unparsed("blocks", String.valueOf(island.geometry().sizeBlocks())));
            ui.openCartographyPreview(player, title, pixels, info,
                    () -> openCartographyFor(ui, player, island, zoom == 1 ? 2 : 1));
        }

        private byte[] renderIslandMapPixels(Island island, Player player, int zoom) {
            byte[] pixels = new byte[128 * 128];
            Arrays.fill(pixels, (byte) 48); // Ocean/void dark blue tone
            var geometry = island.geometry();
            double halfSize = geometry.sizeBlocks() / 2.0;
            var position = player.getLocation();
            int halfSpan = Math.min(60, Math.max(12, (int) Math.round(48.0 / zoom)));
            int min = 64 - halfSpan;
            int max = 64 + halfSpan;
            for (int y = min; y <= max; y++) {
                for (int x = min; x <= max; x++) {
                    boolean border = (x == min || x == max || y == min || y == max);
                    pixels[y * 128 + x] = border ? (byte) 18 : (byte) 7; // Gold border, emerald interior
                }
            }
            // Mark the border center and the player relative to it.
            pixels[64 * 128 + 64] = (byte) 114;
            int dx = (int) Math.round(((position.getX() - geometry.borderCenterX()) / halfSize) * halfSpan);
            int dz = (int) Math.round(((position.getZ() - geometry.borderCenterZ()) / halfSize) * halfSpan);
            int px = Math.clamp(64 + dx, 0, 127);
            int pz = Math.clamp(64 + dz, 0, 127);
            pixels[pz * 128 + px] = (byte) 16; // Bright red marker for viewer
            return pixels;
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
        if (context != null) {
            reconcileBlueMap(context);
        }
    }

    @Override
    public void onDisable() {
        if (blueMapHook != null) {
            blueMapHook.close();
            blueMapHook = null;
        }
    }

    private void reconcileBlueMap(AddonContext ctx) {
        MapsConfig cfg = effectiveConfig();
        if (cfg.blueMapEnabled() && isBlueMapPresent()) {
            if (blueMapHook == null) {
                try {
                    BlueMapHook hook = new BlueMapHook(ctx.api(), this::effectiveConfig);
                    hook.install();
                    ctx.registerListener(hook);
                    ctx.onCleanup(hook);
                    this.blueMapHook = hook;
                    ctx.logger().info("AS-Maps enabled BlueMap island boundary markers ({}).",
                            cfg.effectiveBlueMapMarkerSetLabel());
                } catch (Throwable ex) {
                    ctx.logger().warn("BlueMap hook skipped: {}", ex.getMessage());
                }
            } else {
                blueMapHook.refreshAll();
            }
        } else if (blueMapHook != null) {
            blueMapHook.close();
            blueMapHook = null;
        }
    }

    public MapsConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : MapsConfig.DEFAULTS;
    }

    private static boolean isBlueMapPresent() {
        try {
            Class.forName("de.bluecolored.bluemap.api.BlueMapAPI", false, MapsAddon.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
