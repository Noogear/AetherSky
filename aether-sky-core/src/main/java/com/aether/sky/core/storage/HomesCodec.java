package com.aether.sky.core.storage;

import com.aether.sky.api.island.IslandPoint;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Compact binary codec for island home points ({@code Map<String, IslandPoint>}).
 */
final class HomesCodec {

    private HomesCodec() {
    }

    static byte[] encode(Map<String, IslandPoint> homes) {
        if (homes == null || homes.isEmpty()) {
            return new byte[0];
        }
        int total = 4;
        for (Map.Entry<String, IslandPoint> e : homes.entrySet()) {
            byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
            byte[] worldBytes = e.getValue().worldName().getBytes(StandardCharsets.UTF_8);
            total += 4 + nameBytes.length + 4 + worldBytes.length + 32;
        }
        ByteBuffer buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(homes.size());
        for (Map.Entry<String, IslandPoint> e : homes.entrySet()) {
            byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
            IslandPoint p = e.getValue();
            byte[] worldBytes = p.worldName().getBytes(StandardCharsets.UTF_8);
            buf.putInt(nameBytes.length);
            buf.put(nameBytes);
            buf.putInt(worldBytes.length);
            buf.put(worldBytes);
            buf.putDouble(p.x());
            buf.putDouble(p.y());
            buf.putDouble(p.z());
            buf.putFloat(p.yaw());
            buf.putFloat(p.pitch());
        }
        return buf.array();
    }

    static Map<String, IslandPoint> decode(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            return Map.of();
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int count = buf.getInt();
        Map<String, IslandPoint> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count && buf.remaining() >= 40; i++) {
            int nameLen = buf.getInt();
            byte[] nameBytes = new byte[nameLen];
            buf.get(nameBytes);
            int worldLen = buf.getInt();
            byte[] worldBytes = new byte[worldLen];
            buf.get(worldBytes);
            double x = buf.getDouble();
            double y = buf.getDouble();
            double z = buf.getDouble();
            float yaw = buf.getFloat();
            float pitch = buf.getFloat();
            out.put(new String(nameBytes, StandardCharsets.UTF_8),
                    new IslandPoint(new String(worldBytes, StandardCharsets.UTF_8), x, y, z, yaw, pitch));
        }
        return out;
    }
}
