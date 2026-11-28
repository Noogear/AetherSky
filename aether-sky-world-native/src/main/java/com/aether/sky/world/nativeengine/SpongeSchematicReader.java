package com.aether.sky.world.nativeengine;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Zero-dependency pure-Java NBT reader/writer for Sponge Schematic v2 &amp; v3 ({@code .schem}) files,
 * supporting blocks, block entities (chests, signs, spawners, etc.), and entities.
 */
public final class SpongeSchematicReader {

    public record Voxel(int dx, int dy, int dz, String blockDataString) {
    }

    public record ParsedBlockEntity(int dx, int dy, int dz, String id, Map<String, Object> nbt) {
    }

    public record ParsedEntity(double dx, double dy, double dz, String id, Map<String, Object> nbt) {
    }

    public record ParsedSchematic(
            int version,
            int width,
            int height,
            int length,
            int offsetX,
            int offsetY,
            int offsetZ,
            String[] palette,
            List<Voxel> nonAirVoxels,
            List<ParsedBlockEntity> blockEntities,
            List<ParsedEntity> entities
    ) {
        public ParsedSchematic(
                int version,
                int width,
                int height,
                int length,
                int offsetX,
                int offsetY,
                int offsetZ,
                String[] palette,
                List<Voxel> nonAirVoxels
        ) {
            this(version, width, height, length, offsetX, offsetY, offsetZ, palette, nonAirVoxels, List.of(), List.of());
        }
    }

    private static final int TAG_END = 0;
    private static final int TAG_BYTE = 1;
    private static final int TAG_SHORT = 2;
    private static final int TAG_INT = 3;
    private static final int TAG_LONG = 4;
    private static final int TAG_FLOAT = 5;
    private static final int TAG_DOUBLE = 6;
    private static final int TAG_BYTE_ARRAY = 7;
    private static final int TAG_STRING = 8;
    private static final int TAG_LIST = 9;
    private static final int TAG_COMPOUND = 10;
    private static final int TAG_INT_ARRAY = 11;
    private static final int TAG_LONG_ARRAY = 12;

    private SpongeSchematicReader() {
    }

