package me.geyserextensionists.geyserdisplayentity.skyhand;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * SkyHand: player skins kept in skins/&lt;hash&gt;.png of the data folder, downloaded once from Mojang's skin server, one at a
 * time on a background thread. A skin that can't be downloaded is tried again a day later.
 */
public final class SkinStore {

    private static final String SKIN_SERVER = "https://textures.minecraft.net/texture/";
    private static final long RETRY_AFTER_MS = Duration.ofDays(1).toMillis();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};

    private final Path folder;
    private final Consumer<String> warn;
    private final Consumer<String> absent;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GeyserDisplayEntity skins");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> failedAt = new ConcurrentHashMap<>();

    /** @param absent told the hashes Mojang has no picture for (HTTP 404) */
    public SkinStore(Path folder, Consumer<String> warn, Consumer<String> absent) {
        this.folder = folder;
        this.warn = warn;
        this.absent = absent;
    }

    private Path path(String hash) {
        return folder.resolve(hash + ".png");
    }

    public boolean has(String hash) {
        return Files.isRegularFile(path(hash));
    }

    /** Downloads the skin in the background, unless it is here, already on its way, or failed less than a day ago. */
    public void fetch(String hash) {
        if (has(hash)) return;
        Long failed = failedAt.get(hash);
        if (failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_MS) return;
        if (!queued.add(hash)) return;
        worker.execute(() -> {
            try {
                download(hash);
                failedAt.remove(hash);
            } catch (IOException | RuntimeException err) {
                failedAt.put(hash, System.currentTimeMillis());
                if (err instanceof java.io.FileNotFoundException) {
                    absent.accept(hash);
                    return;
                }
                warn.accept("Couldn't download the skin " + hash + ": " + err.getMessage());
            } catch (InterruptedException err) {
                Thread.currentThread().interrupt();
            } finally {
                queued.remove(hash);
            }
        });
    }

    private void download(String hash) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(SKIN_SERVER + hash)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", "GeyserDisplayEntity").GET().build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        byte[] body = response.body();
        if (response.statusCode() == 404) throw new java.io.FileNotFoundException(hash);
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        if (body.length < PNG.length || body[0] != PNG[0] || body[1] != PNG[1] || body[2] != PNG[2] || body[3] != PNG[3]) {
            throw new IOException("not a PNG");
        }
        Files.createDirectories(folder);
        Path temp = folder.resolve(hash + ".png.tmp");
        Files.write(temp, body);
        Files.move(temp, path(hash), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** The skin, or null when it isn't here or can't be read. */
    public BufferedImage read(String hash) {
        try {
            return has(hash) ? ImageIO.read(path(hash).toFile()) : null;
        } catch (IOException err) {
            return null;
        }
    }

    public void stop() {
        worker.shutdownNow();
    }
}
