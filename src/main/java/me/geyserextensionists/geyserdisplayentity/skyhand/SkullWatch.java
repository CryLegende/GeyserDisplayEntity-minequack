package me.geyserextensionists.geyserdisplayentity.skyhand;

import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * SkyHand: sees every skin Geyser looks up among its custom skulls, i.e. every player head it translates for a Bedrock
 * player (in an inventory, a menu, placed in the world). A skin Geyser doesn't know is drawn as Steve's head until it is
 * registered as a custom skull at the next start.
 * <p>
 * Geyser keeps its custom skulls in an internal registry (BlockRegistries.CUSTOM_SKULLS, a map from skin hash): it is
 * reached by reflection, so a Geyser build that changes it only turns this off, with one line in the log.
 */
public final class SkullWatch {

    private SkullWatch() {
    }

    /** Puts the watch on Geyser's custom skulls; null when it is on, else why it couldn't be. */
    public static String install(Consumer<String> seen) {
        try {
            Class<?> registries = Class.forName("org.geysermc.geyser.registry.BlockRegistries");
            Object registry = registries.getField("CUSTOM_SKULLS").get(null);
            Method get = registry.getClass().getMethod("get");
            Method set = null;
            for (Method method : registry.getClass().getMethods()) {
                // set(M), M being the registry's map type: Object or Map once compiled
                if (method.getName().equals("set") && method.getParameterCount() == 1 && method.getParameterTypes()[0].isAssignableFrom(Map.class)) {
                    set = method;
                }
            }
            if (set == null) return "Geyser's custom skull registry can't be replaced (no set(Map))";
            @SuppressWarnings("unchecked")
            Map<Object, Object> current = (Map<Object, Object>) get.invoke(registry);
            if (current instanceof Watching) return null;
            set.invoke(registry, new Watching(current, seen));
            return null;
        } catch (ReflectiveOperationException | ClassCastException | LinkageError err) {
            return "Geyser's custom skull registry isn't where it used to be (" + err + ")";
        }
    }

    /** The registry's own map, which notes the key of every lookup. */
    private static final class Watching extends AbstractMap<Object, Object> {

        private final Map<Object, Object> skulls;
        private final Consumer<String> seen;

        private Watching(Map<Object, Object> skulls, Consumer<String> seen) {
            this.skulls = skulls;
            this.seen = seen;
        }

        @Override
        public Object get(Object key) {
            if (key instanceof String hash) {
                try {
                    seen.accept(hash);
                } catch (RuntimeException ignored) {
                    // noting a head never stops Geyser from drawing it
                }
            }
            return skulls.get(key);
        }

        @Override
        public Object getOrDefault(Object key, Object fallback) {
            Object value = get(key);
            return value != null ? value : fallback;
        }

        @Override
        public boolean containsKey(Object key) {
            return skulls.containsKey(key);
        }

        @Override
        public Object put(Object key, Object value) {
            return skulls.put(key, value);
        }

        @Override
        public Object remove(Object key) {
            return skulls.remove(key);
        }

        @Override
        public int size() {
            return skulls.size();
        }

        @Override
        public Set<Entry<Object, Object>> entrySet() {
            return skulls.entrySet();
        }
    }
}
