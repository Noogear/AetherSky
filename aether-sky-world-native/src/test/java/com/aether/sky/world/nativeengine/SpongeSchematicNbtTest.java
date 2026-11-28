package com.aether.sky.world.nativeengine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SpongeSchematicNbtTest {

    @Test
    void spongeV2RoundTripsBlockEntitiesChestSignAndSpawner(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("nbt_test.schem");
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        palette.put("minecraft:chest", 1);
        palette.put("minecraft:oak_sign", 2);
        palette.put("minecraft:spawner", 3);

        // 3x1x1 schematic
        byte[] data = new byte[]{1, 2, 3};

        Map<String, Object> item0 = new LinkedHashMap<>();
        item0.put("Slot", (byte) 0);
        item0.put("id", "minecraft:lava_bucket");
        item0.put("count", 1);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("Slot", (byte) 1);
        item1.put("id", "minecraft:ice");
        item1.put("count", 2);

        var chestBe = new SpongeSchematicReader.ParsedBlockEntity(
                -1, 0, 0, "minecraft:chest", Map.of("Items", List.of(item0, item1))
        );
        var signBe = new SpongeSchematicReader.ParsedBlockEntity(
                0, 0, 0, "minecraft:sign",
                Map.of("front_text", Map.of("messages", List.of("\"Welcome\"", "\"Line 2\"")))
        );
        var spawnerBe = new SpongeSchematicReader.ParsedBlockEntity(
                1, 0, 0, "minecraft:mob_spawner",
                Map.of("SpawnData", Map.of("entity", Map.of("id", "minecraft:pig")))
        );

        SpongeSchematicReader.writeSpongeV2(
                file, 3, 1, 1, -1, 0, 0, palette, data,
                List.of(chestBe, signBe, spawnerBe)
        );

        SpongeSchematicReader.ParsedSchematic parsed = SpongeSchematicReader.read(file);
        assertEquals(3, parsed.nonAirVoxels().size());
        assertEquals(3, parsed.blockEntities().size());

        var parsedChest = parsed.blockEntities().get(0);
        assertEquals(-1, parsedChest.dx());
        assertEquals("minecraft:chest", parsedChest.id());
        assertInstanceOf(List.class, parsedChest.nbt().get("Items"));
        List<?> items = (List<?>) parsedChest.nbt().get("Items");
        assertEquals(2, items.size());

        var parsedSign = parsed.blockEntities().get(1);
        assertEquals(0, parsedSign.dx());
        assertEquals("Welcome", NativeFoliaWorldEngine.extractPlainSignText("\"Welcome\""));
        assertEquals("Hello", NativeFoliaWorldEngine.extractPlainSignText("{\"text\":\"Hello\"}"));

        var parsedSpawner = parsed.blockEntities().get(2);
        assertEquals(1, parsedSpawner.dx());
        assertEquals("minecraft:mob_spawner", parsedSpawner.id());
    }

    @Test
    void spongeV3BlockEntitiesAndEntitiesParseCleanly(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("v3_test.schem");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
            out.writeByte(10); // TAG_COMPOUND
            writeStr(out, "");

            out.writeByte(10); // Schematic wrapper
            writeStr(out, "Schematic");
            writeInt(out, "Version", 3);
            writeShort(out, "Width", (short) 1);
            writeShort(out, "Height", (short) 1);
            writeShort(out, "Length", (short) 1);
            writeIntArr(out, "Offset", new int[]{0, 0, 0});

            out.writeByte(10); // Blocks
            writeStr(out, "Blocks");
            out.writeByte(10); // Palette
            writeStr(out, "Palette");
            writeInt(out, "minecraft:chest", 0);
            out.writeByte(0);
            out.writeByte(7); // Data byte array
            writeStr(out, "Data");
            out.writeInt(1);
            out.writeByte(0);

            // Blocks.BlockEntities
            out.writeByte(9);
            writeStr(out, "BlockEntities");
            out.writeByte(10);
            out.writeInt(1);
            writeIntArr(out, "Pos", new int[]{0, 0, 0});
            writeStrTag(out, "Id", "minecraft:chest");
            out.writeByte(10);
            writeStr(out, "Data");
            writeStrTag(out, "CustomName", "\"Starter\"");
            out.writeByte(0);
            out.writeByte(0);

            out.writeByte(0); // end Blocks

            // Entities list
            out.writeByte(9);
            writeStr(out, "Entities");
            out.writeByte(10);
            out.writeInt(1);
            out.writeByte(9); // Pos list of double
            writeStr(out, "Pos");
            out.writeByte(6);
            out.writeInt(3);
            out.writeDouble(0.5);
            out.writeDouble(1.0);
            out.writeDouble(0.5);
            writeStrTag(out, "Id", "minecraft:cow");
            out.writeByte(0);

            out.writeByte(0); // end Schematic
            out.writeByte(0); // end root
        }

        SpongeSchematicReader.ParsedSchematic parsed = SpongeSchematicReader.read(file);
        assertEquals(3, parsed.version());
        assertEquals(1, parsed.blockEntities().size());
        assertEquals("\"Starter\"", parsed.blockEntities().getFirst().nbt().get("CustomName"));
        assertEquals(1, parsed.entities().size());
        assertEquals("minecraft:cow", parsed.entities().getFirst().id());
        assertEquals(0.5, parsed.entities().getFirst().dx());
    }

    private static void writeStr(DataOutputStream out, String s) throws Exception {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(b.length);
        out.write(b);
    }

    private static void writeStrTag(DataOutputStream out, String k, String v) throws Exception {
        out.writeByte(8);
        writeStr(out, k);
        writeStr(out, v);
    }

    private static void writeShort(DataOutputStream out, String k, short v) throws Exception {
        out.writeByte(2);
        writeStr(out, k);
        out.writeShort(v);
    }

    private static void writeInt(DataOutputStream out, String k, int v) throws Exception {
        out.writeByte(3);
        writeStr(out, k);
        out.writeInt(v);
    }

    private static void writeIntArr(DataOutputStream out, String k, int[] arr) throws Exception {
        out.writeByte(11);
        writeStr(out, k);
        out.writeInt(arr.length);
        for (int i : arr) {
            out.writeInt(i);
        }
    }
}
