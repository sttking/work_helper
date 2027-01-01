package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * One desktop app's link, as what runs over it sees it: whose it is and which device, a connection from the PC to a domain's
 * pinned address, and the questions put to the person at that PC (a host key, a login question).
 *
 * <p>Contract: the app opens a domain's connection only to an address it pinned for that domain, and refuses it in its own words
 * otherwise. Only bytes pass the app — the SSH session on the connection runs here, so the app sees neither the account nor the
 * plaintext.
 */
public interface AppLink {

    /** How long the app has to open a domain's connection — 30 seconds (RD-I31). */
    long DOMAIN_OPEN_WAIT_MS = 30_000;
    /** How long the person has to confirm a host key or answer a login question — 2 minutes (RD-I31). */
    long ANSWER_WAIT_MS = 120_000;

    /** A question was not answered in time; the message is the person's. */
    final class WaitExpired extends IOException {
        public WaitExpired(String message) {
            super(message);
        }
    }

    /** One line of a login question; {@code echo} is whether what is typed may be shown. */
    record Prompt(String text, boolean echo) {
    }

    String userId();

    String device();

    boolean isOpen();

    /** A connection to {@code host:port} of {@code domain}; fails with the app's words, or when it is not open in {@link #DOMAIN_OPEN_WAIT_MS}. */
    CompletableFuture<NetChannel> openDomain(String domain, String host, int port);

    /**
     * Whether the person accepted this host key in the app — false as well when the link ended.
     *
     * @throws WaitExpired no answer within {@link #ANSWER_WAIT_MS}
     */
    boolean confirmHostKey(String domain, String host, String fingerprint) throws WaitExpired, InterruptedException;

    /**
     * The person's answers, one per prompt in order — empty for a cancel or an ended link.
     *
     * @throws WaitExpired no answer within {@link #ANSWER_WAIT_MS}
     */
    Optional<List<String>> prompt(String domain, String title, List<Prompt> prompts) throws WaitExpired, InterruptedException;

    /** One JSON text frame to the app; false when the link is gone. */
    boolean send(String json);

    /**
     * {@link #send}, after waiting for the link to take more — for output that comes faster than the link carries it, which would
     * otherwise fill the link's buffer and end it. False as well when the link stays backed up.
     */
    boolean sendWhenDrained(String json);

    /** Runs {@code onEnd} when the link ends — at once when it has. Running the answer takes it back. */
    Runnable whenEnded(Runnable onEnd);
}
