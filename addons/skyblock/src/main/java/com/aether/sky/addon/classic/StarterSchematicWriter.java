package com.aether.sky.addon.classic;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Generates a valid Sponge Schematic v2 ({@code .schem}) starter Skyblock island if none exists on disk yet.
 */
final class StarterSchematicWriter {

    private static final int TAG_END = 0;
    private static final int TAG_SHORT = 2;
    private static final int TAG_INT = 3;
    private static final int TAG_BYTE_ARRAY = 7;
    private static final int TAG_COMPOUND = 10;
    private static final int TAG_INT_ARRAY = 11;

    private StarterSchematicWriter() {
    }

    static void ensureStarterSchematic(Path target) throws IOException {
        ensureStarterSchematic(target, org.bukkit.Material.BEDROCK);
    }

    static void ensureStarterSchematic(Path target, @org.jetbrains.annotations.Nullable org.bukkit.Material anchorBlock) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        String anchorKey = anchorBlock != null && (org.bukkit.Bukkit.getServer() == null || anchorBlock.isBlock())
                ? "minecraft:" + anchorBlock.name().toLowerCase(java.util.Locale.ROOT)
                : "minecraft:bedrock";
        int width = 5;
        int height = 7;
        int length = 5;
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        palette.put(anchorKey, 1);
        palette.put("minecraft:dirt", 2);
        palette.put("minecraft:grass_block[snowy=false]", 3);
        palette.put("minecraft:oak_log[axis=y]", 4);
        palette.put("minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]", 5);

        byte[] data = new byte[width * height * length];
        // Layer y=0: bedrock at center (2,0,2), dirt around 3x3
        set(data, width, length, 2, 0, 2, 1);
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                if (!(x == 2 && z == 2)) {
                    set(data, width, length, x, 0, z, 2);
                }
                set(data, width, length, x, 1, z, 2);
                set(data, width, length, x, 2, z, 3);
            }
        }
        // Oak tree trunk on corner (1, 3..5, 1) + canopy
        set(data, width, length, 1, 3, 1, 4);
        set(data, width, length, 1, 4, 1, 4);
        set(data, width, length, 1, 5, 1, 4);
        for (int x = 0; x <= 2; x++) {
            for (int z = 0; z <= 2; z++) {
                if (!(x == 1 && z == 1)) {
                    set(data, width, length, x, 5, z, 5);
                }
                set(data, width, length, x, 6, z, 5);
            }
        }

        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(target))))) {
            out.writeByte(TAG_COMPOUND);
            writeString(out, "Schematic");
            writeIntTag(out, "Version", 2);
            writeIntTag(out, "DataVersion", 4189);
            writeShortTag(out, "Width", (short) width);
            writeShortTag(out, "Height", (short) height);
            writeShortTag(out, "Length", (short) length);
            writeIntArrayTag(out, "Offset", new int[]{-2, -3, -2});
            writeIntTag(out, "PaletteMax", palette.size());

            out.writeByte(TAG_COMPOUND);
            writeString(out, "Palette");
            for (var e : palette.entrySet()) {
                writeIntTag(out, e.getKey(), e.getValue());
            }
            out.writeByte(TAG_END);

            out.writeByte(TAG_BYTE_ARRAY);
            writeString(out, "BlockData");
            out.writeInt(data.length);
            out.write(data);
            out.writeByte(TAG_END);
        }
    }

    static void ensureNetherStarterSchematic(Path target) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        int width = 3;
        int height = 3;
        int length = 3;
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        palette.put("minecraft:netherrack", 1);
        palette.put("minecraft:glowstone", 2);
        byte[] data = new byte[width * height * length];
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                set(data, width, length, x, 0, z, 1);
            }
        }
        set(data, width, length, 1, 1, 1, 2);
        writeSimpleSchem(target, width, height, length, -1, -1, -1, palette, data);
    }

    static void ensureEndStarterSchematic(Path target) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        int width = 3;
        int height = 3;
        int length = 3;
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        palette.put("minecraft:end_stone", 1);
        palette.put("minecraft:obsidian", 2);
        byte[] data = new byte[width * height * length];
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                set(data, width, length, x, 0, z, 1);
            }
        }
        set(data, width, length, 1, 0, 1, 2);
        writeSimpleSchem(target, width, height, length, -1, -1, -1, palette, data);
    }

    private static void writeSimpleSchem(
            Path target,
            int width,
            int height,
            int length,
            int offsetX,
            int offsetY,
            int offsetZ,
            Map<String, Integer> palette,
            byte[] data
    ) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(target))))) {
            out.writeByte(TAG_COMPOUND);
            writeString(out, "Schematic");
            writeIntTag(out, "Version", 2);
            writeIntTag(out, "DataVersion", 4189);
            writeShortTag(out, "Width", (short) width);
            writeShortTag(out, "Height", (short) height);
            writeShortTag(out, "Length", (short) length);
            writeIntArrayTag(out, "Offset", new int[]{offsetX, offsetY, offsetZ});
            writeIntTag(out, "PaletteMax", palette.size());

            out.writeByte(TAG_COMPOUND);
            writeString(out, "Palette");
            for (var e : palette.entrySet()) {
                writeIntTag(out, e.getKey(), e.getValue());
            }
            out.writeByte(TAG_END);

            out.writeByte(TAG_BYTE_ARRAY);
            writeString(out, "BlockData");
            out.writeInt(data.length);
            out.write(data);
            out.writeByte(TAG_END);
        }
    }

    private static void set(byte[] data, int w, int l, int x, int y, int z, int id) {
        data[(y * w * l) + (z * w) + x] = (byte) id;
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static void writeShortTag(DataOutputStream out, String name, short val) throws IOException {
        out.writeByte(TAG_SHORT);
        writeString(out, name);
        out.writeShort(val);
    }

    private static void writeIntTag(DataOutputStream out, String name, int val) throws IOException {
        out.writeByte(TAG_INT);
        writeString(out, name);
        out.writeInt(val);
    }

    private static void writeIntArrayTag(DataOutputStream out, String name, int[] val) throws IOException {
        out.writeByte(TAG_INT_ARRAY);
        writeString(out, name);
        out.writeInt(val.length);
        for (int i : val) {
            out.writeInt(i);
        }
    }
}
