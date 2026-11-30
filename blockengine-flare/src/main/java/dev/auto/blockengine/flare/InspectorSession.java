package dev.auto.blockengine.flare;

import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;

import java.util.UUID;

/** Offer identity is per attempt, so late success after resend or disable cannot reactivate the HUD. */
final class InspectorSession {
    private UUID offerId;
    private Status terminal;
    private boolean acknowledged;
    private int retries;

    UUID offer() {
        offerId = UUID.randomUUID();
        terminal = null;
        acknowledged = false;
        return offerId;
    }

    UUID offerId() { return offerId; }

    boolean update(UUID id, Status next) {
        if (!id.equals(offerId) || terminal == next) return false;
        if (next == Status.ACCEPTED || next == Status.DOWNLOADED) {
            if (terminal == null) acknowledged = true;
            return false;
        }

        // Vanilla can discard the rest of a batch when a sibling download fails.
        // A discard arriving after our own failure must leave the scheduled retry intact.
        if (next == Status.DISCARDED && (terminal == Status.FAILED_DOWNLOAD || terminal == Status.FAILED_RELOAD)) return false;
        if (terminal != null && next != Status.DISCARDED
                && !(terminal == Status.SUCCESSFULLY_LOADED && next == Status.FAILED_RELOAD)) return false;
        if (terminal != null) acknowledged = false;
        terminal = next;
        return true;
    }

    int retryDelayTicks() {
        if (terminal != Status.FAILED_DOWNLOAD && terminal != Status.FAILED_RELOAD
                && !(terminal == Status.DISCARDED && acknowledged)) return 0;
        return switch (retries) {
            case 0 -> 40;
            case 1 -> 100;
            default -> 0;
        };
    }

    UUID retry(UUID id) {
        if (!id.equals(offerId) || retryDelayTicks() == 0) return null;
        retries++;
        return offer();
    }

    boolean isLoaded() { return terminal == Status.SUCCESSFULLY_LOADED; }

    boolean ready(boolean addonReady) {
        return addonReady && isLoaded();
    }

    UUID clear() {
        UUID previous = offerId;
        offerId = null;
        terminal = null;
        acknowledged = false;
        retries = 0;
        return previous;
    }
}
