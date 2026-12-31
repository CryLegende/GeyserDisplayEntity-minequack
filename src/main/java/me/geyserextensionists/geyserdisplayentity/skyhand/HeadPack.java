package me.geyserextensionists.geyserdisplayentity.skyhand;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * SkyHand: this extension's pack with the faces of player heads added, built at each start from the pack in the jar. A
 * head is drawn as a cube of the pack, so a head in an item display has its real size and rotation instead of the upright
 * skull entity.
 * <p>
 * All the heads are tiles of one image: six faces of 8 x 8, side by side in the order of the pack's head geometries (north,
 * south, east, west, up, down). With an image each, the client drew thousands of them one by one. They follow the item model's space before the item display's half turn: the face looks to +Z
 * (south), the head's right side is on -X (west). The hat layer is drawn over the head, on the bigger cube Java gives it.
 */
public final class HeadPack {

    /** The number of a head's tile, and whether its hat layer shows. */
    public record Head(int texture, boolean hat) {
    }

    /** The pack, the heads it draws, and the skins that couldn't be used (missing or not a skin). */
    public record Result(byte[] pack, Map<String, Head> heads, int skipped) {
    }

    private static final String RENDER_CONTROLLERS = "render_controllers/geyser_block.render_controllers.json";
    private static final List<String> HEAD_CONTROLLERS = List.of("controller.render.geyser_head", "controller.render.geyser_hat");
    // Heads side by side in the image: 42 x 48 pixels, just under the 2048 every phone accepts
    private static final int COLUMNS = 42;
    private static final String MANIFEST = "manifest.json";
    // Skin regions (x, y) of the 8 x 8 head faces, for each box face in model space (front = south), in texture order
    private static final int[][] FACES = {{24, 8}, {8, 8}, {16, 8}, {0, 8}, {8, 0}, {16, 0}};
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private HeadPack() {
    }

