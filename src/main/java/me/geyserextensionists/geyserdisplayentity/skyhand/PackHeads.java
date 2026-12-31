package me.geyserextensionists.geyserdisplayentity.skyhand;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * SkyHand: the heads of the last pack given to Bedrock players, in pack-heads.txt (data folder). One more head changes the
 * pack's version, and every Bedrock player downloads it all again. So a start draws exactly the heads of the last pack, and
 * the new ones wait for one restart a day, between two hours (restart.heads-between): that restart deletes the file, and a
 * start without it takes every head known and writes it again. Without hours, every start takes every head, as before.
 * <p>
 * Line format: {@code <d or s>\t<skin hash>}, as in heads.txt.
 */
public final class PackHeads {

    private final Path file;
    private final LocalTime from;
    private final LocalTime to;
    private Map<HeadLibrary.Kind, List<String>> last;

    /** @param between « 06:15-09:00 »; null or empty for no hours */
    public PackHeads(Path file, String between) {
        this.file = file;
        if (between == null || between.isBlank()) {
            from = to = null;
            return;
        }
        String[] hours = between.split("-");
        if (hours.length != 2) throw new IllegalArgumentException("restart.heads-between: two hours like 06:15-09:00, not " + between);
        from = LocalTime.parse(hours[0].trim());
        to = LocalTime.parse(hours[1].trim());
    }

    public boolean hasHours() {
        return from != null;
    }

    public void load() throws IOException {
        if (from == null || !Files.isRegularFile(file)) return;
        Map<HeadLibrary.Kind, List<String>> read = new EnumMap<>(HeadLibrary.Kind.class);
        for (HeadLibrary.Kind kind : HeadLibrary.Kind.values()) read.put(kind, new ArrayList<>());
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] cols = line.split("\t");
            String hash = cols.length == 2 ? HeadLibrary.hashOf(cols[1]) : null;
            if (hash == null) continue;
            for (HeadLibrary.Kind kind : HeadLibrary.Kind.values()) {
                if (cols[0].equals(String.valueOf(kind.code()))) read.get(kind).add(hash);
            }
        }
        last = read;
    }

    /** The heads of this kind in the last pack; null when this start takes every head known. */
    public List<String> of(HeadLibrary.Kind kind) {
        return last == null ? null : last.get(kind);
    }

    /** Keeps what this start gave, unless it came from the file already. */
    public void keep(List<String> displays, List<String> skulls) throws IOException {
        if (from == null || last != null) return;
        StringBuilder text = new StringBuilder("# Heads of the pack Bedrock players have; delete this file and restart Geyser to take the new ones now\n");
        for (String hash : displays) text.append(HeadLibrary.Kind.DISPLAY.code()).append('\t').append(hash).append('\n');
        for (String hash : skulls) text.append(HeadLibrary.Kind.SKULL.code()).append('\t').append(hash).append('\n');
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** True when new heads may restart Geyser now: between the two hours, and not taken since the first of them. */
    public boolean mayTakeNew(LocalDateTime now) {
        if (from == null) return true;
        LocalDateTime opened = now.toLocalDate().atTime(from);
        if (now.isBefore(opened)) opened = opened.minusDays(1);
        LocalDateTime closed = opened.toLocalDate().atTime(to);
        if (!closed.isAfter(opened)) closed = closed.plusDays(1);
        if (!now.isBefore(closed)) return false;
        try {
            return !Files.isRegularFile(file)
                    || Files.getLastModifiedTime(file).toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime().isBefore(opened);
        } catch (IOException err) {
            return false;
        }
    }

    /** The next start takes every head known. */
    public void takeNew() throws IOException {
        if (from != null) Files.deleteIfExists(file);
    }
}
