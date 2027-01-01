package com.daquv.quviagent.screentext;

/** A screen text write or read the agent refuses; {@code status} is the HTTP status the face answers with. */
public final class ScreenTextRejected extends RuntimeException {

    private final String code;
    private final int status;

    ScreenTextRejected(String code, int status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    static ScreenTextRejected forbidden(String message) {
        return new ScreenTextRejected("auth.forbidden", 403, message);
    }

    static ScreenTextRejected invalid(String message) {
        return new ScreenTextRejected("setting.invalidValue", 400, message);
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }
}
