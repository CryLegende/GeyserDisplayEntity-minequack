package me.geyserextensionists.geyserdisplayentity.entity;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.geysermc.geyser.entity.BedrockEntityDefinition;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.session.GeyserSession;

import java.util.UUID;

/**
 * SkyHand: an empty display between a player and the display riding them. Bedrock turns what rides a player with the
 * player's body, on top of the rotation we draw; what rides a display keeps its own. Only Bedrock knows this entity.
 */
final class CarrierEntity extends Entity {

    CarrierEntity(GeyserSession session, BedrockEntityDefinition emptyRig, Vector3f at) {
        super(EntitySpawnContext.DUMMY_CONTEXT.apply(session, UUID.randomUUID(), VanillaEntities.PLAYER));
        bedrockDefinition(emptyRig);
        position = at;
        setFlag(EntityFlag.RIDING, true);
        // Nothing to touch
        metadata.put(EntityDataTypes.WIDTH, 0f);
        metadata.put(EntityDataTypes.HEIGHT, 0f);
    }

    @Override
    public Vector3f bedrockPosition() {
        return position;
    }
}
