package com.aether.sky.hook.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * Centralizes version-aware PacketEvents entity metadata indices across MC 1.21.4 – 26.3
 * so protocol index shifts are isolated to one mapping table rather than magic numbers.
 */
public final class EntityMetadataLayout {

    public record Layout(
            int entityCustomNameIndex,
            int entityCustomNameVisibleIndex,
            int displayBillboardIndex,
            int textDisplayTextIndex
    ) {
    }

    private static final Layout LAYOUT_1_21_4_PLUS = new Layout(2, 3, 15, 23);

    private EntityMetadataLayout() {
    }

    public static Layout resolve() {
        ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();
        return resolve(version);
    }

    public static Layout resolve(@Nullable ServerVersion version) {
        // MC 1.21.4 through 26.3 share the same Entity (2, 3) and TextDisplay (15, 23) indices;
        // future shifts can add a `version.isNewerThanOrEquals(...)` branch here.
        if (version != null && version.isNewerThanOrEquals(ServerVersion.V_1_21_4)) {
            return LAYOUT_1_21_4_PLUS;
        }
        return LAYOUT_1_21_4_PLUS;
    }

    public static List<EntityData<?>> textDisplayCenter(Component text) {
        Layout layout = resolve();
        return List.of(
                new EntityData<>(layout.displayBillboardIndex(), EntityDataTypes.BYTE, (byte) 3),
                new EntityData<>(layout.textDisplayTextIndex(), EntityDataTypes.ADV_COMPONENT, text)
        );
    }

    public static List<EntityData<?>> npcDisplayName(Component displayName) {
        Layout layout = resolve();
        return List.of(
                new EntityData<>(layout.entityCustomNameIndex(), EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.of(displayName)),
                new EntityData<>(layout.entityCustomNameVisibleIndex(), EntityDataTypes.BOOLEAN, true)
        );
    }
}