    public static ParsedSchematic read(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            int rootType = in.readUnsignedByte();
            if (rootType != TAG_COMPOUND) {
                throw new IOException("Invalid Sponge schematic root NBT tag: " + rootType);
            }
            readString(in); // root tag name (usually "Schematic" or "")
            @SuppressWarnings("unchecked")
            Map<String, Object> root = (Map<String, Object>) readTagPayload(in, TAG_COMPOUND);

            // Sponge v3 wraps data under "Schematic" compound sometimes; unwrap if present
            if (root.containsKey("Schematic") && root.get("Schematic") instanceof Map<?, ?> inner) {
                @SuppressWarnings("unchecked")
                Map<String, Object> unwrapped = (Map<String, Object>) inner;
                root = unwrapped;
            }

            int version = asInt(root.get("Version"), 2);
            int width = asInt(root.get("Width"), 0);
            int height = asInt(root.get("Height"), 0);
            int length = asInt(root.get("Length"), 0);

            int offsetX = 0;
            int offsetY = 0;
            int offsetZ = 0;
            if (root.get("Offset") instanceof int[] off && off.length >= 3) {
                offsetX = off[0];
                offsetY = off[1];
                offsetZ = off[2];
            } else if (root.get("Metadata") instanceof Map<?, ?> meta) {
                offsetX = asInt(meta.get("WEOffsetX"), 0);
                offsetY = asInt(meta.get("WEOffsetY"), 0);
                offsetZ = asInt(meta.get("WEOffsetZ"), 0);
            }

            Map<?, ?> paletteMap;
            byte[] blockData;
            Object rawBlockEntities;
            if (root.get("Blocks") instanceof Map<?, ?> v3Blocks) {
                // Sponge v3 layout
                paletteMap = (Map<?, ?>) v3Blocks.get("Palette");
                blockData = (byte[]) v3Blocks.get("Data");
                rawBlockEntities = v3Blocks.get("BlockEntities");
                if (rawBlockEntities == null) {
                    rawBlockEntities = root.get("BlockEntities");
                }
            } else {
                // Sponge v2 layout
                paletteMap = (Map<?, ?>) root.get("Palette");
                blockData = (byte[]) root.get("BlockData");
                rawBlockEntities = root.get("BlockEntities");
                if (rawBlockEntities == null) {
                    rawBlockEntities = root.get("TileEntities");
                }
            }

            if (paletteMap == null || blockData == null) {
                throw new IOException("Schematic missing Palette or BlockData/Data");
            }

            int maxId = 0;
            for (Object val : paletteMap.values()) {
                int id = asInt(val, 0);
                if (id > maxId) {
                    maxId = id;
                }
            }
            String[] palette = new String[maxId + 1];
            for (Map.Entry<?, ?> entry : paletteMap.entrySet()) {
                int id = asInt(entry.getValue(), -1);
                if (id >= 0 && id < palette.length) {
                    palette[id] = String.valueOf(entry.getKey());
                }
            }

            List<Voxel> voxels = new ArrayList<>();
            int idx = 0;
            int pos = 0;
            int totalVoxels = width * height * length;
            while (pos < blockData.length && idx < totalVoxels) {
                int value = 0;
                int varintLen = 0;
                while (true) {
                    if (pos >= blockData.length) {
                        throw new EOFException("Truncated varint in schematic BlockData");
                    }
                    int b = blockData[pos++] & 0xFF;
                    value |= (b & 0x7F) << (varintLen * 7);
                    varintLen++;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    if (varintLen > 5) {
                        throw new IOException("Varint exceeds 5 bytes in schematic BlockData");
                    }
                }
                int y = idx / (width * length);
                int rem = idx % (width * length);
                int z = rem / width;
                int x = rem % width;

                String blockState = value >= 0 && value < palette.length ? palette[value] : null;
                if (blockState != null && !isAirState(blockState)) {
                    voxels.add(new Voxel(x + offsetX, y + offsetY, z + offsetZ, blockState));
                }
                idx++;
            }

            List<ParsedBlockEntity> blockEntities = parseBlockEntities(rawBlockEntities, offsetX, offsetY, offsetZ);
            List<ParsedEntity> entities = parseEntities(root.get("Entities"), offsetX, offsetY, offsetZ);

            return new ParsedSchematic(
                    version, width, height, length, offsetX, offsetY, offsetZ,
                    palette, List.copyOf(voxels), blockEntities, entities
            );
        }
    }

    private static List<ParsedBlockEntity> parseBlockEntities(Object raw, int offsetX, int offsetY, int offsetZ) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<ParsedBlockEntity> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> entry)) {
                continue;
            }
            int[] pos = extractIntPos(entry.get("Pos"));
            if (pos == null) {
                continue;
            }
            Object rawId = entry.get("Id");
            if (rawId == null) {
                rawId = entry.get("id");
            }
            String id = rawId != null ? String.valueOf(rawId) : "";
            Map<String, Object> nbt = new LinkedHashMap<>();
            if (entry.get("Data") instanceof Map<?, ?> dataMap) {
                copyStringMap(dataMap, nbt);
            } else {
                for (Map.Entry<?, ?> e : entry.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    if (!"Pos".equals(k) && !"Id".equals(k)) {
                        nbt.put(k, e.getValue());
                    }
                }
            }
            out.add(new ParsedBlockEntity(pos[0] + offsetX, pos[1] + offsetY, pos[2] + offsetZ, id, Map.copyOf(nbt)));
        }
        return List.copyOf(out);
    }

    private static List<ParsedEntity> parseEntities(Object raw, int offsetX, int offsetY, int offsetZ) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<ParsedEntity> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> entry)) {
                continue;
            }
            double[] pos = extractDoublePos(entry.get("Pos"));
            if (pos == null) {
                continue;
            }
            Object rawId = entry.get("Id");
            if (rawId == null) {
                rawId = entry.get("id");
            }
            if (rawId == null && entry.get("Data") instanceof Map<?, ?> dataMap) {
                rawId = dataMap.get("id");
            }
            if (rawId == null) {
                continue;
            }
            String id = String.valueOf(rawId);
            Map<String, Object> nbt = new LinkedHashMap<>();
            if (entry.get("Data") instanceof Map<?, ?> dataMap) {
                copyStringMap(dataMap, nbt);
            } else {
                for (Map.Entry<?, ?> e : entry.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    if (!"Pos".equals(k) && !"Id".equals(k)) {
                        nbt.put(k, e.getValue());
                    }
                }
            }
            out.add(new ParsedEntity(pos[0] + offsetX, pos[1] + offsetY, pos[2] + offsetZ, id, Map.copyOf(nbt)));
        }
        return List.copyOf(out);
    }

    private static void copyStringMap(Map<?, ?> src, Map<String, Object> dst) {
        for (Map.Entry<?, ?> e : src.entrySet()) {
            dst.put(String.valueOf(e.getKey()), e.getValue());
        }
    }

    private static int[] extractIntPos(Object rawPos) {
        if (rawPos instanceof int[] arr && arr.length >= 3) {
            return arr;
        }
        if (rawPos instanceof List<?> list && list.size() >= 3) {
            return new int[]{asInt(list.get(0), 0), asInt(list.get(1), 0), asInt(list.get(2), 0)};
        }
        return null;
    }

    private static double[] extractDoublePos(Object rawPos) {
        if (rawPos instanceof List<?> list && list.size() >= 3) {
            return new double[]{
                    asDouble(list.get(0), 0.0),
                    asDouble(list.get(1), 0.0),
                    asDouble(list.get(2), 0.0)
            };
        }
        return null;
    }

    /**
     * Writes a valid Sponge Schematic v2 {@code .schem} file (used for starter island generation &amp; tests).
     */
    public static void writeSpongeV2(
            Path target,
            int width,
            int height,
            int length,
            int offsetX,
            int offsetY,
            int offsetZ,
            Map<String, Integer> palette,
            byte[] blockData
    ) throws IOException {
        writeSpongeV2(target, width, height, length, offsetX, offsetY, offsetZ, palette, blockData, List.of());
    }

    /**
     * Writes a Sponge Schematic v2 {@code .schem} file including optional {@link ParsedBlockEntity} NBT tags.
     */
    public static void writeSpongeV2(
            Path target,
            int width,
            int height,
            int length,
            int offsetX,
            int offsetY,
            int offsetZ,
            Map<String, Integer> palette,
            byte[] blockData,
            List<ParsedBlockEntity> blockEntities
    ) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(target))))) {
            out.writeByte(TAG_COMPOUND);
            writeString(out, "Schematic");

            writeIntTag(out, "Version", 2);
            writeIntTag(out, "DataVersion", 4189); // MC 1.21.4 data version
            writeShortTag(out, "Width", (short) width);
            writeShortTag(out, "Height", (short) height);
            writeShortTag(out, "Length", (short) length);
            writeIntArrayTag(out, "Offset", new int[]{offsetX, offsetY, offsetZ});
            writeIntTag(out, "PaletteMax", palette.size());

            out.writeByte(TAG_COMPOUND);
            writeString(out, "Palette");
            for (Map.Entry<String, Integer> e : palette.entrySet()) {
                writeIntTag(out, e.getKey(), e.getValue());
            }
            out.writeByte(TAG_END);

            out.writeByte(TAG_BYTE_ARRAY);
            writeString(out, "BlockData");
            out.writeInt(blockData.length);
            out.write(blockData);

            if (blockEntities != null && !blockEntities.isEmpty()) {
                out.writeByte(TAG_LIST);
                writeString(out, "BlockEntities");
                out.writeByte(TAG_COMPOUND);
                out.writeInt(blockEntities.size());
                for (ParsedBlockEntity be : blockEntities) {
                    Map<String, Object> compound = new LinkedHashMap<>();
                    compound.put("Pos", new int[]{be.dx() - offsetX, be.dy() - offsetY, be.dz() - offsetZ});
                    compound.put("Id", be.id());
                    if (be.nbt() != null) {
                        compound.putAll(be.nbt());
                    }
                    writeCompoundPayload(out, compound);
                }
            }

            out.writeByte(TAG_END);
        }
    }

    private static boolean isAirState(String blockState) {
        return blockState.equals("minecraft:air")
                || blockState.equals("minecraft:cave_air")
                || blockState.equals("minecraft:void_air");
    }

    private static int asInt(Object obj, int fallback) {
        return obj instanceof Number n ? n.intValue() : fallback;
    }

    private static double asDouble(Object obj, double fallback) {
        return obj instanceof Number n ? n.doubleValue() : fallback;
    }

    private static Object readTagPayload(DataInputStream in, int tagType) throws IOException {
        return switch (tagType) {
            case TAG_END -> null;
            case TAG_BYTE -> in.readByte();
            case TAG_SHORT -> in.readShort();
            case TAG_INT -> in.readInt();
            case TAG_LONG -> in.readLong();
            case TAG_FLOAT -> in.readFloat();
            case TAG_DOUBLE -> in.readDouble();
            case TAG_BYTE_ARRAY -> {
                int len = in.readInt();
                byte[] arr = new byte[len];
                in.readFully(arr);
                yield arr;
            }
            case TAG_STRING -> readString(in);
            case TAG_LIST -> {
                int elemType = in.readUnsignedByte();
                int len = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, len));
                for (int i = 0; i < len; i++) {
                    list.add(readTagPayload(in, elemType));
                }
                yield list;
            }
            case TAG_COMPOUND -> {
                Map<String, Object> map = new LinkedHashMap<>();
                while (true) {
                    int childType = in.readUnsignedByte();
                    if (childType == TAG_END) {
                        break;
                    }
                    String name = readString(in);
                    map.put(name, readTagPayload(in, childType));
                }
                yield map;
            }
            case TAG_INT_ARRAY -> {
                int len = in.readInt();
                int[] arr = new int[len];
                for (int i = 0; i < len; i++) {
                    arr[i] = in.readInt();
                }
                yield arr;
            }
            case TAG_LONG_ARRAY -> {
                int len = in.readInt();
                long[] arr = new long[len];
                for (int i = 0; i < len; i++) {
                    arr[i] = in.readLong();
                }
                yield arr;
            }
            default -> throw new IOException("Unknown NBT tag type: " + tagType);
        };
    }

    private static void writeCompoundPayload(DataOutputStream out, Map<?, ?> map) throws IOException {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Object val = entry.getValue();
            if (val == null) {
                continue;
            }
            int type = inferTagType(val);
            out.writeByte(type);
            writeString(out, key);
            writeTagPayload(out, type, val);
        }
        out.writeByte(TAG_END);
    }

    private static void writeTagPayload(DataOutputStream out, int type, Object val) throws IOException {
        switch (type) {
            case TAG_BYTE -> out.writeByte(((Number) val).byteValue());
            case TAG_SHORT -> out.writeShort(((Number) val).shortValue());
            case TAG_INT -> out.writeInt(((Number) val).intValue());
            case TAG_LONG -> out.writeLong(((Number) val).longValue());
            case TAG_FLOAT -> out.writeFloat(((Number) val).floatValue());
            case TAG_DOUBLE -> out.writeDouble(((Number) val).doubleValue());
            case TAG_BYTE_ARRAY -> {
                byte[] arr = (byte[]) val;
                out.writeInt(arr.length);
                out.write(arr);
            }
            case TAG_STRING -> writeString(out, String.valueOf(val));
            case TAG_LIST -> {
                List<?> list = (List<?>) val;
                if (list.isEmpty()) {
                    out.writeByte(TAG_END);
                    out.writeInt(0);
                } else {
                    int elemType = inferTagType(list.getFirst());
                    out.writeByte(elemType);
                    out.writeInt(list.size());
                    for (Object elem : list) {
                        writeTagPayload(out, elemType, elem);
                    }
                }
            }
            case TAG_COMPOUND -> writeCompoundPayload(out, (Map<?, ?>) val);
            case TAG_INT_ARRAY -> {
                int[] arr = (int[]) val;
                out.writeInt(arr.length);
                for (int i : arr) {
                    out.writeInt(i);
                }
            }
            case TAG_LONG_ARRAY -> {
                long[] arr = (long[]) val;
                out.writeInt(arr.length);
                for (long l : arr) {
                    out.writeLong(l);
                }
            }
            default -> throw new IOException("Unsupported NBT write tag type: " + type);
        }
    }

    private static int inferTagType(Object val) {
        return switch (val) {
            case Byte ignored -> TAG_BYTE;
            case Short ignored -> TAG_SHORT;
            case Integer ignored -> TAG_INT;
            case Long ignored -> TAG_LONG;
            case Float ignored -> TAG_FLOAT;
            case Double ignored -> TAG_DOUBLE;
            case byte[] ignored -> TAG_BYTE_ARRAY;
            case String ignored -> TAG_STRING;
            case List<?> ignored -> TAG_LIST;
            case Map<?, ?> ignored -> TAG_COMPOUND;
            case int[] ignored -> TAG_INT_ARRAY;
            case long[] ignored -> TAG_LONG_ARRAY;
            case Boolean ignored -> TAG_BYTE;
            default -> TAG_STRING;
        };
    }

    private static String readString(DataInputStream in) throws IOException {
        int len = in.readUnsignedShort();
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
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
