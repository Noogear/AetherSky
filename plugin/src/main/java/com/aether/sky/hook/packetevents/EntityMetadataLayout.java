package com.aether.sky.hook.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3f;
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
            int displayInterpDelayIndex,
            int displayTransformDurationIndex,
            int displayTranslationIndex,
            int displayScaleIndex,
            int displayLeftRotationIndex,
            int displayBillboardIndex,
            int displayBrightnessIndex,
            int displayViewRangeIndex,
            int blockDisplayStateIndex,
            int textDisplayTextIndex
    ) {
    }

    private static final int FULL_BRIGHT = (15 << 4) | (15 << 20);
    private static final Layout LAYOUT_1_21_4_PLUS = new Layout(
            2, 3,
            8, 9, 11, 12, 13,
            15, 16, 17,
            23, 23
    );

    private EntityMetadataLayout() {
    }

    public static Layout resolve() {
        ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();
        return resolve(version);
    }

    public static Layout resolve(@Nullable ServerVersion version) {
        // MC 1.21.4 through 26.3 share the same Entity and Display metadata indices.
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

    public static List<EntityData<?>> textDisplayFullBright(Component text) {
        Layout layout = resolve();
        return List.of(
                new EntityData<>(layout.displayBillboardIndex(), EntityDataTypes.BYTE, (byte) 3),
                new EntityData<>(layout.displayBrightnessIndex(), EntityDataTypes.INT, FULL_BRIGHT),
                new EntityData<>(layout.displayViewRangeIndex(), EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(layout.textDisplayTextIndex(), EntityDataTypes.ADV_COMPONENT, text)
        );
    }

    public static List<EntityData<?>> blockDisplayMetadata(
            Vector3f translation,
            Vector3f scale,
            Quaternion4f leftRotation,
            int blockStateId,
            int transformDurationTicks
    ) {
        Layout layout = resolve();
        return List.of(
                new EntityData<>(layout.displayInterpDelayIndex(), EntityDataTypes.INT, 0),
                new EntityData<>(layout.displayTransformDurationIndex(), EntityDataTypes.INT, transformDurationTicks),
                new EntityData<>(layout.displayTranslationIndex(), EntityDataTypes.VECTOR3F, translation),
                new EntityData<>(layout.displayScaleIndex(), EntityDataTypes.VECTOR3F, scale),
                new EntityData<>(layout.displayLeftRotationIndex(), EntityDataTypes.QUATERNION, leftRotation),
                new EntityData<>(layout.displayBrightnessIndex(), EntityDataTypes.INT, FULL_BRIGHT),
                new EntityData<>(layout.displayViewRangeIndex(), EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(layout.blockDisplayStateIndex(), EntityDataTypes.BLOCK_STATE, blockStateId)
        );
    }

    public static List<EntityData<?>> blockDisplayTransformUpdate(
            Vector3f translation,
            Quaternion4f leftRotation,
            int transformDurationTicks
    ) {
        Layout layout = resolve();
        return List.of(
                new EntityData<>(layout.displayInterpDelayIndex(), EntityDataTypes.INT, 0),
                new EntityData<>(layout.displayTransformDurationIndex(), EntityDataTypes.INT, transformDurationTicks),
                new EntityData<>(layout.displayTranslationIndex(), EntityDataTypes.VECTOR3F, translation),
                new EntityData<>(layout.displayLeftRotationIndex(), EntityDataTypes.QUATERNION, leftRotation)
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
