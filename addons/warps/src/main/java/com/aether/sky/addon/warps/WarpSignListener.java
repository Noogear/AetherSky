package com.aether.sky.addon.warps;

import com.aether.text.SafeMiniMessage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.UUID;

final class WarpSignListener implements Listener {
    private static final org.bukkit.NamespacedKey WARP_ID = WarpService.key("warp_id");
    private final WarpService service;

    WarpSignListener(WarpService service) { this.service = service; }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void write(SignChangeEvent event) {
        var config = service.config().signs();
        if (!config.enabled() || !config.headerTrigger().equalsIgnoreCase(SafeMiniMessage.plainText(event.line(0)).strip())) return;
        var player = event.getPlayer();
        if (!player.hasPermission(WarpsPermissions.SIGN_CREATE)) {
            event.setCancelled(true);
            service.messages().send(player, "warps.no-permission");
            return;
        }
        String name = SafeMiniMessage.plainText(event.line(1)).strip();
        String owner = SafeMiniMessage.plainText(event.line(2)).strip();
        var own = service.own(player);
        WarpRecord target = owner.isEmpty() ? own == null ? null : service.find(own.id(), name) : service.named(owner, name);
        if (target == null || (own == null || !target.islandId().equals(own.id())) && !target.isPublic() && !service.api().isBypassing(player)) {
            event.setCancelled(true);
            service.messages().send(player, "warps.not-found-v2");
            return;
        }
        var row = service.directory().row(target);
        List<Component> lines = List.of(WarpDialogs.text(service, player, "sign-header"), Component.text(target.name()),
                Component.text(row.owner(), net.kyori.adventure.text.format.NamedTextColor.GRAY), fee(player, target));
        List<String> expectedPlain = lines.stream().map(SafeMiniMessage::plainText).toList();
        for (int i = 0; i < lines.size(); i++) event.line(i, lines.get(i));
        var block = event.getBlock();
        Side side = event.getSide();
        service.scheduler().runAtLocationLater(block.getLocation(), () -> {
            if (service.closed() || event.isCancelled() || !(block.getState() instanceof Sign sign)) return;
            if (!samePlainLines(sign.getSide(side).lines(), expectedPlain)) return;
            sign.getPersistentDataContainer().set(WARP_ID, PersistentDataType.STRING, target.id().toString());
            sign.setWaxed(true);
            if (side == Side.BACK) for (int i = 0; i < lines.size(); i++) sign.getSide(Side.FRONT).line(i, lines.get(i));
            sign.update();
        }, 1);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void use(PlayerInteractEvent event) {
        if (!service.config().signs().enabled() || event.getHand() != EquipmentSlot.HAND
                || event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null
                || !(event.getClickedBlock().getState() instanceof Sign sign)) return;
        String rawId = sign.getPersistentDataContainer().get(WARP_ID, PersistentDataType.STRING);
        if (rawId == null) return;
        event.setCancelled(true);
        UUID id;
        try { id = UUID.fromString(rawId); }
        catch (IllegalArgumentException ex) { return; }
        var player = event.getPlayer();
        if (!player.hasPermission(WarpsPermissions.SIGN_USE)) {
            service.messages().send(player, "warps.no-permission");
            return;
        }
        WarpRecord warp = service.get(id);
        if (warp != null) {
            var front = sign.getSide(Side.FRONT);
            Component name = Component.text(warp.name());
            Component price = fee(player, warp);
            if (!SafeMiniMessage.plainText(name).equals(SafeMiniMessage.plainText(front.line(1)))
                    || !SafeMiniMessage.plainText(price).equals(SafeMiniMessage.plainText(front.line(3)))) {
                front.line(1, name);
                front.line(3, price);
                sign.update();
            }
        }
        service.teleports().requestTeleport(player, id, null, TeleportSource.SIGN);
    }

    private static boolean samePlainLines(List<Component> actual, List<String> expectedPlain) {
        if (actual == null || actual.size() != expectedPlain.size()) return false;
        for (int i = 0; i < expectedPlain.size(); i++) {
            if (!expectedPlain.get(i).equals(SafeMiniMessage.plainText(actual.get(i)))) return false;
        }
        return true;
    }

    private Component fee(org.bukkit.entity.Player player, WarpRecord warp) {
        if (warp.isFree() || !service.config().economy().visitFee().enabled()) return WarpDialogs.text(service, player, "sign-free");
        return service.messages().render(player.locale(), "warps.sign-fee",
                Placeholder.unparsed("cost", service.api().economy().formatScaled(warp.visitCostScaled())));
    }
}
