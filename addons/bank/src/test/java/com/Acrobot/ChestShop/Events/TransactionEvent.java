package com.Acrobot.ChestShop.Events;

import org.bukkit.block.Sign;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class TransactionEvent extends Event {
    private final Sign sign;
    public TransactionEvent(Sign sign) { this.sign = sign; }
    public Sign getSign() { return sign; }
    @Override public HandlerList getHandlers() { return new HandlerList(); }
}
