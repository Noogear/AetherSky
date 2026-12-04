package com.aether.sky.addon.blueprints;

import com.aether.sky.api.world.WorldEditEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HologramCullTest {

    @Test
    void cullSurfaceBlocksRemovesInteriorAndDownsamples() {
        List<WorldEditEngine.PreviewBlock> cube = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    cube.add(new WorldEditEngine.PreviewBlock(x, y, z, "minecraft:stone"));
                }
            }
        }
        assertEquals(27, cube.size());

        List<WorldEditEngine.PreviewBlock> surface = BlueprintServiceImpl.cullSurfaceBlocks(cube, 100);
        assertEquals(26, surface.size());
        assertTrue(surface.stream().noneMatch(b -> b.dx() == 1 && b.dy() == 1 && b.dz() == 1));

        List<WorldEditEngine.PreviewBlock> sampled = BlueprintServiceImpl.cullSurfaceBlocks(cube, 10);
        assertEquals(10, sampled.size());

        assertTrue(BlueprintServiceImpl.cullSurfaceBlocks(List.of(), 10).isEmpty());
    }
}
