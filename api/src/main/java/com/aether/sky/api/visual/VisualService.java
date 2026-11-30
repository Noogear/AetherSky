package com.aether.sky.api.visual;

public interface VisualService {

    HologramService holograms();

    NpcService npcs();

    BorderService borders();

    default DisplayOverlayService overlays() {
        return DisplayOverlayService.NOOP;
    }
}
