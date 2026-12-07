package com.aether.sky.core.grid;

public final class NoAvailableSlotException extends RuntimeException {
    public NoAvailableSlotException(int maxSkip) {
        super("No available island slot within " + maxSkip + " skipped slots");
    }
}
