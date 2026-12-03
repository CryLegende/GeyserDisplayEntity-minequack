package me.geyserextensionists.geyserdisplayentity.skyhand;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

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
