package com.daquv.quviagent.nativeapp;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.nativeapp.NativeLinks.Link;
import com.daquv.quviagent.settings.PcFileSettings;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * What the windows of a person's desktop app show, and the mark and the words the voice puts there, for the voice of the same person in
 * a browser's tab, and for the agent that looks at that tab. The app leaves out every typed value, and the names of the PC where the
 * deployment hides them (PCF-I20). It answers none of its windows. Passed on and kept nowhere.
 */
@Component
public class AppAsks {

    /** How long the app has: a window that does not answer it takes most of a second. */
    static final long WAIT_MS = 1_200;

    /** {@code what}: {@code read}, {@code mark} or {@code write}. {@code agent}: what is read is for the agent. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ask(String what, Long window, String button, String text, Boolean agent) {

        boolean known() {
            return "read".equals(what) || window != null && ("mark".equals(what) && button != null || "write".equals(what) && text != null);
        }
    }

    /**
     * @param linked an app of the person is linked
     * @param reads  it is one that tells of its windows
     * @param windows of {@code read}; {@code did} of the others. Neither when the app did not answer
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Answer(boolean linked, boolean reads, JsonNode windows, String did) {

        static final Answer NO_APP = new Answer(false, false, null, null);
        static final Answer TELLS_NOTHING = new Answer(true, false, null, null);
    }

    private final NativeLinks links;
    private final PeerLinks peers;
    private final PcFileSettings pcFiles;

    AppAsks(NativeLinks links, PeerLinks peers, PcFileSettings pcFiles) {
        this.pcFiles = pcFiles;
        this.links = links;
        this.peers = peers;
    }

    public Answer ask(String userId, Ask ask) {
        return links.isLinked(userId) ? here(userId, ask) : peers.ask(userId, ask);
    }

    Answer here(String userId, Ask ask) {
        Link link = links.newest(userId, null);
        if (link == null) {
            return Answer.NO_APP;
        }
        if (!link.tellsAsks) {
            return Answer.TELLS_NOTHING;
        }
        boolean hidden = pcFiles.get().hideWindowNames();
        boolean without = hidden && Boolean.TRUE.equals(ask.agent());
        JsonNode told = link.questions.asks(ask, !hidden, without, WAIT_MS);
        // An app from before it knew of the agent tells it what lets a name be guessed.
        JsonNode windows = told == null || without && !told.path("withoutPcNames").asBoolean() ? null : told.get("windows");
        JsonNode did = told == null ? null : told.get("did");
        return new Answer(true, true, windows != null && windows.isArray() ? windows : null, did != null && did.isTextual() ? did.asText() : null);
    }
}
