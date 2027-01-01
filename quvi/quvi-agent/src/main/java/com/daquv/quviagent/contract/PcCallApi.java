package com.daquv.quviagent.contract;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The wire of PC calls: what the desktop app reads and answers ({@code /relay/*}, the shell's own shapes) and what the creating server
 * reads back. quring does not read {@code args} or {@code judgement}; they are the creator's and the app's.
 */
public final class PcCallApi {

    private PcCallApi() {
    }

    /** The conversation as the app tells the person of it. */
    @WireRecord
    public record Conversation(String id, String title) {
    }

    /**
     * One waiting call, in the shape the app's shell reads ({@code GET /relay/pending}). {@code kind} is the creating server,
     * {@code domain} the target label the creator gave, {@code tool} the kind of call. For quring's own remote server calls,
     * {@code kind} is {@code ship} (a customer domain) or {@code fleet} (an internal box), and a customer domain's carries its
     * {@code target} now and its {@code auth}. {@code instance} is the server that waits for the call, when two run side by side
     * (the {@code instance} of a link's {@code ready}); null when there is one.
     * {@code remember}: false where the deployment keeps no "do not ask again", so the app does not offer it; null where it is not asked.
     */
    @WireRecord
    public record Pending(String id, String kind, String domain, String tool, JsonNode args, Conversation conversation,
                          String createdAt, String expiresAt, boolean auto, JsonNode judgement, JsonNode target, String auth, String instance,
                          Boolean remember) {

        public Pending(String id, String kind, String domain, String tool, JsonNode args, Conversation conversation, String createdAt,
                       String expiresAt, boolean auto, JsonNode judgement) {
            this(id, kind, domain, tool, args, conversation, createdAt, expiresAt, auto, judgement, null, null, null, null);
        }
    }

    /**
     * The answer to a decision: {@code ok} false when another device decided first or the wait is over; {@code refused}, when the
     * call could not be taken up now (a switch is off) and was closed as the app's refusal, says why.
     */
    @WireRecord
    public record Decided(boolean ok, String refused) {

        public Decided(boolean ok) {
            this(ok, null);
        }
    }

    /** The answer to a result: {@code status} is the call's end, {@code cut} how many bytes of text were left out. */
    @WireRecord
    public record Resulted(boolean ok, String status, Integer cut) {
    }

    @WireRecord
    public record Flagged(boolean ok) {
    }

    /**
     * What the app posts to decide a call. {@code asked}: whether the app put it to the person; null from an app that does not say.
     * {@code remember}: the person chose, in that window, not to be asked again for this command.
     * {@code remembered}: it was not asked because the person had said on this PC not to be asked again for it.
     * {@code grants}: ids of the granted places an unasked call on the PC's files runs by, empty when it runs by none; null from an app
     * that does not say.
     */
    @WireRecord
    public record Decision(Boolean approve, String device, String reason, Boolean remember, Boolean asked, Boolean remembered,
                           java.util.List<String> grants) {

        public Decision(Boolean approve, String device, String reason, Boolean remember) {
            this(approve, device, reason, remember, null, null, null);
        }
    }

    /**
     * The person blocked or unblocked {@code count} places in the app's own window ({@code POST /relay/pc-files/list-changed}).
     * {@code device} is this PC's name, null from an app that does not say.
     */
    @WireRecord
    public record ListChanged(String act, Integer count, String device) {
    }

    /**
     * The person granted a place on their PC in the app's own window, or a grant ended ({@code POST /relay/pc-files/grant-changed}).
     * {@code id} is the grant's, never the place; {@code conversation} is the one it was granted for, null for a standing grant;
     * {@code why} says what ended it — {@code person}, {@code asked}, {@code expired} or {@code deployment}.
     */
    @WireRecord
    public record GrantChanged(String act, String id, String scope, Boolean changes, String conversation, String why, String device) {
    }

    /** Conversations the app keeps grants for ({@code POST /relay/pc-files/gone}), at most 200. */
    @WireRecord
    public record GrantedConversations(java.util.List<String> conversations) {
    }

    /**
     * {@code gone}: those of them that are not live conversations of this person — deleted, another's or never there, told alike.
     * {@code withdrawn}: ids of grants the person, or an administrator for them, withdrew in a conversation, or a change of the
     * deployment's settings ended, newest first and at most 200; the app ends its own.
     */
    @WireRecord
    public record GoneConversations(java.util.List<String> gone, java.util.List<String> withdrawn) {
    }

    @WireRecord
    public record ListNoted(boolean ok) {
    }

    /** A part of a file read from the PC was taken ({@code POST /relay/:id/part}): the next one starts at {@code next}. */
    @WireRecord
    public record PartTaken(long next) {
    }

    /** The part does not start where the file held here ends: go on from {@code next}. */
    @WireRecord
    public record PartElsewhere(String code, long next) {
    }

    /**
     * What the app posts when a call it ran has ended. A {@code secret_request}'s is {@code ok}, the value's {@code length} and
     * {@code startsWithOk} alone; nothing else of it is read. {@code contentBase64} is a {@code remote_pull}'s file and is read
     * of no other kind.
     */
    @WireRecord
    public record Result(Boolean ok, Integer exitCode, String stdout, String stderr, String error, Integer length, Boolean startsWithOk,
                         String contentBase64) {

        public Result(Boolean ok, Integer exitCode, String stdout, String stderr, String error) {
            this(ok, exitCode, stdout, stderr, error, null, null, null);
        }

        public Result(Boolean ok, Integer exitCode, String stdout, String stderr, String error, Integer length, Boolean startsWithOk) {
            this(ok, exitCode, stdout, stderr, error, length, startsWithOk, null);
        }

        // The file is not part of what a log line or an error shows.
        @Override
        public String toString() {
            return "Result[ok=" + ok + ", exitCode=" + exitCode + ", contentBase64=" + (contentBase64 == null ? "null"
                    : contentBase64.length() + " chars") + "]";
        }
    }

    @WireRecord
    public record Flag(String note) {
    }

    /** What the creating server posts to make a call. */
    @WireRecord
    public record Create(String kind, String target, JsonNode args, Boolean auto, JsonNode judgement, java.util.List<String> requires) {
    }

    /**
     * What the creating server reads back: the call's state, and once it ends the result or the person's words. {@code ship} is a
     * delivery's last reported stage, which outlives the call's own wait for a result.
     */
    @WireRecord
    public record State(String id, String status, String kind, String target, JsonNode result, String refusal, ShipStage ship) {

        public State(String id, String status, String kind, String target, JsonNode result, String refusal) {
            this(id, status, kind, target, result, refusal, null);
        }
    }

    /**
     * A delivery's ({@code ship_send}) last reported stage — {@code DOWNLOADING}, {@code DOWNLOADED}, {@code UPLOADING}, {@code VERIFYING},
     * {@code DONE} or {@code FAILED}, the last two final — who reported it, whether the target's size and sha256 were checked, and where
     * the upload is: bytes sent, counting the part it took up again from {@code resumedFrom}.
     */
    @WireRecord
    public record ShipStage(String stage, String device, String reportedAt, Boolean remoteVerified, Long sentBytes, Long resumedFrom,
                            String error) {
    }

    /** A stage the app (or quring, for a {@code password} domain) reports of a delivery ({@code POST /relay/:id/report}). */
    @WireRecord
    public record ShipReport(String stage, String device, String error, Boolean remoteVerified, Long sentBytes, Long resumedFrom) {
    }

    /** The answer to a report: the stage taken, and whether it is final. */
    @WireRecord
    public record ShipReported(boolean ok, String stage, @JsonProperty("final") Boolean finalStage) {
    }

    /** The answer to a creation: the call's id, to read its state with. */
    @WireRecord
    public record Created(String id) {
    }

    @WireRecord
    public record Cancelled(boolean ok) {
    }
}
