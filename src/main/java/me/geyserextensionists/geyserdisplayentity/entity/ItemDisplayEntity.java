package me.geyserextensionists.geyserdisplayentity.entity;

import me.geyserextensionists.geyserdisplayentity.GeyserDisplayEntity;
import me.geyserextensionists.geyserdisplayentity.managers.ConfigManager;
import me.geyserextensionists.geyserdisplayentity.skyhand.PackModels;
import me.geyserextensionists.geyserdisplayentity.type.DisplayType;
import me.geyserextensionists.geyserdisplayentity.util.BlockShapes;
import me.geyserextensionists.geyserdisplayentity.util.DeltaUtils;
import me.geyserextensionists.geyserdisplayentity.util.FileConfiguration;
import net.kyori.adventure.key.Key;
import org.cloudburstmc.math.imaginary.Quaternionf;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobArmorEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityAbsolutePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.entity.BedrockEntityDefinition;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.properties.type.FloatProperty;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.entity.type.Tickable;
import org.geysermc.geyser.entity.type.player.PlayerEntity;
import org.geysermc.geyser.entity.vehicle.ClientVehicle;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.ResolvableProfile;
import org.geysermc.mcprotocollib.auth.texture.TextureType;
import org.geysermc.mcprotocollib.auth.texture.Texture;
import org.geysermc.geyser.skin.SkinManager;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.geyser.util.MathUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.BooleanEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.CustomModelData;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponents;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static me.geyserextensionists.geyserdisplayentity.GeyserDisplayEntity.MAX_VALUE;
import static me.geyserextensionists.geyserdisplayentity.GeyserDisplayEntity.MIN_VALUE;

public class ItemDisplayEntity extends SlotDisplayEntity implements Tickable {

    // Steve, which Java draws when a profile has no skin
    private static final String DEFAULT_SKIN = "http://textures.minecraft.net/texture/31f477eb1a7beee631c2ca64d06f8f68fa93a3386d04452ab27f43acdf1b60cb";
    // Where Java draws a player_head in an item display: an 8 px cube whose bottom is half a block below the origin
    private static final float HEAD_CENTRE_Y = -0.25f;

    /**
     * How the display is drawn on Bedrock. Custom and mapped items use the original item rig. Vanilla blocks that are
     * plain (unrotated, one block in size) are falling blocks, which draw the exact block. Every other block is drawn
     * by the resource pack's block cube, whose bones apply the full Java transform to the block's box and textures.
     */
    protected enum Kind { ITEM_RIG, BLOCK_CUBE, FALLING_BLOCK, HIDDEN }

    // Bedrock entity models face the opposite way to Java's world axes at yaw 0
    private static final Quaternionf MODEL_SPACE = Quaternionf.fromAngleDegAxis(180f, 0f, 1f, 0f);
    private static final Vector3f HALF = Vector3f.from(0.5f, 0.5f, 0.5f);
    private static final Quaternionf HALF_TURN = Quaternionf.fromAngleDegAxis(180f, 0f, 1f, 0f);

    // Right rotation of the block cube; translation, left rotation and scale reuse geyser:t_*, geyser:r_* and geyser:s_*
    public static final String RIGHT_ROTATION_X = "geyser:b_rrx";
    public static final String RIGHT_ROTATION_Y = "geyser:b_rry";
    public static final String RIGHT_ROTATION_Z = "geyser:b_rrz";

    // The numbers of the pack's geometry and texture, and whether the texture is translucent (blend instead of cutout)
    public static final String MODEL = "geyser:b_model";
    public static final String TEXTURE = "geyser:b_texture";
    public static final String BLEND = "geyser:b_blend";

    // Switches geyser:item_display between the item rig (0) and the block cube (1)
    public static final String BLOCK_MODE = "geyser:b_mode";

    private DisplayType displayType = DisplayType.NONE;
    private Byte color;
    private boolean custom = false;
    private boolean needHide = false;
    private boolean mappingApplied = false;
    private BlockDefinition itemBlock;
    private BlockShapes.Shape itemShape;

    protected Kind kind;
    private BedrockEntityDefinition rigDefinition;

    // The Java transform, kept whole for the block kinds; the item rig is replayed from the raw metadata
    private Vector3f javaTranslation = Vector3f.ZERO;
    private Vector3f javaScale = Vector3f.ONE;
    private Quaternionf javaLeftRotation = Quaternionf.IDENTITY;
    private Quaternionf javaRightRotation = Quaternionf.IDENTITY;
    private EntityMetadata<Vector3f, ?> translationMetadata;
    private EntityMetadata<Vector3f, ?> scaleMetadata;
    private EntityMetadata<Quaternionf, ?> leftRotationMetadata;
    private EntityMetadata<Quaternionf, ?> rightRotationMetadata;
    private float lastYaw;
    private float lastPitch;

    // Player heads (upstream #45): drawn by a separate skull entity with the head's skin
    private ResolvableProfile headProfile;
    private String headSkin;
    private DisplayHeadEntity head;
    // SkyHand: the head's skin is in the pack, so the block cube draws it with its real size and rotation
    private boolean headAsCube;
    private Vector3f headPlacedAt;
    private float headFacing;

    // MineQuack: the glide. Java moves a display over teleport_duration ticks; Bedrock only lerps an entity for a
    // moment, so a carousel that updates every 10 ticks jumped. While gliding, the proxy sends the in-between
    // position every tick. Only displays that ride nothing: the client carries the riders with their vehicle.
    // renderPos/renderYaw/renderPitch: what Bedrock shows now (Java coordinates).
    private Vector3f renderPos;
    private float renderYaw;
    private float renderPitch;
    private Vector3f glideFromPos;
    private float glideFromYaw;
    private float glideFromPitch;
    private int glideStep;
    private int glideSteps;
    // Seconds the pack takes to turn the block cube (or the item rig) to the next transform (geyser:i_dur)
    private int cubeGlideTicks;
    // The head's transform as drawn (centre in the display's frame, turn, size), and its glide
    private Vector3f headCentre;
    private float headTurn;
    private float headSize;
    private Vector3f headCentreFrom;
    private float headTurnFrom;
    private float headSizeFrom;
    private int headGlideStep;
    private int headGlideSteps;
    private boolean itemShapeIsStandIn;
    // The cube's rotation angles as last sent (see closestAngles)
    private Vector3f sentLeft;
    private Vector3f sentRight;
    // Whether the rotation last sent was that of an empty rig (none)
    private boolean sentEmptyRig;
    // MineQuack: too far from the Bedrock player to be drawn (displays.max-distance, view range): not spawned at
    // all, a phone slows down with many displays in view. A group (a display and the displays riding it: a carousel
    // figure) is decided as a whole by the display that carries the others; decided piece by piece, at different
    // ticks, a vehicle went while its riders stayed, left behind in the air. Checked every CULL_TICKS ticks, spread
    // over the groups; a group that moves gets a wider margin (a carousel figure swings nearer and farther as it turns)
    private static final int CULL_TICKS = 10;
    private static final float CULL_MARGIN = 2f;
    private static final float CULL_MARGIN_MOVING = 8f;
    private boolean culled;
    private int cullTicks = Math.floorMod(entityId, CULL_TICKS);
    // SkyHand: what carries this display on a player (see CarrierEntity), and the seat Geyser gave it there
    private CarrierEntity carrier;
    private Vector3f seatOnVehicle = Vector3f.ZERO;
    // SkyHand: the model of the pack drawn in place of this display, which stays hidden (see PackModels)
    private ModelEntity model;
    // (its vehicle seats this display once more after it is gone, which must not bring the model back)
    private boolean shows;
    // (banc seulement : -Dgde.debugMoves=true)
    private static final boolean DEBUG_MOVES = Boolean.getBoolean("gde.debugMoves");

