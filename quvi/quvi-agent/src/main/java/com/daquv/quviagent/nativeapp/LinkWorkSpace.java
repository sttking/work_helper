package com.daquv.quviagent.nativeapp;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The person's own terminals and files over their app's link, on a domain whose session quring runs (RD-I35) — the {@code shell_*}
 * and {@code sftp_*} messages.
 *
 * <p>Contract: returns at once; it runs on the link's receiving thread, which also brings the bytes the sessions wait for.
 */
public interface LinkWorkSpace {

    /** Takes a message of these — false when it is not one. */
    boolean handle(AppLink link, JsonNode message);
}
