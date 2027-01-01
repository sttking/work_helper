package com.daquv.quviagent.nativeapp;

import java.time.Instant;

/**
 * Tells the person's agent that their desktop app holds a new version it cannot install by itself, and what the person can end so
 * that it does. The app says so once for a wait.
 */
public interface AppUpdateNotices {

    /** @param why what holds it back, in the app's own words */
    record Waits(String userId, String device, String running, String version, Instant since, String why) {
    }

    /** Returns at once: what it opens runs elsewhere. */
    void waits(Waits waits);
}