    public ItemDisplayEntity(EntitySpawnContext entitySpawnContext) {
        super(entitySpawnContext);
    }

    @Override
    public void spawnEntity() {
        if (rigDefinition == null) rigDefinition = bedrockDefinition();
        culled = vehicle instanceof ItemDisplayEntity carrier ? carrier.culled : tooFar();
        // (a spawn shows the display where it is, without gliding)
        cubeGlideTicks = 0;
        glideSteps = 0;
        sentLeft = null;
        sentRight = null;
        kind = wantedKind();
        applyKind();
        spawnAsKind();
        spawnHead();
        shows = true;
        placeModel();
    }

    @Override
    public void despawnEntity() {
        glideSteps = 0;
        if (head != null) {
            head.despawnEntity();
            head = null;
        }
        if (carrier != null) {
            carrier.despawnEntity();
            carrier = null;
        }
        shows = false;
        if (model != null && model.isValid()) model.despawnEntity();
        super.despawnEntity();
    }

    @Override
    public void tick() {
        if (glideSteps > 0) glideTick();
        if (head != null) placeHead();
        if (++cullTicks >= CULL_TICKS) {
            cullTicks = 0;
            // (a display riding another one follows it, see setCulled)
            if (!(vehicle instanceof ItemDisplayEntity)) {
                boolean far = tooFar();
                if (far != culled) setCulled(far);
            }
        }
    }

    // The whole group at once, the vehicle first: its riders, spawned after it, link to it as they come
    private void setCulled(boolean far) {
        culled = far;
        if (kind != wantedKind()) respawn();
        placeModel();
        for (Entity passenger : new ArrayList<>(passengers)) {
            if (passenger instanceof ItemDisplayEntity display && display.culled != far) display.setCulled(far);
        }
    }

    // MineQuack: farther from the Bedrock player than Java would draw it (its view range), or than the cap. Measured
    // from what carries it (a rider's own position is where it was spawned), so a carousel figure goes as a whole
    private boolean tooFar() {
        ConfigManager cfg = GeyserDisplayEntity.getExtension().getConfigManager();
        float limit = Float.MAX_VALUE;
        if (cfg.getDisplayMaxDistance() > 0) limit = (float) cfg.getDisplayMaxDistance();
        if (cfg.isDisplayUseViewRange()) {
            // (the group is seen as far as its farthest-seen piece)
            float range = viewRange;
            for (Entity passenger : passengers) {
                if (passenger instanceof SlotDisplayEntity display) range = Math.max(range, display.viewRange);
            }
            limit = Math.min(limit, range * 64f);
        }
        if (limit == Float.MAX_VALUE) return false;
        float margin = mover ? CULL_MARGIN_MOVING : CULL_MARGIN;
        float edge = Math.max(0f, culled ? limit - margin : limit + margin);
        Entity root = this;
        for (int i = 0; i < 8 && root.getVehicle() != null; i++) root = root.getVehicle();
        return session.getPlayerEntity().getPosition().distanceSquared(root.getPosition()) > edge * edge;
    }

    // One step of the glide: Java's lerp from where the display was drawn to the latest position
    private void glideTick() {
        glideStep++;
        if (glideStep >= glideSteps || !valid) {
            glideSteps = 0;
            renderPos = position;
            renderYaw = getYaw();
            renderPitch = getPitch();
        } else {
            float k = glideStep / (float) glideSteps;
            renderPos = glideFromPos.add(position.sub(glideFromPos).mul(k));
            renderYaw = glideFromYaw + MathUtils.wrapDegrees(getYaw() - glideFromYaw) * k;
            renderPitch = glideFromPitch + (getPitch() - glideFromPitch) * k;
        }
        if (valid) sendRenderedMove(false);
    }

    // Sends where the display is drawn now: the usual Bedrock position and rotation, shifted to the glide
    private void sendRenderedMove(boolean teleported) {
        Vector3f shown = renderPos == null ? position : renderPos;
        MoveEntityAbsolutePacket moveEntityPacket = new MoveEntityAbsolutePacket();
        moveEntityPacket.setRuntimeEntityId(geyserId);
        moveEntityPacket.setPosition(bedrockPosition().add(shown.sub(position)));
        Vector3f rotation = bedrockRotation();
        if ((kind == null || kind == Kind.ITEM_RIG) && !emptyRig()) {
            // The item rig turns the whole entity: draw it at the glided yaw
            float dy = MathUtils.wrapDegrees(renderYaw - getYaw());
            rotation = Vector3f.from(rotation.getX(), MathUtils.wrapDegrees(rotation.getY() + dy), MathUtils.wrapDegrees(rotation.getZ() + dy));
        }
        moveEntityPacket.setRotation(rotation);
        moveEntityPacket.setOnGround(isOnGround());
        moveEntityPacket.setTeleported(teleported);
        session.sendUpstreamPacket(moveEntityPacket);
    }

    private void spawnAsKind() {
        if (kind == Kind.HIDDEN) return;
        super.spawnEntity();
        moveAbsoluteRaw(position, yaw, pitch, headYaw, onGround, true);
        if (kind != Kind.FALLING_BLOCK) updateMainHand(session);
        relink();
    }

    /**
     * Re-sends the links to this display's vehicle and passengers. Bedrock drops them when either side is removed,
     * which a respawn as another kind does, and a link sent before a block display's deferred spawn never arrives.
     */
    private void relink() {
        if (DEBUG_MOVES) {
            GeyserDisplayEntity.getExtension().logger().info("relink id=" + entityId + " kind=" + kind + " vehicle="
                    + (vehicle == null ? "-" : vehicle.getEntityId()) + " passengers=" + passengers.size());
        }
        if (vehicle != null && vehicle.isValid()) {
            link(vehicle, this);
            if (needsCarrier()) {
                rideCarrier();
                super.updateBedrockMetadata();
            }
        }
        for (Entity passenger : passengers) {
            if (passenger == null || !passenger.isValid()) continue;
            link(this, passenger);
            if (passenger instanceof ItemDisplayEntity display) display.updateSeat();
        }
    }

    private void link(Entity mount, Entity rider) {
        boolean first = !mount.getPassengers().isEmpty() && mount.getPassengers().get(0) == rider;
        link(mount, rider, first ? EntityLinkData.Type.RIDER : EntityLinkData.Type.PASSENGER);
    }

    private void link(Entity mount, Entity rider, EntityLinkData.Type type) {
        SetEntityLinkPacket linkPacket = new SetEntityLinkPacket();
        linkPacket.setEntityLink(new EntityLinkData(mount.geyserId(), rider.geyserId(), type, false, false, 0f));
        session.sendUpstreamPacket(linkPacket);
    }

    // SkyHand: the model rides what this display rides, unless it is too far to be seen
    private void placeModel() {
        if (model == null) return;
        if (!shows || culled || vehicle == null || !vehicle.isValid()) {
            if (model.isValid()) model.despawnEntity();
        } else {
            model.ride(vehicle);
        }
    }

    // Geyser only despawns what is valid, and this display, hidden, never is: its model would stay for ever
    @Override
    public boolean isValid() {
        return valid || (model != null && model.isValid());
    }

    private void showModel(PackModels.Model wanted, List<Float> values) {
        if (model != null && model.model() != wanted) removeModel();
        boolean first = model == null;
        if (first) model = new ModelEntity(session, wanted, position);
        model.show(values, (javaScale.getX() + javaScale.getY() + javaScale.getZ()) / 3);
        if (first) placeModel();
    }

    private void removeModel() {
        if (model == null) return;
        if (model.isValid()) model.despawnEntity();
        model = null;
    }

    private boolean needsCarrier() {
        return valid && kind == Kind.BLOCK_CUBE && vehicle != null && vehicle.isValid() && !(vehicle instanceof SlotDisplayEntity);
    }

