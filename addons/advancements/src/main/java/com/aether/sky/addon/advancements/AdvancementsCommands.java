package com.aether.sky.addon.advancements;

import com.aether.advancement.AdvancementUiOpener;
import com.aether.command.annotation.ExecThread;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.PlayerOnly;
import com.aether.command.annotation.Sub;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.permission.SkyPermissions;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionDefault;

final class AdvancementsCommands {
    private AdvancementsCommands() {}

    static void register(AddonContext ctx, String ownerAddonId, MessageBundle messages) {
        var handle = ctx.commandRegistry().attachPlayer(ownerAddonId,
                new PlayerHandler(ctx.api(), ownerAddonId, messages));
        ctx.onCleanup(handle::close);
    }

    public static final class PlayerHandler {
        private final AetherSkyProvider api;
        private final String ownerId;
        private final MessageBundle messages;

        PlayerHandler(AetherSkyProvider api, String ownerId, MessageBundle messages) {
            this.api = api;
            this.ownerId = ownerId;
            this.messages = messages;
        }

        @Sub(value = "challenges", aliases = {"c"}, desc = "as_advancements:cmd.challenges-desc", category = "island")
        @Perm(value = AdvancementsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @PlayerOnly
        @ExecThread(ExecThread.Policy.ENTITY)
        public void challenges(Player actor) {
            var plugin = api.plugin();
            if (!AdvancementsAddon.isQuestsEnabled(plugin)
                    || !QuestAddonSupport.openChallenges(plugin, actor, ownerId)) {
                messages.send(actor, "cmd.challenges-unavailable");
            }
        }

        @Sub(value = "quests", aliases = {"q"}, desc = "as_advancements:cmd.quests-desc", category = "island")
        @Perm(value = AdvancementsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @PlayerOnly
        @ExecThread(ExecThread.Policy.ENTITY)
        public void quests(Player actor) {
            var plugin = api.plugin();
            if (!AdvancementsAddon.isQuestsEnabled(plugin)
                    || !QuestAddonSupport.openQuests(plugin, actor)) {
                messages.send(actor, "cmd.quests-unavailable");
            }
        }

        @Sub(value = "adv", desc = "as_advancements:cmd.adv-desc", category = "island")
        @Perm(value = AdvancementsPermissions.USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @PlayerOnly
        @ExecThread(ExecThread.Policy.ENTITY)
        public void open(Player actor) {
            var ui = AdvancementUiOpener.find(api.plugin());
            if (ui == null) {
                messages.send(actor, "cmd.adv-unavailable");
                return;
            }
            ui.openForOwner(actor, ownerId);
        }
    }
}
