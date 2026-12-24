package me.geyserextensionists.geyserdisplayentity.skyhand;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * SkyHand: Bedrock players keep joining while Microsoft doesn't answer.
 * <p>
 * Geyser checks each Bedrock login with public keys it reads from Microsoft, again every hour: without an answer nobody could
 * join any more. Here the last keys stay in use until new ones are read. Geyser also refuses to start without that service, so
 * {@link #reachable} is asked before a restart that can wait.
 * <p>
 * Reached by reflection: a Geyser build that changes this only turns it off, with one line in the log.
 */
final class MicrosoftKeys {

    private static final String LOGIN_CHECKS = "org.cloudburstmc.protocol.bedrock.util.EncryptionUtils";
    /** After a failed read, the old keys serve this long before the next try. */
    private static final long OLD_KEYS_SECONDS = 600;
    /** The login that needs new keys waits for them: a short timeout, and no second try. */
    private static final int TIMEOUT_MILLIS = 3000;

    private MicrosoftKeys() {
    }

    /**
     * Reads the keys now, and keeps them through an outage.
     *
     * @return null when it works, else what is missing
     */
    static String keep() {
        try {
            Object keys = field("JWKS");
            Object get = Class.forName("org.jose4j.http.Get").getConstructor().newInstance();
            get.getClass().getMethod("setConnectTimeout", int.class).invoke(get, TIMEOUT_MILLIS);
            get.getClass().getMethod("setReadTimeout", int.class).invoke(get, TIMEOUT_MILLIS);
            get.getClass().getMethod("setRetries", int.class).invoke(get, 0);
            keys.getClass().getMethod("setSimpleHttpGet", Class.forName("org.jose4j.http.SimpleGet")).invoke(keys, get);
            keys.getClass().getMethod("setRetainCacheOnErrorDuration", long.class).invoke(keys, OLD_KEYS_SECONDS);
            keys.getClass().getMethod("getJsonWebKeys").invoke(keys);
            return null;
        } catch (ReflectiveOperationException | LinkageError err) {
            return String.valueOf(err.getCause() == null ? err : err.getCause());
        }
    }

    /** Does Microsoft answer everything Geyser asks while it starts? True as well when this Geyser build asks something else. */
    static boolean reachable(HttpClient http) {
        try {
            for (String name : new String[]{"DISCOVERY_ENDPOINT", "JWKS_URL"}) {
                HttpResponse<Void> response = http.send(HttpRequest.newBuilder(URI.create((String) field(name)))
                        .timeout(Duration.ofSeconds(10)).header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() != 200) return false;
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError err) {
            return true;
        } catch (InterruptedException err) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception err) {
            return false;
        }
    }

    private static Object field(String name) throws ReflectiveOperationException {
        Field field = Class.forName(LOGIN_CHECKS).getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