    // SkyHand: Geyser has just put this display on its vehicle; it goes on the carrier, which takes its seat. Done again
    // each time Geyser links them, as when the server sends the same passengers once more
    private void rideCarrier() {
        if (carrier == null) {
            carrier = new CarrierEntity(session, rigDefinition, position);
            carrier.setRiderSeatPosition(seatOnVehicle);
            carrier.spawnEntity();
        } else {
            carrier.setRiderSeatPosition(seatOnVehicle);
            carrier.updateBedrockMetadata();
        }
        link(vehicle, this, EntityLinkData.Type.REMOVE);
        link(vehicle, carrier, EntityLinkData.Type.PASSENGER);
        link(carrier, this, EntityLinkData.Type.RIDER);
        super.setRiderSeatPosition(Vector3f.ZERO);
    }

    private void leaveCarrier() {
        link(carrier, this, EntityLinkData.Type.REMOVE);
        carrier.despawnEntity();
        carrier = null;
    }

    // Geyser seats a rider above the vehicle's hitbox, but Java draws a display riding another display right at the
    // vehicle's position. Bedrock puts a rider at its vehicle's position plus this offset
    @Override
    public void setRiderSeatPosition(Vector3f position) {
        if (vehicle instanceof SlotDisplayEntity) {
            position = vehicle.getPosition().add(bedrockPosition().sub(this.position)).sub(vehicle.bedrockPosition());
        } else {
            seatOnVehicle = position;
        }
        super.setRiderSeatPosition(position);
        if (needsCarrier()) rideCarrier();
        placeModel();
        // MineQuack: now riding something that moves, a falling block becomes a cube (see ridesMover)
        if (valid && kind != null && kind != wantedKind()) respawn();
    }

    // MineQuack: the first time this display moves, its riders that are falling blocks become cubes
    private void becameMover() {
        if (mover) return;
        mover = true;
        for (Entity passenger : new ArrayList<>(passengers)) {
            if (passenger instanceof ItemDisplayEntity display && display.isValid() && display.kind != display.wantedKind()) {
                display.respawn();
            }
        }
    }

    private void updateSeat() {
        if (!(vehicle instanceof SlotDisplayEntity)) return;
        setRiderSeatPosition(Vector3f.ZERO);
        super.updateBedrockMetadata();
    }

    // MineQuack: Geyser seats a player riding an unknown vehicle at 3/4 of its height (1.7 here), about a block too high
    // (measured on a Bedrock client: eyes at +2.03 instead of +1.02). Java seats a player 0.6 below a display's position
    // (a display has no size). Bedrock puts a rider's position at the vehicle's drawn position plus the seat offset, and
    // a Bedrock player's position is its eyes (Geyser's player offset, 1.62)
    private static final float JAVA_PLAYER_RIDING_OFFSET = 0.6f;

    private void placeRiders() {
        float seat = position.getY() - bedrockPosition().getY() - JAVA_PLAYER_RIDING_OFFSET + VanillaEntities.PLAYER.offset();
        // A correction in blocks if a Bedrock version seats players differently (config general.rider-seat-offset)
        try {
            seat += (float) GeyserDisplayEntity.getExtension().getConfigManager().getConfig().getDouble("general.rider-seat-offset");
        } catch (Throwable ignored) {
        }
        for (Entity passenger : passengers) {
            if (!(passenger instanceof PlayerEntity) || !passenger.isValid()) continue;
            if (DEBUG_MOVES) {
                GeyserDisplayEntity.getExtension().logger().info("seat id=" + entityId + " rider=" + passenger.getEntityId() + " y=" + seat);
            }
            passenger.setRiderSeatPosition(Vector3f.from(0, seat, 0));
            passenger.updateBedrockMetadata();
        }
    }

    // Geyser's mount packet seats the riders, then hands the vehicle its new passengers
    @Override
    public void setPassengers(List<Entity> passengers) {
        super.setPassengers(passengers);
        placeRiders();
        // (new riders are shown or hidden with their vehicle)
        for (Entity passenger : new ArrayList<>(this.passengers)) {
            if (passenger instanceof ItemDisplayEntity display && display.culled != culled) display.setCulled(culled);
        }
    }

    @Override
    protected void updatePassengerOffsets() {
        super.updatePassengerOffsets();
        placeRiders();
    }

    protected void respawn() {
        despawnEntity();
        spawnEntity();
    }

    @Override
    public void updateBedrockMetadata() {
        if ((valid || kind == Kind.HIDDEN) && kind != wantedKind()) {
            respawn();
            return;
        }

        if (kind == Kind.FALLING_BLOCK || kind == Kind.HIDDEN) {
            dropProperties();
        } else if (kind == Kind.BLOCK_CUBE) {
            pushCube();
        }
        // The seat depends on where both this display and its vehicle are drawn
        if (vehicle instanceof SlotDisplayEntity) setRiderSeatPosition(Vector3f.ZERO);
        super.updateBedrockMetadata();
        if (carrier != null && !needsCarrier()) leaveCarrier();
        for (Entity passenger : passengers) {
            if (passenger instanceof ItemDisplayEntity display && display.isValid()) display.updateSeat();
        }
        // MineQuack: a rig that gets (or loses) its item turns to its yaw (or back to none) at once
        boolean empty = emptyRig();
        if (empty != sentEmptyRig) {
            sentEmptyRig = empty;
            if (valid && kind == Kind.ITEM_RIG) sendRenderedMove(false);
        }
    }

    @Override
    public void updateBedrockEntityProperties() {
        if (kind == Kind.FALLING_BLOCK || kind == Kind.HIDDEN) {
            dropProperties();
            return;
        }
        // MineQuack: how long the pack glides to these values (0 = at once). Sent with every change, so a later
        // change without a glide is not slowed by an earlier one
        if (propertyManager != null && propertyManager.hasProperties()) {
            setFloat("geyser:i_dur", valid ? cubeGlideTicks / 20f : 0f);
            cubeGlideTicks = 0;
        }
        super.updateBedrockEntityProperties();
    }

    /**
     * Re-reads the config and applies it, so /reload reaches displays already in view.
     */
    public void refresh() {
        if (!valid && kind != Kind.HIDDEN) return;
        if (kind != wantedKind()) {
            respawn();
            return;
        }
        if (kind == Kind.BLOCK_CUBE) {
            pushCube();
            updateBedrockEntityProperties();
        }
    }

    /**
     * Whether this display shows a vanilla block rather than an item.
     */
    protected boolean showsBlock() {
        return (itemBlock != null || itemShape != null) && !custom && !mappingApplied;
    }

    /**
     * The box and textures the block cube draws, or null if this block can't be drawn by it.
     */
    protected BlockShapes.Shape cubeShape() {
        return itemShape;
    }

    /**
     * Whether the model is centred on the display (items) rather than starting at its corner (blocks).
     */
    protected boolean centredModel() {
        return true;
    }

    /**
     * Where the model's origin sits in the display's transformed space, before the right rotation.
     */
    protected Vector3f cubeOrigin() {
        return modelOrigin();
    }

    protected BlockDefinition fallingBlockDefinition() {
        return itemBlock;
    }

    /**
     * MineQuack: whether the cube's shape stands in for a block Bedrock can't draw as a falling block (chests).
     */
    protected boolean cubeIsStandIn() {
        return itemShapeIsStandIn;
    }

    // MineQuack: a display that moves (it glides, or the server has moved it)
    private boolean mover;

    // MineQuack: Bedrock does not carry a falling block on a moving vehicle the way it carries the cube: the plain
    // blocks of a Ferris wheel cabin drifted away from the rest. On a vehicle that moves, everything is a cube
    private boolean ridesMover() {
        return vehicle instanceof ItemDisplayEntity carrier && (carrier.teleportDuration > 0 || carrier.mover);
    }

