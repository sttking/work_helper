package com.daquv.quviweb.agent;

import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * How the screen is to carry the conversation and session-list streams: {@code auto} opens a WebSocket first and
 * falls back to SSE when none ever opens, {@code ws} and {@code sse} use that one only. {@code sse} also closes the WebSocket door
 * ({@code /api/ws}), so a deployment that wants none exposes none.
 */
@Component
public class StreamTransportSettings {

    private static final Logger log = LoggerFactory.getLogger(StreamTransportSettings.class);

    static final Set<String> MODES = Set.of("auto", "ws", "sse");

    private final String mode;

    public StreamTransportSettings(@Value("${quvi.web.stream-transport:auto}") String configured) {
        String wanted = configured == null ? "" : configured.strip().toLowerCase(Locale.ROOT);
        if (MODES.contains(wanted)) {
            this.mode = wanted;
        } else {
            // A mistyped value must not stop the screen from coming up; it is said once at startup.
            log.warn("quvi.web.stream-transport='{}' is not a known value; using auto (allowed: {})", configured, MODES);
            this.mode = "auto";
        }
    }

    public String mode() {
        return mode;
    }

    public boolean socketAllowed() {
        return !"sse".equals(mode);
    }
}
