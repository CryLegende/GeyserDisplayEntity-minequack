package me.geyserextensionists.geyserdisplayentity.entity;

import me.geyserextensionists.geyserdisplayentity.skyhand.PackModels;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.session.GeyserSession;

import java.util.List;
import java.util.UUID;

/**
 * SkyHand: a model of the pack (see {@link PackModels}), drawn in place of the item display that asks for it. Only Bedrock knows
 * this entity. It rides what the display rides, directly: Bedrock moves it with its vehicle at every frame and turns it with the
 * vehicle's body, so nothing is sent while the wearer walks and turns, and the pack animates it.
 */
final class ModelEntity extends Entity {

    private final PackModels.Model model;
    private List<Float> values = List.of();
    private Entity mount;

    ModelEntity(GeyserSession session, PackModels.Model model, Vector3f at) {
        super(new EntitySpawnContext(session, VanillaEntities.PLAYER, -1, UUID.randomUUID(), model.definition(), at, Vector3f.ZERO, 0f, 0f, 0f, null));
        this.model = model;
        // Nothing to touch
        metadata.put(EntityDataTypes.WIDTH, 0f);
        metadata.put(EntityDataTypes.HEIGHT, 0f);
        // Bedrock lets a rider keep its own angle, unless its seat locks it: 0 degree away from the body of what carries it
        metadata.put(EntityDataTypes.SEAT_LOCK_RIDER_ROTATION, true);
        metadata.put(EntityDataTypes.SEAT_LOCK_RIDER_ROTATION_DEGREES, 0f);
        metadata.put(EntityDataTypes.SEAT_HAS_ROTATION, true);
        metadata.put(EntityDataTypes.SEAT_ROTATION_OFFSET_DEGREES, 0f);
    }

    PackModels.Model model() {
        return model;
    }

    /** The values of the model's properties, in their order. */
    void show(List<Float> values, float size) {
        metadata.put(EntityDataTypes.SCALE, size);
        if (!values.equals(this.values)) {
            this.values = List.copyOf(values);
            pushValues();
        }
        updateBedrockEntityProperties();
        updateBedrockMetadata();
    }

    private void pushValues() {
        int i = 0;
        for (var property : model.properties().entrySet()) {
            int value = i < values.size() ? Math.round(values.get(i)) : 0;
            propertyManager.addProperty(new IntProperty(Identifier.of(property.getKey()), property.getValue(), 0, 0), Math.max(0, Math.min(property.getValue(), value)));
            i++;
        }
    }

    /** Rides this vehicle, at the height the model was drawn for. Sent again each time: Bedrock forgets it when the vehicle respawns. */
    void ride(Entity vehicle) {
        mount = vehicle;
        setFlag(EntityFlag.RIDING, true);
        setRiderSeatPosition(Vector3f.from(0, vehicle.getPosition().getY() + model.aboveFeet() - vehicle.bedrockPosition().getY(), 0));
        if (!valid) {
            position = vehicle.bedrockPosition();
            pushValues();
            spawnEntity();
        } else {
            updateBedrockMetadata();
        }
        SetEntityLinkPacket link = new SetEntityLinkPacket();
        link.setEntityLink(new EntityLinkData(vehicle.geyserId(), geyserId, EntityLinkData.Type.PASSENGER, false, false, 0f));
        session.sendUpstreamPacket(link);
    }

    Entity mount() {
        return mount;
    }

    @Override
    public Vector3f bedrockPosition() {
        return position;
    }
}
