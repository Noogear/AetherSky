package com.aether.sky.api.blueprint;

import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import org.bukkit.World;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * Pluggable schematic format parser/paster SPI for custom blueprint formats alongside Sponge {@code .schem}.
 */
public interface SchematicParser {

    String id();

    boolean supports(Path file);

    CompletableFuture<PasteResult> paste(
            Path file,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    );
}