    private Kind wantedKind() {
        if (culled || model != null) return Kind.HIDDEN;
        if (!showsBlock()) return Kind.ITEM_RIG;
        if (needHide) return Kind.HIDDEN;

        // A falling block draws the exact block (stairs, fences, ...), but only one full block in size and upright
        Vector3f size = javaScale.mul(modelScale());
        boolean fullSize = Math.abs(size.getX() - 1) < 1e-3f && Math.abs(size.getY() - 1) < 1e-3f && Math.abs(size.getZ() - 1) < 1e-3f;
        Quaternionf rotation = orientation().mul(javaLeftRotation).mul(javaRightRotation).mul(fallingRotation()).normalize();
        boolean plain = fullSize && Math.abs(rotation.getW()) > 0.99999f && fallingBlockDefinition() != null && !cubeIsStandIn();
        boolean preferCube = cubeShape() != null && ridesMover();
        if (plain && !preferCube && !GeyserDisplayEntity.getExtension().getConfigManager().isForceCube()) return Kind.FALLING_BLOCK;

        if (cubeShape() != null) return Kind.BLOCK_CUBE;
        // Blocks without a model box (chests, signs, ...) can only be shown plain
        if (plain) return Kind.FALLING_BLOCK;
        // MineQuack: an item display of such a block (the daily chest) is better held by the item rig, which draws
        // Bedrock's own 3D item, than hidden
        return rigCanDrawItem() ? Kind.ITEM_RIG : Kind.HIDDEN;
    }

    // An item rig with no item to draw (an empty item display) and no player head
    private boolean emptyRig() {
        return kind == Kind.ITEM_RIG && (item == null || item == ItemData.AIR) && head == null;
    }

    protected boolean rigCanDrawItem() {
        return item != null && item != ItemData.AIR && item.getDefinition() != null;
    }

    private void applyKind() {
        boolean itemDisplay = !(this instanceof BlockDisplayEntity);

        switch (kind) {
            case FALLING_BLOCK -> {
                bedrockDefinition(VanillaEntities.FALLING_BLOCK.defaultBedrockDefinition());
                metadata.put(EntityDataTypes.BLOCK, fallingBlockDefinition());
                // Without AI the client doesn't simulate the falling block, so it stays where the server puts it
                setFlag(EntityFlag.NO_AI, true);
                setFlag(EntityFlag.HAS_GRAVITY, false);
                setFlag(EntityFlag.INVISIBLE, false);
                metadata.put(EntityDataTypes.SCALE, 1f);
                dropProperties();
            }
            case HIDDEN -> dropProperties();
            case BLOCK_CUBE -> {
                bedrockDefinition(rigDefinition);
                setFlag(EntityFlag.INVISIBLE, false);
                metadata.put(EntityDataTypes.SCALE, 1f);
                if (itemDisplay) setInt(BLOCK_MODE, 1);
                pushCube();
            }
            case ITEM_RIG -> {
                bedrockDefinition(rigDefinition);
                if (itemDisplay) setInt(BLOCK_MODE, 0);
                // Rebuild the item rig from the latest Java transform. A respawned entity only gets the properties
                // sent with it, so send all of them rather than just the ones Java changed
                if (translationMetadata != null) super.setTranslation(translationMetadata);
                if (scaleMetadata != null) super.setScale(scaleMetadata);
                if (leftRotationMetadata != null) super.setLeftRotation(leftRotationMetadata);
                if (rightRotationMetadata != null) super.setRightRotation(rightRotationMetadata);
                pushTranslationProperties();
                pushRotationProperties();
                setFloat("geyser:s_x", scale.getX());
                setFloat("geyser:s_y", scale.getY());
                setFloat("geyser:s_z", scale.getZ());
                setFloat("geyser:s_q", qScale);
                if (!needHide) {
                    if (config != null && config.getBoolean("vanilla-scale")) {
                        applyScale();
                    } else {
                        metadata.put(EntityDataTypes.SCALE, 1f);
                    }
                }
            }
        }
    }

    @Override
    public void addAdditionalSpawnData(AddEntityPacket addEntityPacket) {
        // Falling blocks have no properties registered on the client
        if (kind == Kind.FALLING_BLOCK) {
            addEntityPacket.getProperties().getIntProperties().clear();
            addEntityPacket.getProperties().getFloatProperties().clear();
        }
    }

    private void dropProperties() {
        if (propertyManager == null) return;
        propertyManager.applyIntProperties(new ArrayList<>());
        propertyManager.applyFloatProperties(new ArrayList<>());
    }

    // Display entities never fall, whatever their no-gravity flag says
    @Override
    public void setGravity(BooleanEntityMetadata entityMetadata) {
    }

    // A new transformation glides over interpolation_duration ticks, as on Java
    private void transformChanged() {
        if (!valid) return;
        cubeGlideTicks = Math.max(cubeGlideTicks, transformDuration);
        // The head glides from where it is drawn now (placeHead, every tick). The fields of one change arrive one
        // after another before the next tick (step still 0): they keep the same start
        if (head != null && headCentre != null && transformDuration > 1) {
            if (headGlideSteps == 0 || headGlideStep > 0) {
                headCentreFrom = headCentre;
                headTurnFrom = headTurn;
                headSizeFrom = headSize;
            }
            headGlideStep = 0;
            headGlideSteps = transformDuration;
        }
    }

    @Override
    public void setTranslation(EntityMetadata<Vector3f, ?> entityMetadata) {
        translationMetadata = entityMetadata;
        javaTranslation = entityMetadata.getValue();
        transformChanged();
        if (kind == Kind.ITEM_RIG) super.setTranslation(entityMetadata);
    }

    @Override
    public void setScale(EntityMetadata<Vector3f, ?> entityMetadata) {
        scaleMetadata = entityMetadata;
        javaScale = entityMetadata.getValue();
        transformChanged();
        if (kind != Kind.ITEM_RIG) return;
        super.setScale(entityMetadata);
        if (valid && config != null && config.getBoolean("vanilla-scale")) {
            moveAbsoluteRaw(position, getYaw(), getPitch(), getHeadYaw(), isOnGround(), false);
        }
    }

    @Override
    public void setLeftRotation(EntityMetadata<Quaternionf, ?> entityMetadata) {
        leftRotationMetadata = entityMetadata;
        javaLeftRotation = entityMetadata.getValue();
        transformChanged();
        if (kind == Kind.ITEM_RIG) super.setLeftRotation(entityMetadata);
    }

    @Override
    public void setRightRotation(EntityMetadata<Quaternionf, ?> entityMetadata) {
        rightRotationMetadata = entityMetadata;
        javaRightRotation = entityMetadata.getValue();
        transformChanged();
        if (kind == Kind.ITEM_RIG) super.setRightRotation(entityMetadata);
    }

    // Java's FIXED billboard orientation: rotationYXZ(-yaw, pitch, 0)
    private Quaternionf orientation() {
        return Quaternionf.fromAngleDegAxis(-getYaw(), 0f, 1f, 0f).mul(Quaternionf.fromAngleDegAxis(getPitch(), 1f, 0f, 0f));
    }

    /**
     * Centre of the drawn block in the display's transformed space, before the right rotation is applied.
     * Java's item renderer turns the item half a turn and applies the item model's display transform.
     */
    protected Vector3f modelOrigin() {
        return HALF_TURN.rotate(modelTransform().translation());
    }

    /**
     * Rotation of the drawn block after the display's right rotation.
     */
    protected Quaternionf modelRotation() {
        return HALF_TURN.mul(modelTransform().rotation());
    }

    /**
     * Rotation that must be identity for a falling block to match. The item renderer's half turn is left out:
     * a falling block can't turn, and most blocks look the same either way.
     */
    protected Quaternionf fallingRotation() {
        return modelTransform().rotation();
    }

