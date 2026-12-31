package me.geyserextensionists.geyserdisplayentity.skyhand;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * SkyHand: every player head skin Geyser had to draw for a Bedrock player, kept between starts in heads.txt (data folder).
 * Nothing is listed by hand: a head is noted when Geyser meets it. A head in a display is drawn by this extension's block
 * cube (its faces go in the pack at the next start); a head Geyser translates itself (in an inventory, placed in the world)
 * becomes a Geyser custom skull at the next start. A skin not seen for forget-after-days is dropped.
 * <p>
 * Line format: {@code <skin hash>\t<d, s or ds>\t<last seen, epoch day>}.
 */
public final class HeadLibrary {

    public enum Kind {
        DISPLAY('d'),
        SKULL('s');

        private final char code;

        Kind(char code) {
            this.code = code;
        }

        char code() {
            return code;
        }
    }

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{32,128}");

    private static final class Entry {
        private final Set<Kind> kinds = EnumSet.noneOf(Kind.class);
        private volatile long lastSeen;
    }

    private final Path file;
    private final int forgetAfterDays;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private volatile boolean dirty;

    public HeadLibrary(Path file, int forgetAfterDays) {
        this.file = file;
        this.forgetAfterDays = forgetAfterDays;
    }

    /** The skin hash of a textures.minecraft.net URL or of a bare hash, lower case; null when it isn't one. */
    public static String hashOf(String urlOrHash) {
        if (urlOrHash == null) return null;
        String hash = urlOrHash.substring(urlOrHash.lastIndexOf('/') + 1).trim().toLowerCase(Locale.ROOT);
        return HASH.matcher(hash).matches() ? hash : null;
    }

    private static long today() {
        return LocalDate.now(ZoneOffset.UTC).toEpochDay();
    }

    /** Reads heads.txt; lines that can't be read and skins not seen for too long are left out. */
    public int load() throws IOException {
        entries.clear();
        if (!Files.isRegularFile(file)) return 0;
        long oldest = forgetAfterDays > 0 ? today() - forgetAfterDays : Long.MIN_VALUE;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] cols = line.split("\t");
            if (cols.length < 3) continue;
            String hash = hashOf(cols[0]);
            long seen;
            try {
                seen = Long.parseLong(cols[2].trim());
            } catch (NumberFormatException err) {
                continue;
            }
            if (hash == null || seen < oldest) {
                dirty = true;
                continue;
            }
            Entry entry = entries.computeIfAbsent(hash, h -> new Entry());
            for (Kind kind : Kind.values()) {
                if (cols[1].indexOf(kind.code) >= 0) entry.kinds.add(kind);
            }
            entry.lastSeen = Math.max(entry.lastSeen, seen);
        }
        return entries.size();
    }

    /**
     * Notes that Geyser drew this skin for a Bedrock player; true when the skin is new for this kind of head. Cheap when
     * nothing changes: Geyser calls it on every head it translates.
     */
    public boolean note(String hash, Kind kind) {
        Entry entry = entries.computeIfAbsent(hash, h -> new Entry());
        boolean added;
        synchronized (entry) {
            added = entry.kinds.add(kind);
        }
        long day = today();
        if (entry.lastSeen != day) {
            entry.lastSeen = day;
            dirty = true;
        }
        if (added) dirty = true;
        return added;
    }

    // a textures.minecraft.net address, or the hash alone as our plugins write it
    private static final Pattern IN_TEXT = Pattern.compile("(?:texture/|(?<![0-9a-zA-Z]))([0-9a-f]{50,64})(?![0-9a-zA-Z])");
    // A head's textures value is base64 of a JSON object: it starts with {" or a brace and a space or line end
    private static final Pattern TEXT_FILE = Pattern.compile(".*\\.(yml|json|txt)");
    private static final Pattern BASE64 = Pattern.compile("(?:eyJ|eyAi|ewog|ewoi)[A-Za-z0-9+/]{60,}");

    /**
     * Notes the heads written in the files of a folder (models of the game server's plugins), as heads in a display: they are
     * right the first time a Bedrock player meets them. Only the .yml, .json and .txt files changed after {@code since}. A place
     * that ends with /*.jar gives the same files inside the jars of that folder (the models a plugin brings with it). Returns the
     * skins that are new.
     */
    public List<String> scan(String place, long since) throws IOException {
        List<String> added = new ArrayList<>();
        if (place.endsWith("/*.jar")) {
            List<Path> jars;
            try (Stream<Path> list = Files.list(Path.of(place.substring(0, place.length() - 6)))) {
                jars = list.filter(f -> f.toString().endsWith(".jar")).toList();
            }
            for (Path jar : jars) {
                if (Files.getLastModifiedTime(jar).toMillis() < since) continue;
                try (ZipFile zip = new ZipFile(jar.toFile())) {
                    for (ZipEntry entry : zip.stream().filter(e -> TEXT_FILE.matcher(e.getName()).matches() && e.getSize() < 16 << 20).toList()) {
                        noteAll(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.ISO_8859_1), added);
                    }
                } catch (IOException unreadable) {
                    // a jar being replaced: read again at the next round, its date is newer
                }
            }
            return added;
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(Path.of(place), 8)) {
            files = walk.filter(f -> TEXT_FILE.matcher(f.toString()).matches()).toList();
        }
        for (Path f : files) {
            if (!Files.isRegularFile(f) || Files.getLastModifiedTime(f).toMillis() < since) continue;
            // ISO-8859-1 reads any byte; only ASCII is looked for
            noteAll(Files.readString(f, StandardCharsets.ISO_8859_1), added);
        }
        return added;
    }

    private void noteAll(String text, List<String> added) {
        noteIn(text, added);
        Matcher value = BASE64.matcher(text);
        while (value.find()) {
            String code = value.group();
            noteIn(new String(Base64.getDecoder().decode(code.substring(0, code.length() / 4 * 4)), StandardCharsets.ISO_8859_1), added);
        }
    }

    /** Drops a skin Mojang doesn't have (a hash found in a file that was something else). */
    public void forget(String hash) {
        if (entries.remove(hash) != null) dirty = true;
    }

    private void noteIn(String text, List<String> added) {
        Matcher found = IN_TEXT.matcher(text);
        while (found.find()) {
            if (note(found.group(1), Kind.DISPLAY)) added.add(found.group(1));
        }
    }

    /** The skins of a kind, sorted (the pack gets the same texture numbers while the list doesn't change). */
    public List<String> hashes(Kind kind) {
        List<String> out = new ArrayList<>();
        entries.forEach((hash, entry) -> {
            synchronized (entry) {
                if (entry.kinds.contains(kind)) out.add(hash);
            }
        });
        out.sort(null);
        return out;
    }

    public int size() {
        return entries.size();
    }

    /** Writes heads.txt when something changed, in one go (temporary file, then a rename). */
    public synchronized void save() throws IOException {
        if (!dirty) return;
        dirty = false;
        StringBuilder text = new StringBuilder("# Player head skins Geyser drew for Bedrock players: hash, d = in a display, s = custom skull, last seen (epoch day)\n");
        List<String> hashes = new ArrayList<>(entries.keySet());
        hashes.sort(null);
        for (String hash : hashes) {
            Entry entry = entries.get(hash);
            StringBuilder kinds = new StringBuilder();
            synchronized (entry) {
                for (Kind kind : entry.kinds) kinds.append(kind.code);
            }
            text.append(hash).append('\t').append(kinds).append('\t').append(entry.lastSeen).append('\n');
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
