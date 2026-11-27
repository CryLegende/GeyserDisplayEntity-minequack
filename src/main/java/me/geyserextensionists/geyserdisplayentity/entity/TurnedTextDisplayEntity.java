package me.geyserextensionists.geyserdisplayentity.entity;

import me.geyserextensionists.geyserdisplayentity.GeyserDisplayEntity;
import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.TextDisplayEntity;

/**
 * MineQuack: Geyser's text display, with two changes. Since Geyser build 1311, Geyser draws a text display as Bedrock
 * primitive text: in the world, at its Java size and rotation, hidden behind walls.
 * <ul>
 * <li>Its translation is turned by the display's yaw, as Java does. Geyser turns the text itself by the yaw but adds the
 * translation as it is, so two columns side by side on a board facing east or west (the leaderboards) land on top of
 * each other.</li>
 * <li>A Bedrock player doesn't see it from farther than {@code text-displays.max-distance} blocks: that cap goes into
 * the render distance Bedrock gets with the text (its Java view range otherwise).</li>
 * </ul>
 * The {@code bedrock:hide} / {@code bedrock:<text>} custom names of the name tag days are gone: a text laid on a table
 * now reads on Bedrock as it does on Java, and nothing used them.
 */
public class TurnedTextDisplayEntity extends TextDisplayEntity {

    public TurnedTextDisplayEntity(EntitySpawnContext entitySpawnContext) {
        super(entitySpawnContext);
    }

    /**
     * The translation as Java places it: orientation * translation, orientation = rotationY(-yaw). Geyser reads it here
     * to place the text. A text that faces the player (billboard center) has no yaw to follow, and a rider keeps Geyser's
     * translation (its seat already places it).
     */
    @Override
    public Vector3f getBaseTranslation() {
        Vector3f t = super.getBaseTranslation();
        if (t == null || (t.getX() == 0 && t.getZ() == 0) || getVehicle() != null || getBillboard() == Billboard.CENTER) {
            return t;
        }
        double radians = Math.toRadians(-getYaw());
        float cos = (float) Math.cos(radians);
        float sin = (float) Math.sin(radians);
        return Vector3f.from(t.getX() * cos + t.getZ() * sin, t.getY(), -t.getX() * sin + t.getZ() * cos);
    }

    /**
     * Geyser puts the Bedrock entity at its position plus the raw translation minus {@link #getBaseTranslation()}: put
     * the turned one back, so the entity the text hangs on stays where Geyser wants it.
     */
    @Override
    public Vector3f bedrockPosition() {
        return super.bedrockPosition().add(getBaseTranslation()).sub(super.getBaseTranslation());
    }

    /** Java view range (in 64 block units), capped by text-displays.max-distance (0: no cap). */
    @Override
    public float getViewDistance() {
        float view = super.getViewDistance();
        double max = GeyserDisplayEntity.getExtension().getConfigManager().getTextMaxDistance();
        if (max <= 0 || view <= 0) return view;
        return (float) Math.min(view, max / 64.0);
    }
}