    protected float modelScale() {
        return modelTransform().scale();
    }

    private record ModelTransform(Vector3f translation, Quaternionf rotation, float scale) {
        // Java's ItemTransform: translate, then rotationXYZ, then scale
        static ModelTransform of(float tx, float ty, float tz, float rx, float ry, float rz, float scale) {
            Quaternionf rotation = Quaternionf.fromAngleDegAxis(rx, 1f, 0f, 0f)
                    .mul(Quaternionf.fromAngleDegAxis(ry, 0f, 1f, 0f))
                    .mul(Quaternionf.fromAngleDegAxis(rz, 0f, 0f, 1f));
            return new ModelTransform(Vector3f.from(tx / 16, ty / 16, tz / 16), rotation, scale);
        }
    }

    // Display transforms of vanilla's block/block.json, the parent of every block item model
    private ModelTransform modelTransform() {
        BlockShapes.Shape shape = cubeShape();
        if (shape != null && shape.flat()) return flatModelTransform(shape.handheld());
        return switch (displayType) {
            case FIXED -> ModelTransform.of(0, 0, 0, 0, 0, 0, 0.5f);
            case GROUND -> ModelTransform.of(0, 3, 0, 0, 0, 0, 0.25f);
            case GUI -> ModelTransform.of(0, 0, 0, 30, 225, 0, 0.625f);
            case THIRD_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND -> ModelTransform.of(0, 2.5f, 0, 75, 45, 0, 0.375f);
            case FIRST_PERSON_RIGHT_HAND -> ModelTransform.of(0, 0, 0, 0, 45, 0, 0.4f);
            case FIRST_PERSON_LEFT_HAND -> ModelTransform.of(0, 0, 0, 0, 225, 0, 0.4f);
            case NONE, HEAD -> ModelTransform.of(0, 0, 0, 0, 0, 0, 1f);
        };
    }

    // MineQuack: display transforms of vanilla's item/generated.json (flat items) and item/handheld.json (tools)
    private ModelTransform flatModelTransform(boolean handheld) {
        return switch (displayType) {
            case GROUND -> ModelTransform.of(0, 2, 0, 0, 0, 0, 0.5f);
            case HEAD -> ModelTransform.of(0, 13, 7, 0, 180, 0, 1f);
            case FIXED -> ModelTransform.of(0, 0, 0, 0, 180, 0, 1f);
            case THIRD_PERSON_RIGHT_HAND -> handheld ? ModelTransform.of(0, 4, 0.5f, 0, -90, 55, 0.85f)
                    : ModelTransform.of(0, 3, 1, 0, 0, 0, 0.55f);
            case THIRD_PERSON_LEFT_HAND -> handheld ? ModelTransform.of(0, 4, 0.5f, 0, 90, -55, 0.85f)
                    : ModelTransform.of(0, 3, 1, 0, 0, 0, 0.55f);
            case FIRST_PERSON_RIGHT_HAND -> ModelTransform.of(1.13f, 3.2f, 1.13f, 0, -90, 25, 0.68f);
            case FIRST_PERSON_LEFT_HAND -> ModelTransform.of(1.13f, 3.2f, 1.13f, 0, 90, -25, 0.68f);
            case NONE, GUI -> ModelTransform.of(0, 0, 0, 0, 0, 0, 1f);
        };
    }

    // Where Java draws the centre of the block, relative to the entity position:
    // orientation * (translation + leftRotation * scale * rightRotation * modelOrigin)
    private Vector3f blockCenter() {
        Vector3f origin = javaRightRotation.rotate(modelOrigin()).mul(javaScale).mul(modelScale());
        return orientation().rotate(javaTranslation.add(javaLeftRotation.rotate(origin)));
    }

    /**
     * Sends the Java transform and the block's shape to the block cube. Java draws a point m of the model at
     * orientation * (translation + leftRotation * scale * rightRotation * (origin + modelRotation * modelScale * m)).
     * The bones apply position, leftRotation, scale, rightRotation and the box in that order; the entity's own yaw and
     * pitch are folded into the left rotation, so the Bedrock entity itself is never rotated.
     */
    private void pushCube() {
        BlockShapes.Shape shape = cubeShape();
        if (shape == null) return;

        Vector3f from = cubeOrigin();
        // The pack's models start at their block's corner; Java centres the model of an item on the display
        if (centredModel()) from = from.sub(modelRotation().rotate(HALF).mul(modelScale()));
        Vector3f origin = javaLeftRotation.rotate(javaRightRotation.rotate(from).mul(javaScale));
        Vector3f position = orientation().rotate(javaTranslation.add(origin));
        // Bedrock animation positions are in pixels, with Z flipped against Java's world axes
        setFloat("geyser:t_x", position.getX() * 16);
        setFloat("geyser:t_y", position.getY() * 16);
        setFloat("geyser:t_z", -position.getZ() * 16);

        // MineQuack: the same rotation has two sets of angles; keep the one closest to what was sent, or the pack's
        // glide between them spins the piece right round
        Vector3f left = closestAngles(toBedrockEuler(orientation().mul(javaLeftRotation)), sentLeft);
        sentLeft = left;
        setFloat("geyser:r_x", left.getX());
        setFloat("geyser:r_y", left.getY());
        setFloat("geyser:r_z", left.getZ());

        Vector3f scale = javaScale.mul(modelScale());
        setFloat("geyser:s_x", scale.getX());
        setFloat("geyser:s_y", scale.getY());
        setFloat("geyser:s_z", scale.getZ());

        Vector3f right = closestAngles(toBedrockEuler(javaRightRotation.mul(modelRotation())), sentRight);
        sentRight = right;
        setFloat(RIGHT_ROTATION_X, right.getX());
        setFloat(RIGHT_ROTATION_Y, right.getY());
        setFloat(RIGHT_ROTATION_Z, right.getZ());

        setInt(MODEL, shape.geometry());
        setInt(TEXTURE, shape.texture());
        setInt(BLEND, shape.translucent() ? 1 : 0);
    }

    // Bedrock bones rotate Z * Y * X in model space, with the X and Y angles negated
    private Vector3f toBedrockEuler(Quaternionf javaRotation) {
        Quaternionf model = MODEL_SPACE.mul(javaRotation).mul(MODEL_SPACE.invert());
        Vector3f euler = toEulerZYX(model);
        return Vector3f.from(-euler.getX(), -euler.getY(), euler.getZ());
    }

    // MineQuack: Z*Y*X angles (x, y, z) and (x + 180, 180 - y, z + 180) are the same rotation; in the bone convention
    // above (X and Y negated) the second is (x + 180, -y - 180, z + 180). Keep the set closest to the last one sent
    private static Vector3f closestAngles(Vector3f angles, Vector3f last) {
        if (last == null) return angles;
        Vector3f other = Vector3f.from(MathUtils.wrapDegrees(angles.getX() + 180f), MathUtils.wrapDegrees(-angles.getY() - 180f),
                MathUtils.wrapDegrees(angles.getZ() + 180f));
        return angleGap(other, last) < angleGap(angles, last) ? other : angles;
    }

    private static float angleGap(Vector3f a, Vector3f b) {
        return Math.abs(MathUtils.wrapDegrees(a.getX() - b.getX())) + Math.abs(MathUtils.wrapDegrees(a.getY() - b.getY()))
                + Math.abs(MathUtils.wrapDegrees(a.getZ() - b.getZ()));
    }

    private void setFloat(String id, float value) {
        propertyManager.addProperty(new FloatProperty(Identifier.of(id), MAX_VALUE, MIN_VALUE, 0F), value);
    }

    private void setInt(String id, int value) {
        propertyManager.addProperty(new IntProperty(Identifier.of(id), MAX_VALUE, MIN_VALUE, 0), value);
    }

