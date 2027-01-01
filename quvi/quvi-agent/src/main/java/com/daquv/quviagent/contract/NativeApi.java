package com.daquv.quviagent.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Body of {@code GET /native/versions} — the shape the desktop app's shell fixes (its {@code AppVersions}). Absent members
 * are written as {@code null}, not left out: the screen tells "none released" from "not answered" by them.
 */
public final class NativeApi {

    private NativeApi() {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AppFile(String file, long size) {
    }

    /** The highest released version and the installer of each platform; a platform without one is null. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Desktop(String version, AppFile windows, AppFile mac) {
    }

    /** The highest released version of the phone app that has an Android installer; its versions are its own. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Phone(String version, AppFile android) {
    }

    /**
     * {@code desktop} and {@code phone} are null while that app has no release, or none is configured to read. {@code releasePage} is the page the
     * deployment names instead of a source — set only when no source is configured, so both are then null.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AppVersions(Desktop desktop, Phone phone, String releasePage) {
    }

    /** What the sign-in page of the desktop app asks for a code with: the app's PKCE challenge. */
    @WireRecord
    public record LoginCodeRequest(String challenge) {
    }

    /** A code the app trades for a session; it prints {@code [hidden]} (Trap: the web layer logs bodies through {@code toString}). */
    @WireRecord
    public record LoginCode(String code) {
        @Override
        public String toString() {
            return "LoginCode[hidden]";
        }
    }

    /** What the app gives to take the session: the code and the verifier its challenge was made from. */
    @WireRecord
    public record SessionRequest(String code, String verifier) {
        @Override
        public String toString() {
            return "SessionRequest[hidden]";
        }
    }

    /** The app's session is open; the session cookie rides the response's {@code Set-Cookie}, never the body. */
    @WireRecord
    public record SessionOpened(boolean ok) {
    }

    /** {@code GET /native/browser}: the sign-in cookie it came with is live. */
    public record BrowserInfo(boolean ok) {
    }
}
