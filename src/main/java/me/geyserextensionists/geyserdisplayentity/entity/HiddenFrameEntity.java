package me.geyserextensionists.geyserdisplayentity.entity;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.ItemFrameEntity;
import org.geysermc.mcprotocollib.protocol.data.game.entity.object.Direction;

import java.lang.reflect.Field;

/**
 * SkyHand: an invisible Java item frame shows only its item. Bedrock draws an item frame as a block and has no invisible
 * one, so an invisible frame (normal or glowing) is drawn as Bedrock's glow frame, which the server's resource pack
 * makes transparent, and a visible glow frame as a normal frame (it loses its glow, it keeps its border).
 */
public class HiddenFrameEntity extends ItemFrameEntity {

    private static final Field CHANGED;
    private static final Field CACHED_TAG;
    private static final Field POSITION;

    static {
        try {
            CHANGED = ItemFrameEntity.class.getDeclaredField("changed");
            CACHED_TAG = ItemFrameEntity.class.getDeclaredField("cachedTag");
            POSITION = ItemFrameEntity.class.getDeclaredField("bedrockPosition");
            CHANGED.setAccessible(true);
            CACHED_TAG.setAccessible(true);
            POSITION.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private Direction direction = Direction.SOUTH;
    private boolean hidden;

    public HiddenFrameEntity(EntitySpawnContext context) {
        super(context);
    }

    @Override
    public void setDirection(Direction direction) {
        this.direction = direction;
        super.setDirection(direction);
    }

    @Override
    protected void setInvisible(boolean value) {
        super.setInvisible(value);
        if (hidden == value) return;
        hidden = value;
        set(CHANGED, true);
        if (valid) updateBlock(false);
    }

    @Override
    public void updateBlock(boolean force) {
        if (!(boolean) get(CHANGED) && !force) return;
        Vector3i at = (Vector3i) get(POSITION);

        UpdateBlockPacket block = new UpdateBlockPacket();
        block.setDataLayer(0);
        block.setBlockPosition(at);
        block.setDefinition(frameBlock());
        block.getFlags().add(UpdateBlockPacket.Flag.PRIORITY);
        block.getFlags().add(UpdateBlockPacket.Flag.NETWORK);
        block.getFlags().add(UpdateBlockPacket.Flag.NEIGHBORS);
        session.sendUpstreamPacket(block);

        NbtMap tag = (NbtMap) get(CACHED_TAG);
        if (tag == null) {
            tag = NbtMap.builder().putInt("x", at.getX()).putInt("y", at.getY()).putInt("z", at.getZ())
                    .putByte("isMovable", (byte) 1).build();
        }
        BlockEntityDataPacket data = new BlockEntityDataPacket();
        data.setBlockPosition(at);
        // The block entity has to match the block: Bedrock ignores an ItemFrame entity on a glow frame block
        data.setData(tag.toBuilder().putString("id", hidden ? "GlowItemFrame" : "ItemFrame").build());
        session.sendUpstreamPacket(data);

        set(CHANGED, false);
    }

    private BlockDefinition frameBlock() {
        NbtMap states = NbtMap.builder()
                .putInt("facing_direction", direction.ordinal())
                .putByte("item_frame_map_bit", (byte) 0)
                .putByte("item_frame_photo_bit", (byte) 0)
                .build();
        return session.getBlockMappings().getItemFrame(NbtMap.builder()
                .putString("name", hidden ? "minecraft:glow_frame" : "minecraft:frame")
                .putCompound("states", states)
                .build());
    }

    private Object get(Field field) {
        try {
            return field.get(this);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private void set(Field field, Object value) {
        try {
            field.set(this, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