    // The block kinds own all translation; the item rig's offsets don't apply to them
    @Override
    protected void pushTranslationProperties() {
        if (kind != Kind.ITEM_RIG) return;
        super.pushTranslationProperties();
    }

    @Override
    public Vector3f bedrockPosition() {
        // Called from the super constructor, before field initializers have run
        if (javaTranslation == null || javaScale == null || javaLeftRotation == null || javaRightRotation == null) return super.bedrockPosition();

        if (kind == Kind.BLOCK_CUBE) return position;
        if (kind == Kind.FALLING_BLOCK) {
            // Bedrock draws a falling block one full block in size, from its bottom centre
            return position.add(blockCenter()).sub(0, 0.5f, 0);
        }

        if (config == null) return super.bedrockPosition();
        float yOffset = (float) config.getDouble("y-offset");
        // Bedrock grows a scaled entity from its feet, Java grows the item from its centre
        if (config.getBoolean("vanilla-scale")) yOffset *= uniformScale();
        return super.bedrockPosition().up(yOffset);
    }

    public void setDisplayedItem(EntityMetadata<ItemStack, ?> entityMetadata) {
        setDisplayedItem(entityMetadata.getValue());
    }

    protected void setDisplayedItem(ItemStack stack) {
        if (stack == null) {
            this.item = ItemData.AIR;
            this.itemBlock = null;
            this.itemShape = null;
            setInvisible(true);
            removeHead();
            removeModel();
            return;
        }

        CustomModelData asked = stack.getDataComponentsPatch() == null ? null : stack.getDataComponentsPatch().get(DataComponentTypes.CUSTOM_MODEL_DATA);
        PackModels.Model wanted = asked == null || asked.strings().isEmpty() ? null : PackModels.of(asked.strings().get(0));
        if (wanted != null) {
            this.item = ItemData.AIR;
            this.itemBlock = null;
            this.itemShape = null;
            removeHead();
            showModel(wanted, asked.floats());
            return;
        }
        removeModel();

        // A player head with a profile: the item rig holds nothing and a skull entity draws the skin
        DataComponents headComponents = stack.getDataComponentsPatch();
        ResolvableProfile profile = stack.getId() == Items.PLAYER_HEAD.javaId() && headComponents != null
                ? headComponents.get(DataComponentTypes.PROFILE) : null;
        if (profile != null) {
            this.item = ItemData.AIR;
            this.itemBlock = null;
            // SkyHand: the same head sent again keeps its cube (showHead returns early for an unchanged profile)
            if (!(headAsCube && profile.equals(headProfile))) {
                this.itemShape = null;
                this.headAsCube = false;
            }
            this.custom = false;
            this.mappingApplied = false;
            this.needHide = false;
            showHead(profile);
            updateMainHand(session);
            return;
        }
        removeHead();

        config = GeyserDisplayEntity.getExtension().getConfigManager().getGeneralConfig();

        ItemData item = ItemTranslator.translateToBedrock(session, stack);
        this.item = item;

        // Read the dye straight from the components: Geyser's internal item classes
        // (DyeableArmorItem, DyeItem, ...) get renamed between builds and break the extension
        this.color = null;
        DataComponents data = stack.getDataComponentsPatch();
        if (data != null) {
            Integer dyed = data.get(DataComponentTypes.DYED_COLOR);
            if (dyed != null) {
                this.color = Byte.parseByte(String.valueOf(getColor(dyed)));
            }
        }

        String type = session.getItemMappings().getMapping(stack.getId()).getJavaItem().javaKey().asString();

        boolean mappingApplied = false;
        for (FileConfiguration mappingsConfig : GeyserDisplayEntity.getExtension().getConfigManager().getConfigMappingsCache().values()) {
            if (mappingsConfig == null) continue;

            for (Object mappingKey : mappingsConfig.getRootNode().childrenMap().keySet()) {
                String mappingString = mappingKey.toString();

                FileConfiguration mappingConfig = mappingsConfig.getConfigurationSection(mappingString);
                if (mappingConfig == null) continue;
                if (!mappingConfig.getString("type").equals(type)) continue;

                boolean applied;
                if (mappingConfig.contains("item-model")) {
                    applied = applyJavaItemModel(stack, mappingConfig);
                } else if (mappingConfig.contains("model-data")) {
                    applied = applyLegacyModelData(stack, mappingConfig);
                } else {
                    applied = applyModernItemModels(item, mappingConfig);
                }

                if (applied) {
                    mappingApplied = true;
                    if (GeyserDisplayEntity.getExtension().getConfigManager().getConfig().getBoolean("settings.debug.per-player-load-mappings")) GeyserDisplayEntity.getExtension().logger().info("Loading Mappings: " + mappingString + " - " + mappingConfig.getString("item-identifier"));
                    break;
                }
            }

            if (mappingApplied) break;
        }
        this.mappingApplied = mappingApplied;

        if (!item.getDefinition().getIdentifier().startsWith("minecraft:")) {
            custom = true;
            if (color != null) {
                getMetadata().put(EntityDataTypes.COLOR, color);
            }
        } else {
            custom = false;
        }

        // HIDE_TYPES check only if stack is present (it is)
        ItemMapping itemMapping = session.getItemMappings().getMapping(stack);
        this.itemBlock = itemMapping.isBlock() ? itemMapping.getBedrockBlockDefinition() : null;
        String javaID = itemMapping.getJavaItem().javaKey().asString();
        this.itemShape = BlockShapes.forItem(javaID);
        // MineQuack: a chest item gets a chest-sized stand-in box (the daily chest)
        this.itemShapeIsStandIn = false;
        if (this.itemShape == null) {
            this.itemShape = BlockShapes.standIn(javaID);
            this.itemShapeIsStandIn = this.itemShape != null;
        }
        boolean wasHiddenByType = needHide;

        ConfigManager cfg = GeyserDisplayEntity.getExtension().getConfigManager();
        boolean hiddenByType = cfg.getHideTypes().contains(javaID);
        boolean forceHiddenCustomType = cfg.getHideCustomTypes().contains(javaID);
        // A plain block item is drawn as the block itself, so only hide it when it carries a custom model
        // MineQuack: a flat vanilla item (fish, sword, arrow...) is drawn by the cube too, as a one pixel thick plate
        boolean plainBlock = (itemBlock != null || itemShape != null) && (data == null
                || (data.get(DataComponentTypes.ITEM_MODEL) == null && data.get(DataComponentTypes.CUSTOM_MODEL_DATA) == null));
        boolean unmappedVanilla = hidesUnmappedVanilla(cfg) && !custom && !mappingApplied
                && !(plainBlock && cfg.isShowPlainVanillaBlocks());

        boolean hidden = (hiddenByType && !custom) || forceHiddenCustomType || unmappedVanilla;

        if (cfg.isLogDisplays()) {
            GeyserDisplayEntity.getExtension().logger().info(getClass().getSimpleName() + " java=" + javaID
                    + " bedrock=" + item.getDefinition().getIdentifier()
                    + " custom=" + custom + " mapped=" + mappingApplied
                    + " -> " + (hidden ? "HIDDEN" : "SHOWN"));
        }

        if (hidden) {
            setInvisible(true);
            needHide = true;
            this.metadata.put(EntityDataTypes.SCALE, 0f);
        } else {
            needHide = false;
            if (wasHiddenByType) {
                setInvisible(false);

                if (config != null && config.getBoolean("vanilla-scale")) {
                    applyScale();
                } else {
                    this.metadata.put(EntityDataTypes.SCALE, 1f);
                }
            }
        }

        updateMainHand(session);
    }