    public static Result build(InputStream basePack, Map<String, byte[]> added, List<String> hashes, Function<String, BufferedImage> skins) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(basePack)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (!entry.isDirectory()) files.put(entry.getName(), zip.readAllBytes());
            }
        }
        files.putAll(added);
        Map<String, Head> heads = new LinkedHashMap<>();
        int skipped = 0;
        int rows = Math.max(1, (hashes.size() + COLUMNS - 1) / COLUMNS);
        BufferedImage all = new BufferedImage(COLUMNS * 8 * FACES.length, rows * 8, BufferedImage.TYPE_INT_ARGB);
        for (String hash : hashes) {
            BufferedImage skin = skins.apply(hash);
            if (skin == null || skin.getWidth() != 64 || (skin.getHeight() != 32 && skin.getHeight() != 64)) {
                skipped++;
                continue;
            }
            boolean hat = hatUsed(skin);
            int index = heads.size();
            int x = index % COLUMNS * 8 * FACES.length, y = index / COLUMNS * 8;
            for (int f = 0; f < FACES.length; f++) all.setRGB(x + 8 * f, y, 8, 8, face(skin, FACES[f][0], FACES[f][1], hat), 0, 8);
            heads.put(hash, new Head(index, hat));
        }
        files.put("textures/geyser_display/heads.png", png(all));

        JsonObject controllers = json(files, RENDER_CONTROLLERS);
        for (String name : HEAD_CONTROLLERS) {
            JsonObject tile = new JsonObject();
            tile.add("offset", pair("math.mod(q.property('geyser:b_texture'), " + COLUMNS + ") / " + COLUMNS,
                    "math.floor(q.property('geyser:b_texture') / " + COLUMNS + ") / " + rows));
            tile.add("scale", pair("1 / " + COLUMNS, "1 / " + rows));
            controllers.getAsJsonObject("render_controllers").getAsJsonObject(name).add("uv_anim", tile);
        }
        files.put(RENDER_CONTROLLERS, GSON.toJson(controllers).getBytes(StandardCharsets.UTF_8));

        // A Bedrock client keeps a pack by uuid + version and never downloads the same version again: the version comes
        // from the content, so any change gets a new one and an unchanged list keeps the one the clients already have
        JsonObject manifest = json(files, MANIFEST);
        int digest = digest(files);
        JsonArray version = manifest.getAsJsonObject("header").getAsJsonArray("version");
        JsonArray newVersion = new JsonArray();
        newVersion.add(version.get(0).getAsInt());
        newVersion.add(1000 + Integer.remainderUnsigned(digest, 60000));
        newVersion.add(Integer.remainderUnsigned(Integer.divideUnsigned(digest, 60000), 60000));
        manifest.getAsJsonObject("header").add("version", newVersion);
        if (manifest.has("modules")) {
            for (JsonElement module : manifest.getAsJsonArray("modules")) module.getAsJsonObject().add("version", newVersion.deepCopy());
        }
        files.put(MANIFEST, GSON.toJson(manifest).getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream out = new ByteArrayOutputStream(8 << 20);
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            LocalDateTime fixed = LocalDateTime.of(2020, 1, 1, 0, 0);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(fixed);
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return new Result(out.toByteArray(), heads, skipped);
    }

    private static JsonObject json(Map<String, byte[]> files, String name) throws IOException {
        byte[] data = files.get(name);
        if (data == null) throw new IOException(name + " is missing from the pack");
        return JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static JsonArray pair(String x, String y) {
        JsonArray pair = new JsonArray();
        pair.add(x);
        pair.add(y);
        return pair;
    }

    private static int digest(Map<String, byte[]> files) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-1");
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                if (file.getKey().equals(MANIFEST)) continue;
                sha.update(file.getKey().getBytes(StandardCharsets.UTF_8));
                sha.update(file.getValue());
            }
            byte[] hash = sha.digest();
            return ((hash[0] & 0xFF) << 24) | ((hash[1] & 0xFF) << 16) | ((hash[2] & 0xFF) << 8) | (hash[3] & 0xFF);
        } catch (NoSuchAlgorithmException err) {
            throw new IllegalStateException(err);
        }
    }

    /** Whether the hat layer draws anything; an old 64 x 32 skin with a fully opaque hat area has no hat (as on Java). */
    private static boolean hatUsed(BufferedImage skin) {
        boolean any = false;
        boolean seeThrough = false;
        for (int y = 0; y < 16; y++) {
            for (int x = 32; x < 64; x++) {
                int alpha = skin.getRGB(x, y) >>> 24;
                if (alpha > 0) any = true;
                if (alpha < 128) seeThrough = true;
            }
        }
        return any && !(skin.getHeight() == 32 && !seeThrough);
    }

    /** The 8 x 8 face at (x, y), with the hat face (x + 32, y) drawn over it when the hat shows. */
    private static int[] face(BufferedImage skin, int x, int y, boolean hat) {
        int[] out = new int[64];
        for (int dy = 0; dy < 8; dy++) {
            for (int dx = 0; dx < 8; dx++) {
                int base = skin.getRGB(x + dx, y + dy);
                out[dy * 8 + dx] = hat ? over(skin.getRGB(x + 32 + dx, y + dy), base) : base;
            }
        }
        return out;
    }

    /** {@code top} drawn over {@code bottom} (ARGB, straight alpha). */
    private static int over(int top, int bottom) {
        double ta = (top >>> 24) / 255.0;
        double ba = (bottom >>> 24) / 255.0;
        double a = ta + ba * (1 - ta);
        if (a <= 0) return 0;
        int r = channel(top >> 16, bottom >> 16, ta, ba, a);
        int g = channel(top >> 8, bottom >> 8, ta, ba, a);
        int b = channel(top, bottom, ta, ba, a);
        return ((int) Math.round(a * 255) << 24) | (r << 16) | (g << 8) | b;
    }

    private static int channel(int top, int bottom, double ta, double ba, double a) {
        double value = ((top & 0xFF) * ta + (bottom & 0xFF) * ba * (1 - ta)) / a;
        return (int) Math.max(0, Math.min(255, Math.round(value)));
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(512);
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
