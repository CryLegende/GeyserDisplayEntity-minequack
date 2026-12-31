package me.geyserextensionists.geyserdisplayentity.skyhand;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.geysermc.geyser.entity.BedrockEntityDefinition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * SkyHand: Bedrock models that a plugin of the game server brings in its own jar, for what Java draws with displays and Bedrock
 * can't (a drawing made of text). The plugin's jar holds a folder bedrock/:
 * <ul>
 * <li>pack/... : files added to this extension's pack (entity, models, animations, textures);
 * <li>entities.json : {@code {"<entity>": {"properties": {"<property>": <highest value>, ...}, "above-feet": <blocks>}}}, whole
 * number properties from 0, and how high above the feet of the entity that wears it the model has its origin.
 * </ul>
 * The plugin then sends one item display whose item has the entity's name as its first custom model data string, and the
 * properties' values, in the order of entities.json, as its floats. The jars are those of heads.scan (config.yml).
 * <p>
 * As with the heads (see {@link PackHeads}), a changed file waits for the one restart a day that may change the pack: what the
 * last pack had is kept in models/ (data folder).
 */
public final class PackModels {

    /** An entity of the pack: its definition once registered, its properties in order with their highest value. */
    public static final class Model {
        private final String identifier;
        private final Map<String, Integer> properties;
        private final float aboveFeet;
        private BedrockEntityDefinition definition;

        private Model(String identifier, Map<String, Integer> properties, float aboveFeet) {
            this.identifier = identifier;
            this.properties = properties;
            this.aboveFeet = aboveFeet;
        }

        public String identifier() {
            return identifier;
        }

        public Map<String, Integer> properties() {
            return properties;
        }

        public float aboveFeet() {
            return aboveFeet;
        }

        public BedrockEntityDefinition definition() {
            return definition;
        }

        public void define(BedrockEntityDefinition registered) {
            definition = registered;
        }
    }

    private static final String FOLDER = "bedrock/", PACK = "pack/", ENTITIES = "entities.json";
    private static volatile Map<String, Model> models = Map.of();

    private final Path kept;
    /** What the jars hold now, by jar name without its version, then by file. */
    private final Map<String, byte[]> found = new TreeMap<>();
    private Map<String, byte[]> used = Map.of();

    public PackModels(Path kept) {
        this.kept = kept;
    }

    /** The model of this name, null when the pack has none or it couldn't be registered. */
    public static Model of(String identifier) {
        Model model = models.get(identifier);
        return model == null || model.definition == null ? null : model;
    }

    /** Reads the models of the jars of these places ({@code .../*.jar}) changed after {@code since}; the newest jar wins. */
    public synchronized void scan(List<String> places, long since) throws IOException {
        List<Path> jars = new ArrayList<>();
        for (String place : places) {
            if (!place.endsWith("/*.jar")) continue;
            Path folder = Path.of(place.substring(0, place.length() - 6));
            // (the scan of the heads says it when a folder is missing)
            if (!Files.isDirectory(folder)) continue;
            try (Stream<Path> list = Files.list(folder)) {
                list.filter(f -> f.toString().endsWith(".jar") && f.toFile().lastModified() >= since).forEach(jars::add);
            }
        }
        jars.sort(Comparator.comparingLong(f -> f.toFile().lastModified()));
        for (Path jar : jars) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (ZipEntry entry : zip.stream().filter(e -> !e.isDirectory() && e.getName().startsWith(FOLDER)).toList()) {
                    String name = entry.getName().substring(FOLDER.length());
                    if (name.equals(ENTITIES)) name = ENTITIES + "/" + jar.getFileName().toString().replaceFirst("[-_ ]?v?[0-9][0-9.]*.*\\.jar$|\\.jar$", "");
                    else if (!name.startsWith(PACK)) continue;
                    found.put(name, zip.getInputStream(entry).readAllBytes());
                }
            } catch (IOException unreadable) {
                // a jar being replaced: read again at the next round, its date is newer
            }
        }
    }

    /** Settles the models of this start: those of the last pack when {@code same}, otherwise what the jars hold, kept for the next starts. */
    public synchronized void settle(boolean same) throws IOException {
        if (same) {
            used = Files.isDirectory(kept) ? read() : Map.of();
        } else {
            used = new TreeMap<>(found);
            if (Files.isDirectory(kept)) {
                try (Stream<Path> old = Files.walk(kept)) {
                    for (Path file : old.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
            for (Map.Entry<String, byte[]> file : used.entrySet()) {
                Path to = kept.resolve(file.getKey()).normalize();
                if (!to.startsWith(kept.normalize())) throw new IOException("a file outside the pack: " + file.getKey());
                Files.createDirectories(to.getParent());
                Files.write(to, file.getValue());
            }
        }
        Map<String, Model> read = new TreeMap<>();
        for (Map.Entry<String, byte[]> file : used.entrySet()) {
            if (!file.getKey().startsWith(ENTITIES)) continue;
            JsonObject entities = JsonParser.parseString(new String(file.getValue(), StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entity : entities.entrySet()) {
                JsonObject about = entity.getValue().getAsJsonObject();
                Map<String, Integer> properties = new LinkedHashMap<>();
                about.getAsJsonObject("properties").entrySet().forEach(p -> properties.put(p.getKey(), p.getValue().getAsInt()));
                read.put(entity.getKey(), new Model(entity.getKey(), properties, about.get("above-feet").getAsFloat()));
            }
        }
        models = Map.copyOf(read);
    }

    private Map<String, byte[]> read() throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(kept)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                files.put(kept.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
        }
        return files;
    }

    public List<Model> all() {
        return List.copyOf(models.values());
    }

    /** The files to add to the pack, by their path in it. */
    public synchronized Map<String, byte[]> packFiles() {
        Map<String, byte[]> files = new TreeMap<>();
        used.forEach((name, data) -> {
            if (name.startsWith(PACK)) files.put(name.substring(PACK.length()), data);
        });
        return files;
    }

    /** Whether the jars hold something else than the pack of this start. */
    public synchronized boolean waiting() {
        return !found.keySet().equals(used.keySet()) || found.entrySet().stream().anyMatch(file -> !Arrays.equals(file.getValue(), used.get(file.getKey())));
    }
}