    private void showHead(ResolvableProfile profile) {
        if (profile.equals(headProfile)) return;

        headProfile = profile;
        SkinManager.resolveProfile(profile).whenComplete((resolved, error) -> session.ensureInEventLoop(() -> {
            if (headProfile != profile) return;
            Texture texture = resolved == null ? null : SkinManager.getTextureDataFromProfile(resolved, TextureType.SKIN);
            headSkin = texture == null ? DEFAULT_SKIN : texture.getURL();
            // SkyHand: a skin the pack knows is drawn by the block cube, any other one by the upright skull entity until
            // the next start (every skin seen is noted, so the pack has it then)
            String hash = headSkin.substring(headSkin.lastIndexOf('/') + 1);
            if (texture != null) GeyserDisplayEntity.getExtension().noteDisplayHead(hash);
            BlockShapes.Shape cube = texture == null ? null : BlockShapes.forHead(hash);
            if (cube != null) {
                if (head != null) {
                    head.despawnEntity();
                    head = null;
                }
                headAsCube = true;
                itemShape = cube;
                itemShapeIsStandIn = false;
                if (valid) {
                    if (kind != wantedKind()) respawn();
                    else if (kind == Kind.BLOCK_CUBE) pushCube();
                }
                return;
            }
            headAsCube = false;
            spawnHead();
        }));
    }

    private void spawnHead() {
        if (!valid || headSkin == null || headAsCube) return;

        if (head == null) {
            head = new DisplayHeadEntity(session);
            head.spawnEntity();
            headPlacedAt = null;
        }
        head.setSkin(headSkin);
        placeHead();
    }

    private void removeHead() {
        headProfile = null;
        headSkin = null;
        headAsCube = false;
        if (head != null) {
            head.despawnEntity();
            head = null;
        }
    }

    /**
     * Lays the head out as Java does: the display's transformation (translation, left rotation, scale, right rotation)
     * applied to the head, inside the display's frame, which billboarding turns to the viewer. Bedrock cannot tilt a
     * player entity, so the frame only turns about the vertical axis and the head always stands upright.
     * MineQuack: reads the raw Java transform, which this fork keeps whatever the display's kind.
     */
    private void placeHead() {
        Quaternionf left = Quaternionf.from(javaLeftRotation).normalize();
        Quaternionf right = Quaternionf.from(javaRightRotation).normalize();

        Vector3f inner = right.rotate(0, HEAD_CENTRE_Y, 0).mul(javaScale);
        Vector3f centre = left.rotate(inner.getX(), inner.getY(), inner.getZ()).add(javaTranslation);
        // The face is on the display's -Z: the item model turns the skull over (180 about X) and the item display
        // turns every item about Y, so a FIXED head looks away from its yaw and a billboarded one away from the viewer
        Vector3f facing = left.mul(right).rotate(0, 0, -1);
        float turn = (float) Math.toDegrees(Math.atan2(-facing.getX(), facing.getZ()));
        float size = (javaScale.getX() + javaScale.getY() + javaScale.getZ()) / 3;

        // MineQuack: a new transformation glides (balloons sway this way), as the block cube does in the pack
        if (headCentre == null || headGlideSteps <= 0) {
            headCentre = centre;
            headTurn = turn;
            headSize = size;
            headGlideSteps = 0;
        } else {
            headGlideStep++;
            float k = Math.min(1f, headGlideStep / (float) headGlideSteps);
            headCentre = headCentreFrom.add(centre.sub(headCentreFrom).mul(k));
            headTurn = headTurnFrom + MathUtils.wrapDegrees(turn - headTurnFrom) * k;
            headSize = headSizeFrom + (size - headSizeFrom) * k;
            if (headGlideStep >= headGlideSteps) headGlideSteps = 0;
        }

        // MineQuack: where the display is drawn now, gliding between two Java updates
        Vector3f drawn = renderPos != null ? renderPos : position;
        float drawnYaw = renderPos != null ? renderYaw : getYaw();

        float frameYaw;
        if (billboard == BILLBOARD_VERTICAL || billboard == BILLBOARD_CENTER) {
            Vector3f toViewer = session.getPlayerEntity().position().sub(drawn);
            frameYaw = (float) Math.toDegrees(Math.atan2(-toViewer.getX(), toViewer.getZ()));
        } else {
            frameYaw = drawnYaw;
        }
        double radians = Math.toRadians(frameYaw);
        float sin = (float) Math.sin(radians);
        float cos = (float) Math.cos(radians);
        Vector3f world = drawn.add(headCentre.getX() * cos - headCentre.getZ() * sin, headCentre.getY(), headCentre.getX() * sin + headCentre.getZ() * cos);

        float yaw = MathUtils.wrapDegrees(frameYaw + headTurn);
        size = headSize;
        Vector3f origin = world.up(HEAD_CENTRE_Y * size);

        boolean first = headPlacedAt == null;
        if (first || origin.distanceSquared(headPlacedAt) > 1.0E-6f || Math.abs(MathUtils.wrapDegrees(yaw - headFacing)) > 0.5f) {
            headPlacedAt = origin;
            headFacing = yaw;
            head.place(origin, yaw, size, first);
        }
    }

    protected boolean hidesUnmappedVanilla(ConfigManager cfg) {
        return cfg.isHideUnmappedVanilla();
    }

    private boolean applyLegacyModelData(ItemStack item, FileConfiguration mappingConfig) {
        CustomModelData modelData = null;
        DataComponents components = item.getDataComponentsPatch();

        if (components != null) modelData = components.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        if (mappingConfig.getInt("model-data") == -1) return entityApplyDisplayConfig(mappingConfig);
        if (modelData == null) return false;

        if (Math.abs(mappingConfig.getInt("model-data") - modelData.floats().get(0)) < 0.5) return entityApplyDisplayConfig(mappingConfig);

        return false;
    }

    // Matches the Java item_model component, which stays the same across Bedrock pack rebuilds unlike the
    // generated Bedrock identifier
    private boolean applyJavaItemModel(ItemStack item, FileConfiguration mappingConfig) {
        DataComponents components = item.getDataComponentsPatch();
        Key itemModel = components == null ? null : components.get(DataComponentTypes.ITEM_MODEL);
        if (itemModel == null || !itemModel.asString().equals(mappingConfig.getString("item-model"))) return false;

        return entityApplyDisplayConfig(mappingConfig);
    }

    private boolean applyModernItemModels(ItemData itemData, FileConfiguration mappingConfig) {
        String itemBedrockIdentifier = itemData.getDefinition().getIdentifier().replace("geyser_custom:", "");
        String mappingIdentifier = mappingConfig.getString("item-identifier");

        if (mappingIdentifier.equalsIgnoreCase("none")) return entityApplyDisplayConfig(mappingConfig);
        if (mappingIdentifier.equalsIgnoreCase(itemBedrockIdentifier)) return entityApplyDisplayConfig(mappingConfig);

        return false;
    }

    private boolean entityApplyDisplayConfig(FileConfiguration mappingConfig) {
        FileConfiguration mappingOptions = mappingConfig.getConfigurationSection("displayentityoptions");
        if (mappingOptions == null) {
            // Legacy compatibility for pre-migration config.yml format
            mappingOptions = mappingConfig.getConfigurationSection("options");
        }

        if (mappingOptions != null) {
            config = mappingOptions;
        } else if (config == null) {
            return false;
        }

        if (config.getBoolean("vanilla-scale")) applyScale();
        applyMappingDisplayTransform(config);

        if (valid) {
            moveAbsoluteRaw(position, yaw, pitch, headYaw, onGround, true);
        }
        return true;
    }

    private void applyMappingDisplayTransform(FileConfiguration cfg) {
        Vector3f rot = readVec3(cfg, "rotation");
        Vector3f trans = readVec3(cfg, "translation");
        if (rot == null && trans == null) return;
        applyMappingTransform(
                rot != null ? rot : Vector3f.from(0, 0, 0),
                trans != null ? trans : Vector3f.from(0, 0, 0));
    }

