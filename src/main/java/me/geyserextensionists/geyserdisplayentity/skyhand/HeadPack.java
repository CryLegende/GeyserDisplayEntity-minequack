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
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * SkyHand: this extension's pack with the faces of player heads added, built at each start from the pack in the jar. Every
 * head becomes a box of 8 x 8 x 8 pixels whose six faces are textures of the pack, so a head in an item display is drawn
 * with its real size and rotation instead of the upright skull entity.
 * <p>
 * Faces follow the item model's space before the item display's half turn: the face looks to +Z (south), the head's right
 * side is on -X (west). Each face texture is the 8 x 8 face itself, drawn whole on the box (flag 16 of geyser:b_flags,
 * added to the cube's render controllers here). The hat layer is drawn over the head; Java draws it 0.25 px bigger on
 * every side, so a head with a hat gets an 8.5 px box.
 */
public final class HeadPack {

    /** The texture numbers of a head's faces (north, south, east, west, up, down), and whether its hat layer shows. */
    public record Faces(int[] textures, boolean hat) {
    }

    /** The pack, the heads it draws, and the skins that couldn't be used (missing or not a skin). */
    public record Result(byte[] pack, Map<String, Faces> heads, int skipped) {
    }

    private static final String ITEM_ENTITY = "entity/item_display.entity.json";
    private static final String BLOCK_ENTITY = "entity/block_display.entity.json";
    private static final String RENDER_CONTROLLERS = "render_controllers/geyser_block.render_controllers.json";
    private static final String MANIFEST = "manifest.json";
    private static final String HEAD_FLAG = "(math.mod(math.floor(q.property('geyser:b_flags') / 16), 2) == 1)";
    // Skin regions (x, y) of the 8 x 8 head faces, for each box face in model space (front = south), in texture order
    private static final int[][] FACES = {{24, 8}, {8, 8}, {16, 8}, {0, 8}, {8, 0}, {16, 0}};
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private HeadPack() {
    }

    private record Pixels(int[] argb) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Pixels p && Arrays.equals(argb, p.argb);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(argb);
        }
    }

    public static Result build(InputStream basePack, List<String> hashes, Function<String, BufferedImage> skins) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(basePack)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (!entry.isDirectory()) files.put(entry.getName(), zip.readAllBytes());
            }
        }
        JsonObject item = json(files, ITEM_ENTITY);
        JsonObject block = json(files, BLOCK_ENTITY);
        JsonObject itemTextures = textures(item);
        int count = 0;
        for (String key : itemTextures.keySet()) {
            if (key.length() > 1 && key.charAt(0) == 't' && key.substring(1).chars().allMatch(Character::isDigit)) {
                count = Math.max(count, Integer.parseInt(key.substring(1)) + 1);
            }
        }

        Map<Pixels, Integer> seen = new HashMap<>();
        Map<String, Faces> heads = new LinkedHashMap<>();
        int skipped = 0;
        for (String hash : hashes) {
            BufferedImage skin = skins.apply(hash);
            if (skin == null || skin.getWidth() != 64 || (skin.getHeight() != 32 && skin.getHeight() != 64)) {
                skipped++;
                continue;
            }
            boolean hat = hatUsed(skin);
            int[] textures = new int[6];
            for (int f = 0; f < 6; f++) {
                int[] face = face(skin, FACES[f][0], FACES[f][1], hat);
                Integer index = seen.get(new Pixels(face));
                if (index == null) {
                    index = count++;
                    seen.put(new Pixels(face), index);
                    files.put("textures/geyser_display/heads/" + index + ".png", png(face));
                    for (JsonObject entity : List.of(item, block)) {
                        textures(entity).addProperty("t" + index, "textures/geyser_display/heads/" + index);
                    }
                }
                textures[f] = index;
            }
            heads.put(hash, new Faces(textures, hat));
        }
        files.put(ITEM_ENTITY, GSON.toJson(item).getBytes(StandardCharsets.UTF_8));
        files.put(BLOCK_ENTITY, GSON.toJson(block).getBytes(StandardCharsets.UTF_8));

        JsonObject controllers = json(files, RENDER_CONTROLLERS);
        for (Map.Entry<String, JsonElement> entry : controllers.getAsJsonObject("render_controllers").entrySet()) {
            JsonObject controller = entry.getValue().getAsJsonObject();
            JsonArray array = controller.getAsJsonObject("arrays").getAsJsonObject("textures").getAsJsonArray("Array.textures");
            for (int i = array.size(); i < count; i++) array.add("Texture.t" + i);
            // A head face is its whole texture, whatever the box size (8 or 8.5 px)
            JsonObject uv = controller.getAsJsonObject("uv_anim");
            if (uv != null && !uv.getAsJsonArray("offset").get(0).getAsString().contains(HEAD_FLAG)) {
                uv.add("offset", conditional(uv.getAsJsonArray("offset"), "0"));
                uv.add("scale", conditional(uv.getAsJsonArray("scale"), "1"));
            }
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

    private static JsonObject textures(JsonObject entity) {
        return entity.getAsJsonObject("minecraft:client_entity").getAsJsonObject("description").getAsJsonObject("textures");
    }

    private static JsonArray conditional(JsonArray expressions, String whenHead) {
        JsonArray out = new JsonArray();
        for (JsonElement expression : expressions) out.add(HEAD_FLAG + " ? " + whenHead + " : (" + expression.getAsString() + ")");
        return out;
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

    private static byte[] png(int[] argb) throws IOException {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 8, 8, argb, 0, 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
