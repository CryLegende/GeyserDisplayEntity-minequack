package me.geyserextensionists.geyserdisplayentity.skyhand;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.util.PlatformType;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * SkyHand, Geyser Standalone only: keeps Geyser up to date and fresh from the inside, with nothing outside its folder.
 * <ul>
 *   <li>Downloads each new Geyser build (checked against the sha256 the download server gives) over the running jar: the
 *   running Geyser keeps the old file open, the next start uses the new one.</li>
 *   <li>Restarts Geyser when no Bedrock player is connected and something waits for a start (a downloaded build, new
 *   heads), or when Geyser has run for max-days (a renewed certificate, anything read at start). The start script loops
 *   and launches Geyser again. Such a restart waits while Microsoft doesn't answer: Geyser can't start without it.</li>
 *   <li>Keeps the keys that check Bedrock logins when Microsoft doesn't answer ({@link MicrosoftKeys}).</li>
 * </ul>
 * Everything Geyser-internal is reached by reflection: a Geyser build that changes it only turns the part off, with one
 * line in the log.
 */
public final class Maintenance {

    public record Settings(boolean restart, int minUptimeMinutes, int maxDays, boolean updates, int checkHours, String api) {
    }

    private final Settings settings;
    private final BooleanSupplier headsWaiting;
    private final Runnable beforeStop;
    private final Consumer<String> info;
    private final Consumer<String> warn;
    private final long startedAt = System.currentTimeMillis();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GeyserDisplayEntity maintenance");
        thread.setDaemon(true);
        return thread;
    });
    private volatile String downloadedBuild;
    private volatile boolean stopping;
    private boolean postponed;

    /**
     * @param headsWaiting true when heads noted since the start are waiting for one
     * @param beforeStop   saves what must be kept before Geyser stops
     */
    public Maintenance(Settings settings, BooleanSupplier headsWaiting, Runnable beforeStop, Consumer<String> info, Consumer<String> warn) {
        this.settings = settings;
        this.headsWaiting = headsWaiting;
        this.beforeStop = beforeStop;
        this.info = info;
        this.warn = warn;
    }

    /** Starts the checks; does nothing outside Geyser Standalone (a restart there would stop the whole proxy or server). */
    public void start() {
        if (GeyserApi.api().platformType() != PlatformType.STANDALONE) {
            info.accept("Geyser isn't standalone: no automatic updates nor restarts");
            return;
        }
        timer.execute(() -> {
            String missing = MicrosoftKeys.keep();
            if (missing == null) info.accept("Bedrock logins are still checked with the last keys when Microsoft doesn't answer");
            else warn.accept("Bedrock players can't join while Microsoft doesn't answer, on this Geyser build: " + missing);
        });
        if (settings.restart()) timer.scheduleWithFixedDelay(this::checkRestart, 1, 1, TimeUnit.MINUTES);
        if (settings.updates()) timer.scheduleWithFixedDelay(this::checkUpdate, 5, Math.max(1, settings.checkHours()) * 60L, TimeUnit.MINUTES);
        info.accept("Geyser build " + runningBuild() + ": " + (settings.updates() ? "updates checked every " + Math.max(1, settings.checkHours()) + " h" : "updates off")
                + ", " + (settings.restart() ? "restarts when nobody is connected from Bedrock and something waits (at least every "
                + settings.maxDays() + " days)" : "restarts off"));
    }

    public void stop() {
        timer.shutdownNow();
    }

    private void checkRestart() {
        try {
            if (stopping) return;
            long uptime = System.currentTimeMillis() - startedAt;
            if (uptime < TimeUnit.MINUTES.toMillis(settings.minUptimeMinutes())) return;
            List<String> reasons = new ArrayList<>();
            if (downloadedBuild != null) reasons.add("Geyser build " + downloadedBuild + " downloaded");
            if (headsWaiting.getAsBoolean()) reasons.add("new player heads");
            if (settings.maxDays() > 0 && uptime >= TimeUnit.DAYS.toMillis(settings.maxDays())) reasons.add(settings.maxDays() + " days without a restart");
            if (reasons.isEmpty() || !GeyserApi.api().onlineConnections().isEmpty()) return;
            if (!MicrosoftKeys.reachable(http)) {
                if (!postponed) warn.accept("Restart postponed (" + String.join(", ", reasons) + "): Microsoft doesn't answer, Geyser couldn't start again");
                postponed = true;
                return;
            }
            stopping = true;
            info.accept("Restarting Geyser, nobody is connected from Bedrock: " + String.join(", ", reasons));
            try {
                beforeStop.run();
            } catch (RuntimeException err) {
                warn.accept("Couldn't save before the restart: " + err);
            }
            shutdownGeyser();
        } catch (RuntimeException | LinkageError err) {
            warn.accept("Restart check failed: " + err);
        }
    }

    /** What « geyser stop » does: the bootstrap's own shutdown (Standalone exits, the start script launches it again). */
    private void shutdownGeyser() {
        Thread thread = new Thread(() -> {
            try {
                Class<?> impl = Class.forName("org.geysermc.geyser.GeyserImpl");
                Object geyser = impl.getMethod("getInstance").invoke(null);
                Object bootstrap = impl.getMethod("getBootstrap").invoke(geyser);
                bootstrap.getClass().getMethod("onGeyserShutdown").invoke(bootstrap);
            } catch (ReflectiveOperationException | LinkageError err) {
                warn.accept("Couldn't stop Geyser for the restart (" + err + "); stopping the process instead");
                System.exit(0);
            }
        }, "GeyserDisplayEntity restart");
        thread.start();
    }

    private void checkUpdate() {
        try {
            String running = runningBuild();
            if (running == null) return;
            // the latest build's own address (the download server redirects there): its jar is the one the sha256 is for
            HttpResponse<String> answer = get(settings.api());
            JsonObject latest = JsonParser.parseString(answer.body()).getAsJsonObject();
            int build = latest.get("build").getAsInt();
            if (build <= Integer.parseInt(running) || String.valueOf(build).equals(downloadedBuild)) return;
            String sha256 = latest.getAsJsonObject("downloads").getAsJsonObject("standalone").get("sha256").getAsString();
            Path jar = runningJar();
            if (jar == null) return;
            Path temp = jar.resolveSibling(jar.getFileName() + ".download");
            try {
                String got = download(answer.uri() + "/downloads/standalone", temp);
                if (!got.equalsIgnoreCase(sha256)) {
                    warn.accept("Geyser build " + build + " ignored: its sha256 doesn't match the download server's");
                    return;
                }
                // a new file over the jar: the running Geyser keeps reading the old one, the next start uses this one
                Files.move(temp, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                downloadedBuild = String.valueOf(build);
                info.accept("Geyser build " + build + " downloaded (running " + running + "), used at the next restart");
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException | LinkageError err) {
            warn.accept("Geyser update check failed: " + err.getMessage());
        } catch (InterruptedException err) {
            Thread.currentThread().interrupt();
        }
    }

    private static String runningBuild() {
        try {
            Object build = Class.forName("org.geysermc.geyser.GeyserImpl").getField("BUILD_NUMBER").get(null);
            String text = String.valueOf(build).trim();
            return text.chars().allMatch(Character::isDigit) && !text.isEmpty() ? text : null;
        } catch (ReflectiveOperationException | LinkageError err) {
            return null;
        }
    }

    private static Path runningJar() {
        try {
            Path jar = Path.of(Class.forName("org.geysermc.geyser.GeyserImpl").getProtectionDomain().getCodeSource().getLocation().toURI());
            return Files.isRegularFile(jar) && jar.getFileName().toString().endsWith(".jar") ? jar : null;
        } catch (Exception err) {
            return null;
        }
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "GeyserDisplayEntity").GET().build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " for " + url);
        return response;
    }

    /** Downloads into {@code target}; returns the sha256 of what was written. */
    private String download(String url, Path target) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3))
                .header("User-Agent", "GeyserDisplayEntity").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " for " + url);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream in = new DigestInputStream(body, sha)) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException err) {
            throw new IllegalStateException(err);
        }
    }
}
