package dev.auto.blockengine.flare;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.*;

class InspectorSessionTest {
    @Test
    void onlyTheLatestLoadedOfferCanActivateWhileTheAddonIsReady() {
        InspectorSession session = new InspectorSession();
        UUID first = session.offer();
        UUID second = session.offer();

        assertFalse(session.update(first, SUCCESSFULLY_LOADED));
        assertFalse(session.ready(true));
        assertTrue(session.update(second, SUCCESSFULLY_LOADED));
        assertFalse(session.ready(false));
        assertTrue(session.ready(true));
    }

    @Test
    void disableInvalidatesOutstandingLoadsAndPreservesUnrelatedIds() {
        InspectorSession session = new InspectorSession();
        UUID first = session.offer();
        assertFalse(session.update(UUID.randomUUID(), FAILED_DOWNLOAD));
        assertEquals(first, session.clear());
        assertFalse(session.update(first, SUCCESSFULLY_LOADED));
        assertFalse(session.ready(true));
    }

    @Test
    void failureOfCurrentOfferStopsReadiness() {
        InspectorSession session = new InspectorSession();
        UUID id = session.offer();
        assertTrue(session.update(id, SUCCESSFULLY_LOADED));
        assertTrue(session.update(id, FAILED_RELOAD));
        assertFalse(session.ready(true));
    }

    @Test
    void retriesTransientFailuresTwiceAndIgnoresStaleAcks() {
        InspectorSession session = new InspectorSession();
        UUID first = session.offer();
        assertTrue(session.update(first, FAILED_DOWNLOAD));
        assertEquals(40, session.retryDelayTicks());
        assertFalse(session.update(first, FAILED_DOWNLOAD));

        UUID second = session.retry(first);
        assertNotNull(second);
        assertNotEquals(first, second);
        assertNull(session.retry(first));
        assertFalse(session.update(first, SUCCESSFULLY_LOADED));
        assertTrue(session.update(second, FAILED_RELOAD));
        assertEquals(100, session.retryDelayTicks());

        UUID third = session.retry(second);
        assertNotNull(third);
        assertTrue(session.update(third, FAILED_DOWNLOAD));
        assertEquals(0, session.retryDelayTicks());
        assertNull(session.retry(third));
    }

    @Test
    void discardAfterFailurePreservesTheScheduledRetryAndDeclineDoesNotRetry() {
        InspectorSession session = new InspectorSession();
        UUID id = session.offer();
        assertTrue(session.update(id, FAILED_DOWNLOAD));
        assertFalse(session.update(id, DISCARDED));
        assertNotNull(session.retry(id));

        UUID declined = session.offer();
        assertTrue(session.update(declined, DECLINED));
        assertNull(session.retry(declined));
        assertFalse(session.update(declined, SUCCESSFULLY_LOADED));
    }

    @Test
    void onlyAnAcknowledgedStillPendingDiscardRetries() {
        InspectorSession session = new InspectorSession();
        UUID id = session.offer();
        assertTrue(session.update(id, DISCARDED));
        assertNull(session.retry(id));

        id = session.offer();
        session.update(id, ACCEPTED);
        session.update(id, DOWNLOADED);
        assertTrue(session.update(id, DISCARDED));
        assertEquals(40, session.retryDelayTicks());
        assertFalse(session.update(id, DISCARDED));
        assertNotNull(session.retry(id));

        id = session.offer();
        session.update(id, ACCEPTED);
        session.update(id, SUCCESSFULLY_LOADED);
        assertTrue(session.update(id, DISCARDED));
        assertNull(session.retry(id));
    }
}
