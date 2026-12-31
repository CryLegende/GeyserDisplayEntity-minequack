package me.geyserextensionists.geyserdisplayentity.entity;

import me.geyserextensionists.geyserdisplayentity.GeyserDisplayEntity;
import net.kyori.adventure.text.Component;
import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.TextDisplayEntity;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;

/**
 * SkyHand: Geyser's text display, drawn as Bedrock primitive text (since Geyser build 1311), with three changes.
 * <ul>
 * <li>A coloured plate (a blank text with a background, stretched to make an edge, a glow or a panel) keeps its shape.
 * Bedrock text has a single scale where Java has one per axis, and Geyser takes the average of both: a thin edge became
 * a square. The plate is written again with as many spaces and lines as its shape needs, at a single scale.</li>
 * <li>A Bedrock player doesn't see a text from farther than {@code text-displays.max-distance} blocks: that cap goes
 * into the render distance Bedrock gets with the text (its Java view range otherwise).</li>
 * <li>Geyser cuts the lines itself, and counts some letters wider than the Java font does (a no-break space, a quote): a
 * line that just fits on Java lost its last letter to the next one. The line width grows by what it counts too much.</li>
 * </ul>
 * The translation is no longer turned here: Geyser does it itself, and turning it twice put the texts of a board facing
 * east or west on the wrong side.
 */
public class FittedTextDisplayEntity extends TextDisplayEntity {

    /** Longest side of a plate, in spaces or lines. */
    private static final int MAX_TILES = 256;
    /** A shape this close to the real one is good enough: the search stops at the shortest text that gives it. */
    private static final double CLOSE_ENOUGH = 0.03;

    /** Letters Geyser counts wider than the Java font: by one pixel, then two, three and four (the Java widths are in 26.4's font). */
    private static final String[] TOO_WIDE = {
            "\"'()*{}ª°²³ºĨĩĬĭĳķĸłťƙǩȊȋȶ“”„″‶⁊⁰⁴⁵⁶⁷⁸⁹ⁿ₀₂₃₄₅₆₇₈₉∁⌡▌●",
            "\u00a0\u00ad\u202f¨¹ÌÍÎÏîĪīĮİľŀţŧſƖƗƚƫƭǁǏǐțȴ‐‑‹›‼⁎⁑⁒⁺⁻⁼₁₊₋₌∥⋆⏴⏵⏸◘◦♀♩♭♮",
            "`´įĺļ‘’‚•′‵⁽⁾₍₎",
            "¦·ıǀǃ⁏ⁱ⏽"};

    // No initial values: Geyser's constructor may already have called the setters below.
    private String blank;
    private IntEntityMetadata javaLineWidth;
    private boolean plate;
    private int tooWide;
    private Vector3f fittedScale;

    public FittedTextDisplayEntity(EntitySpawnContext entitySpawnContext) {
        super(entitySpawnContext);
    }

    @Override
    public void setTextMetadata(EntityMetadata<Component, ?> metadata) {
        boolean wasPlate = plate;
        plate = false;
        super.setTextMetadata(metadata);
        String text = getUnprocessedText().replaceAll("§.", "");
        int extra = 0;
        for (String line : text.split("\n", -1)) extra = Math.max(extra, tooWide(line));
        if (wasPlate || extra != tooWide) {
            tooWide = extra;
            super.setLineWidth(widened());
        }
        blank = !text.isEmpty() && text.chars().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)) ? text : null;
    }

    @Override
    public void setLineWidth(IntEntityMetadata metadata) {
        javaLineWidth = metadata;
        if (!plate) super.setLineWidth(widened());
    }

    /** The Java line width (200 when the server doesn't give it), with what Geyser counts too much in the widest line. */
    private IntEntityMetadata widened() {
        return new IntEntityMetadata(0, MetadataTypes.INT, (javaLineWidth != null ? javaLineWidth.getPrimitiveValue() : 200) + tooWide);
    }

    private static int tooWide(String line) {
        int pixels = 0;
        for (int i = 0; i < line.length(); i++) {
            for (int by = 0; by < TOO_WIDE.length; by++) if (TOO_WIDE[by].indexOf(line.charAt(i)) >= 0) pixels += by + 1;
        }
        return pixels;
    }

    @Override
    public Vector3f getBaseScale() {
        return fittedScale != null ? fittedScale : super.getBaseScale();
    }

    @Override
    public void updatePrimitiveText() {
        try {
            if (blank != null) fitPlate();
        } catch (LinkageError changedGeyser) {
            blank = null; // drawn as Geyser does
        }
        super.updatePrimitiveText();
        fittedScale = null;
    }

    /**
     * Java draws a background of (width + 1) x (10 per line) pixels of 1/40 block, stretched by the scale of each axis.
     * Bedrock's has the same size for the same spaces and lines (measured in game), so only their number has to change.
     */
    private void fitPlate() {
        Vector3f scale = super.getBaseScale();
        double sx = scale.mul(getRightRotation().rotate(Vector3f.UNIT_X)).length();
        double sy = scale.mul(getRightRotation().rotate(Vector3f.UNIT_Y)).length();
        if (sx < 1.0E-4 || sy < 1.0E-4) return;
        String[] javaLines = blank.split("\n", -1);
        int pixels = 0;
        for (String line : javaLines) {
            pixels = Math.max(pixels, line.chars().map(c -> c == ' ' || c == '\u00a0' ? 4 : 5).sum());
        }
        double width = (pixels + 1) * sx;
        double height = 10 * javaLines.length * sy;

        int bestSpaces = 1, bestLines = 1;
        double bestError = Double.MAX_VALUE;
        for (int lines = 1; lines <= MAX_TILES && bestError > CLOSE_ENOUGH; lines++) {
            double lineScale = height / (10.0 * lines);
            int spaces = (int) Math.max(1, Math.min(MAX_TILES, Math.round((width / lineScale - 1) / 4)));
            double error = Math.abs(Math.log((4 * spaces + 1) * lineScale / width));
            if (error < bestError) {
                bestError = error;
                bestSpaces = spaces;
                bestLines = lines;
            }
        }
        // Same area as the Java plate when the shape is not exact.
        double fitted = Math.sqrt(width * height / ((4.0 * bestSpaces + 1) * 10 * bestLines));
        String line = " ".repeat(bestSpaces);
        String text = String.join("\n", java.util.Collections.nCopies(bestLines, line));
        if (!text.equals(getText())) {
            plate = true;
            super.setLineWidth(new IntEntityMetadata(0, MetadataTypes.INT, Integer.MAX_VALUE));
            super.setTextMetadata(new ObjectEntityMetadata<>(0, MetadataTypes.COMPONENT, Component.text(text)));
        }
        fittedScale = Vector3f.from(fitted, fitted, fitted);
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