    protected static Vector3f readVec3(FileConfiguration cfg, String key) {
        if (cfg == null || !cfg.contains(key)) return null;
        List<Float> v = cfg.getFloatList(key);
        if (v.size() < 3) return null;
        return Vector3f.from(v.get(0), v.get(1), v.get(2));
    }

    @Override
    protected void applyScale() {
        if (needHide) {
            metadata.put(EntityDataTypes.SCALE, 0f);
        } else {
            super.applyScale();
        }
    }

    @Override
    public void updateMainHand(GeyserSession session) {
        // Falling blocks and the block cube draw the block themselves
        if (!valid || kind == Kind.FALLING_BLOCK || kind == Kind.BLOCK_CUBE) return;

        ItemData helmet = ItemData.AIR; // TODO
        ItemData chest = item;

        if (custom && (config == null || !config.getBoolean("hand"))) {
            MobArmorEquipmentPacket armorEquipmentPacket = new MobArmorEquipmentPacket();
            armorEquipmentPacket.setRuntimeEntityId(geyserId);
            armorEquipmentPacket.setHelmet(helmet);
            armorEquipmentPacket.setBoots(ItemData.AIR);
            armorEquipmentPacket.setChestplate(chest);
            armorEquipmentPacket.setLeggings(ItemData.AIR);
            armorEquipmentPacket.setBody(ItemData.AIR);

            session.sendUpstreamPacket(armorEquipmentPacket);
        } else {
            MobEquipmentPacket handPacket = new MobEquipmentPacket();
            handPacket.setRuntimeEntityId(geyserId);
            handPacket.setItem(item);
            handPacket.setHotbarSlot(-1);
            handPacket.setInventorySlot(0);
            handPacket.setContainerId(ContainerId.INVENTORY);

            session.sendUpstreamPacket(handPacket);
        }
    }

    public void setDisplayType(ByteEntityMetadata entityMetadata) {
        int i = entityMetadata.getPrimitiveValue();
        displayType = DisplayType.values()[i];
    }

    private static int getColor(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;

        double[] colorLab = DeltaUtils.rgbToLab(r, g, b);

        List<int[]> colors = Arrays.asList(
                new int[]{249, 255, 254},    // 0: White
                new int[]{249, 128, 29},     // 1: Orange
                new int[]{199, 78, 189},     // 2: Magenta
                new int[]{58, 179, 218},     // 3: Light Blue
                new int[]{254, 216, 61},     // 4: Yellow
                new int[]{128, 199, 31},     // 5: Lime
                new int[]{243, 139, 170},    // 6: Pink
                new int[]{71, 79, 82},       // 7: Gray
                new int[]{159, 157, 151},    // 8: Light Gray
                new int[]{22, 156, 156},     // 9: Cyan
                new int[]{137, 50, 184},     // 10: Purple
                new int[]{60, 68, 170},      // 11: Blue
                new int[]{131, 84, 50},      // 12: Brown
                new int[]{94, 124, 22},      // 13: Green
                new int[]{176, 46, 38},      // 14: Red
                new int[]{29, 29, 33}        // 15: Black
        );

        int closestColorIndex = -1;
        double minDeltaE = Double.MAX_VALUE;

        for (int i = 0; i < colors.size(); i++) {
            int[] rgb = colors.get(i);
            double[] lab = DeltaUtils.rgbToLab(rgb[0], rgb[1], rgb[2]);
            double deltaE = DeltaUtils.calculateDeltaE(colorLab, lab);
            if (deltaE < minDeltaE) {
                minDeltaE = deltaE;
                closestColorIndex = i;
            }
        }

        return closestColorIndex;
    }

    @Override
    public void moveAbsoluteRaw(Vector3f position, float yaw, float pitch, float headYaw, boolean isOnGround, boolean teleported) {
        if (DEBUG_MOVES) {
            GeyserDisplayEntity.getExtension().logger().info("move id=" + entityId + " kind=" + kind + " rider=" + (vehicle != null)
                    + " tp=" + teleported + " pos=" + position + " yaw=" + yaw);
        }
        // Where Bedrock draws it now (moveRelativeRaw has already changed this.position)
        Vector3f drawnPos = renderPos;
        float drawnYaw = renderYaw;
        float drawnPitch = renderPitch;

        setPosition(position);
        setYaw(yaw);
        setPitch(pitch);
        setHeadYaw(headYaw);
        setOnGround(isOnGround);

        // MineQuack: glide like Java over teleport_duration ticks. Not a rider (its vehicle carries it on the
        // client), not a spawn or respawn, not a far jump (a real teleport)
        boolean glide = !teleported && valid && teleportDuration > 1 && drawnPos != null && vehicle == null
                && drawnPos.distanceSquared(position) < 64 * 64;
        if (!teleported && drawnPos != null && drawnPos.distanceSquared(position) > 1.0E-6f) becameMover();
        if (glide) {
            glideFromPos = drawnPos;
            glideFromYaw = drawnYaw;
            glideFromPitch = drawnPitch;
            glideStep = 0;
            glideSteps = teleportDuration;
        } else {
            glideSteps = 0;
            renderPos = position;
            renderYaw = yaw;
            renderPitch = pitch;
            if (valid) sendRenderedMove(teleported);
        }

        // The entity's yaw and pitch are part of the block kinds' transform
        if (kind != null && kind != Kind.ITEM_RIG && valid && (yaw != lastYaw || pitch != lastPitch)) {
            lastYaw = yaw;
            lastPitch = pitch;
            // MineQuack: Java turns the display over teleport_duration ticks; the pack turns it as long
            if (!teleported) cubeGlideTicks = Math.max(cubeGlideTicks, teleportDuration);
            updateBedrockMetadata();
        }
    }

    @Override
    public void moveRelativeRaw(double relX, double relY, double relZ, float yaw, float pitch, float headYaw, boolean isOnGround) {
        if (this instanceof ClientVehicle clientVehicle) {
            if (clientVehicle.shouldSimulateMovement()) return;

            clientVehicle.getVehicleComponent().moveRelative(relX, relY, relZ);
        }

        this.position = Vector3f.from(this.position.getX() + relX, this.position.getY() + relY, this.position.getZ() + relZ);
        setOnGround(isOnGround);

        if (pitch != this.pitch) {
            this.pitch = pitch;
        }

        if (yaw != this.yaw) {
            this.yaw = yaw;
        }

        if (headYaw != this.headYaw) {
            this.headYaw = headYaw;
        }

        moveAbsoluteRaw(this.position, this.yaw, this.pitch, this.headYaw, isOnGround, false);
    }

    @Override
    public Vector3f bedrockRotation() {
        // The block rig folds the entity's rotation into its bones; falling blocks ignore rotation
        if (kind != null && kind != Kind.ITEM_RIG) return Vector3f.ZERO;
        // MineQuack: an item rig that draws nothing (a carousel figure's root, which carries its blocks) doesn't
        // turn either. Bedrock turns riders with their vehicle: a turning root turned its blocks a second time (their
        // bones already hold their own yaw), and Bedrock's lagging body rotation snapped them round now and then
        if (emptyRig()) return Vector3f.ZERO;

        Quaternionf combined = Quaternionf.from(lastLeft).mul(lastRight).normalize();
        Vector3f fwd = combined.rotate(0f, 0f, 1f);
        float yawDeg = (float) Math.toDegrees(Math.atan2(-fwd.getX(), fwd.getZ()));
        float pitchDeg = (float) Math.toDegrees(Math.asin(MathUtils.clamp(fwd.getY(), -1f, 1f)));
        yawDeg += getYaw();
        yawDeg = MathUtils.wrapDegrees(yawDeg);
        return Vector3f.from(pitchDeg, yawDeg, yawDeg);
    }
}
