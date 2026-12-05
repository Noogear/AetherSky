package com.ghostchu.quickshop.api.event.economy;

import org.bukkit.Location;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class ShopSuccessPurchaseEvent extends Event {
    private final Shop shop;
    private final boolean cancelled;
    public ShopSuccessPurchaseEvent(Location location, boolean cancelled) {
        this.shop = new Shop(location);
        this.cancelled = cancelled;
    }
    public Shop getShop() { return shop; }
    public boolean isCancelled() { return cancelled; }
    @Override public HandlerList getHandlers() { return new HandlerList(); }

    public record Shop(Location getLocation) {
        public Location bukkitLocation() { return getLocation; }
    }
}
