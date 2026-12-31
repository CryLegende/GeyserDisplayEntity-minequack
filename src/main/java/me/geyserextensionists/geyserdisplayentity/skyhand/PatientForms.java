package me.geyserextensionists.geyserdisplayentity.skyhand;

import org.cloudburstmc.protocol.bedrock.data.ModalFormCancelReason;
import org.cloudburstmc.protocol.bedrock.packet.ModalFormResponsePacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.FormCache;

import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;

/**
 * SkyHand: a window (Java dialog or form) that arrives while the Bedrock player has the chat or an inventory open. Bedrock
 * refuses it ("user busy") and Geyser takes that for a window the player closed: the player never sees it. Here it is sent
 * again every second until it shows, the server closes it, or two minutes have passed.
 */
public final class PatientForms extends FormCache {

    private static final int TRIES = 120;

    private final GeyserSession session;
    private int tries;
    private boolean waiting;

    private PatientForms(GeyserSession session) {
        super(session);
        this.session = session;
    }

    /** Gives this player the patient form cache; null when it is on, else why it couldn't be. Before any form is sent. */
    public static String install(GeyserSession session) {
        try {
            Field cache = GeyserSession.class.getDeclaredField("formCache");
            cache.setAccessible(true);
            if (!(cache.get(session) instanceof PatientForms)) cache.set(session, new PatientForms(session));
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError err) {
            return err.toString();
        }
    }

    @Override
    public void handleResponse(ModalFormResponsePacket packet) {
        if (packet.getCancelReason().orElse(null) != ModalFormCancelReason.USER_BUSY || tries >= TRIES) {
            tries = 0;
            super.handleResponse(packet);
            return;
        }
        if (waiting) return;
        waiting = true;
        tries++;
        session.scheduleInEventLoop(() -> {
            waiting = false;
            if (!session.isClosed()) resendAllForms();
        }, 1, TimeUnit.SECONDS);
    }
}
