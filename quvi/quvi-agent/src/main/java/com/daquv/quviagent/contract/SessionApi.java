package com.daquv.quviagent.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** Request and response bodies of the session API. {@code state} is idle|running|background|asking; times are epoch ms. */
public final class SessionApi {

    private SessionApi() {
    }

    /**
     * {@code members} are the people and the agent in the session now, in the order they joined. {@code effort} is the
     * effort the session chose (none|low|medium|high), absent when it chose none and the model's own applies.
     * {@code model} is the registered model the session chose, absent when it chose none and the owner's default
     * answers. {@code unread}, {@code answeredAt}, {@code readAt} and {@code pinned} are the reader's own, as
     * in {@link SessionSummary}. {@code universeId} is the Universe the session stands in for every turn, fixed when it
     * opened; absent when it stands in none. {@code orchestrator} is what runs the session now — native|claude|codex.
     * {@code parentSessionId}, {@code task} and {@code defaultChat} are as in {@link SessionSummary};
     * {@code openedByWorkflowId} is the default chat's turn that opened a sub-session, and {@code brief} what it handed
     * over — both absent on a session a person opened.
     */
    @WireRecord
    public record Session(String id, String title, String state, Long updatedAt, Boolean unread,
                          List<Member> members, String effort, Long answeredAt, Long readAt, Boolean pinned,
                          String model, Long universeId, String orchestrator, String parentSessionId, String task,
                          Boolean defaultChat, String openedByWorkflowId, SessionBrief brief,
                          List<SubSession> subSessions) {

        public Session(String id, String title, String state, Long updatedAt, Boolean unread, List<Member> members,
                       String effort, Long answeredAt, Long readAt, Boolean pinned, String model, Long universeId,
                       String orchestrator, String parentSessionId, String task, Boolean defaultChat,
                       String openedByWorkflowId, SessionBrief brief) {
            this(id, title, state, updatedAt, unread, members, effort, answeredAt, readAt, pinned, model, universeId,
                    orchestrator, parentSessionId, task, defaultChat, openedByWorkflowId, brief, null);
        }

        public Session(String id, String title, String state, Long updatedAt, Boolean unread, List<Member> members,
                       String effort, Long answeredAt, Long readAt, Boolean pinned, String model, Long universeId,
                       String orchestrator) {
            this(id, title, state, updatedAt, unread, members, effort, answeredAt, readAt, pinned, model, universeId,
                    orchestrator, null, null, null, null, null, null);
        }

        public Session(String id, String title, String state, Long updatedAt, Boolean unread, List<Member> members,
                       String effort, Long answeredAt, Long readAt, Boolean pinned, String model, Long universeId) {
            this(id, title, state, updatedAt, unread, members, effort, answeredAt, readAt, pinned, model, universeId, null);
        }
    }

    /**
     * What the default chat handed to a sub-session. {@code request} is the person's words as they typed them and
     * {@code requestFiles} the names of the files sent with them; {@code tell} is what the person asked to be told of when it happens, in their words. An empty
     * field is absent.
     */
    @WireRecord
    public record SessionBrief(String request, List<String> requestFiles, String goal, String constraints,
                               String context, String scope, String tell) {
    }

    /**
     * One sub-session of a default chat. {@code createdAt}, {@code state}, {@code updatedAt} and {@code unread} are as in
     * {@link SessionSummary}. {@code openedByWorkflowId} is the default chat's turn that opened it — where its work card
     * stands. {@code doing} is what the running turn does now, absent when unknown or nothing runs. {@code status},
     * {@code startedAt} and {@code endedAt} are the newest turn's (running|completed|interrupted|failed|error);
     * interrupted is a person's stop, and a turn cut off by a lost or restarted server reads failed.
     * {@code deliveredWorkflowIds} are the default chat's turns that brought its results or questions, in order.
     */
    @WireRecord
    public record SubSession(String id, String title, String task, String state, Long createdAt, Long updatedAt, Boolean unread,
                             String openedByWorkflowId, String doing, String status, Long startedAt, Long endedAt,
                             List<String> deliveredWorkflowIds) {
    }

    /** Newest activity first. {@code more} is true when older ones were left out. */
    @WireRecord
    public record SubSessionList(List<SubSession> items, Boolean more) {
    }

    /**
     * Cards in the order the screen stands them. From {@code waiting-cards}, all that wait on the reader: the session's own,
     * and for their default chat those of their other sessions too, the one that began to wait first at the front. From
     * {@code answered-cards}, the latest of the other sessions' cards the reader answered, the first answered at the front;
     * empty for any session but their default chat.
     */
    @WireRecord
    public record CardList(List<SessionCard> items) {
    }

    /**
     * A question or a write confirmation of {@code sessionId}, not a copy: the answer goes to that session's
     * {@code answers} or {@code decisions}. {@code about} is the work in one line: the task a sub-session was given, else the
     * session's title; absent when it has neither. {@code trigger} is true when a Conversation Trigger started the turn.
     * {@code card} is the entry as the session's own stream carries it. {@code at} is when it began to wait, by the server's
     * record, or when it was answered.
     */
    @WireRecord
    public record SessionCard(String sessionId, String workflowId, String about, Boolean trigger, Long at, JsonNode card,
                              AskedBy asked) {
    }

    /**
     * On a question another person's agent asks the reader by an Ask Order: whose agent ({@code by}), why, and who was asked
     * {@code before} them. It is answered by the reader alone, through {@code answers}; {@code passes} there says that it is
     * not theirs to decide. {@code decides} is true when the answer is itself a change a tool makes: the reader opens it with
     * an {@link AskOpenRequest} and answers with an {@link AskDecisionRequest}, never through {@code answers}.
     */
    @WireRecord
    public record AskedBy(String by, String reason, List<String> before, Boolean decides) {
    }

    @WireRecord
    public record AskOpenRequest(String questionId) {
    }

    /**
     * What stands on an ask's card now. {@code card} is a waiting write confirmation as the tool's server asked the reader;
     * {@code token} and {@code state} go back as they are with the answer. {@code message} is what the reader is told
     * instead: a link to connect their account first, or why it cannot be decided here. {@code ended} is true when the ask is
     * over.
     */
    @WireRecord
    public record AskOpened(JsonNode card, String token, String state, String message, Boolean ended) {
    }

    /**
     * The reader's press on the {@link AskOpened} card. {@code decision} is approve|reject and {@code content} the form's
     * values by field name, a string, a number or a boolean each.
     */
    @WireRecord
    public record AskDecisionRequest(String questionId, String token, String state, String decision,
                                     Map<String, Object> content) {
    }

    /**
     * A participant. {@code kind} is person|agent; {@code id} is the person key or the agent member id, the same value an
     * entry's {@code author.id} carries. {@code name} is the account's name now (a person) or the name {@code @name} calls (the
     * agent). {@code joinedAt} is epoch ms.
     */
    @WireRecord
    public record Member(String id, String kind, String name, Long joinedAt) {
    }

    /**
     * What the reader has to check, newest first, all of it. {@code quietHours} is absent when the reader set none.
     */
    @WireRecord
    public record ToCheckList(List<ToCheckRow> items, QuietHours quietHours) {
    }

    /**
     * The reader's quiet hours of one day, those that hold now or else the next ones, in epoch ms, {@code to} excluded. In
     * them a screen rings for nothing of the system: no toast, tab title or notification.
     */
    @WireRecord
    public record QuietHours(Long from, Long to) {
    }

    /**
     * One session of {@link ToCheckList}. {@code why} is waiting (it waits for the reader's answer or approval and stays until
     * then, whatever was read), words (another person said something or shared an answer) or trigger (a Conversation Trigger
     * of the reader answered, failed or was switched off; only while the default chat is off, since it is told there
     * otherwise); the last two leave when the read mark reaches {@code at}.
     * {@code at} is when that happened, the newest when several did. {@code defaultChat} is as in {@link SessionSummary}.
     * On its row {@code from} is the session whose card began to wait last, absent when the card is the default chat's own.
     * {@code room} is there when the session is a room between people; it is opened and read by {@code /api/rooms}.
     * {@code tagged} is true when unread words of another person in that room tag the reader, absent otherwise.
     */
    @WireRecord
    public record ToCheckRow(String sessionId, String title, String why, Long at, Boolean defaultChat, ToCheckRoom room,
                             String from, Boolean tagged) {
    }

    /** {@code kind}, {@code name}, {@code personId} and {@code unread} are as in {@link RoomsApi.Room}. */
    @WireRecord
    public record ToCheckRoom(String kind, String name, String personId, Long unread) {
    }

    /** The calls to the reader that no screen has settled, oldest first. A call older than a minute is not listed. */
    @WireRecord
    public record CallList(List<Call> calls) {
    }

    /** An agent calls the reader: its words stand in {@code sessionId} since {@code at}. */
    @WireRecord
    public record Call(String id, String sessionId, Long at) {
    }

    /**
     * What one screen did about a call. {@code outcome} is watching (the person has that session in front of them, so nothing
     * rings), rang (this screen can ring and asks to) or off (this screen cannot ring; the call stays open for another).
     */
    @WireRecord
    public record CallAnswer(String outcome) {
    }

    /** {@code ring} is true for the one screen that is to ring. */
    @WireRecord
    public record CallAnswered(Boolean ring) {
    }

    /**
     * Adds a participant. {@code kind} is person|agent and reads as person when absent. A person is named by
     * {@code personId} (the key a {@link Member} carries) with an optional display {@code name}; an agent by
     * {@code name}.
     */
    @WireRecord
    public record MemberAddRequest(String kind, String personId, String name) {
    }

    /**
     * One row of the reader's list. {@code createdAt} is when the session was opened. {@code state} asking is only for the
     * person the question waits on. {@code answeredAt} is when the newest agent answer this reader can see completed,
     * absent when none; {@code readAt} is the reader's read mark, absent when never read; {@code unread} is an answer
     * after the mark (a person's own words never count). {@code pinned} is true when the reader pinned it, absent
     * otherwise. {@code defaultChat} is true on the reader's default chat, which always reads as pinned, absent
     * otherwise. {@code parentSessionId} is the default chat that opened a sub-session and {@code task} the work it was
     * given in one line; both absent on a session a person opened. {@code status}, {@code startedAt}, {@code endedAt} and
     * {@code doing} are the newest turn's this reader can see, as in {@link SubSession}. {@code saidAt} is when the newest
     * words an agent said with CallHuman stood here, absent when none; they count in {@code answeredAt} too, and whether
     * they ring is told by {@link CallList} alone. {@code triggerAnsweredAt} is when the newest answer of a turn that a
     * Conversation Trigger of the reader opened here completed, absent when none; it counts in {@code answeredAt} too.
     */
    @WireRecord
    public record SessionSummary(String id, String title, String state, Long updatedAt,
                                 Boolean unread, Long createdAt, Long answeredAt, Long readAt, Boolean pinned,
                                 String groupId, String parentSessionId, String task, Boolean defaultChat,
                                 String status, Long startedAt, Long endedAt, String doing, Long saidAt,
                                 Long triggerAnsweredAt) {

        public SessionSummary(String id, String title, String state, Long updatedAt,
                              Boolean unread, Long createdAt, Long answeredAt, Long readAt, Boolean pinned,
                              String groupId, String parentSessionId, String task, Boolean defaultChat) {
            this(id, title, state, updatedAt, unread, createdAt, answeredAt, readAt, pinned, groupId, parentSessionId,
                    task, defaultChat, null, null, null, null, null, null);
        }

        public SessionSummary(String id, String title, String state, Long updatedAt,
                              Boolean unread, Long createdAt, Long answeredAt, Long readAt, Boolean pinned,
                              String groupId) {
            this(id, title, state, updatedAt, unread, createdAt, answeredAt, readAt, pinned, groupId, null, null, null);
        }

        public SessionSummary(String id, String title, String state, Long updatedAt,
                              Boolean unread, Long createdAt, Long answeredAt, Long readAt, Boolean pinned) {
            this(id, title, state, updatedAt, unread, createdAt, answeredAt, readAt, pinned, null);
        }
    }

    @WireRecord
    public record SessionGroup(String id, String name, Long createdAt, Long updatedAt) {
    }

    @WireRecord
    public record SessionGroupList(List<SessionGroup> items) {
    }

    @WireRecord
    public record SessionGroupRequest(String name) {
    }

    @WireRecord
    public record SessionGroupAssignRequest(String groupId) {
    }

    @WireRecord
    public record SessionGroupState(String groupId) {
    }

    /**
     * Newest first; {@code next} opens the older page. The first page (no cursor) also carries, after its rows, every
     * session of the reader that is pinned or not idle, and the reader's default chat, though it falls outside the
     * page — each once.
     */
    @WireRecord
    public record SessionList(List<SessionSummary> items, String next) {
    }

    /** {@code at} is epoch ms; absent means the server's now, and a time ahead of the server's now is read as now. */
    @WireRecord
    public record ReadRequest(Long at) {
    }

    /** The reader's read mark stored after a read — never earlier than before, so it may be later than the one asked. */
    @WireRecord
    public record ReadMark(Long readAt) {
    }

    /** The answer to a pin or unpin: whether the reader has it pinned now. */
    @WireRecord
    public record PinState(Boolean pinned) {
    }

    /**
     * Opens a session. {@code universeId} is the Universe it stands in for every turn — one of the caller's Universes
     * ({@code /api/me}), else it is refused (403 {@code universe.notYours}) and nothing opens; absent, it stands in the
     * caller's default Universe, or in none when they have none. {@code model} and {@code effort} are the session's own
     * choice as in {@link SessionModelRequest}; absent, the caller's account default is taken, if any.
     */
    @WireRecord
    public record SessionCreateRequest(String firstMessage, String clientRequestId, Long universeId, String model,
                                       String effort, String orchestrator) {

        public SessionCreateRequest(String firstMessage, String clientRequestId, Long universeId, String model,
                                    String effort) {
            this(firstMessage, clientRequestId, universeId, model, effort, null);
        }
    }

    /** Renames a session; any participant may. A title the person set is not replaced by the first-message title. */
    @WireRecord
    public record SessionRenameRequest(String title) {
    }

    /**
     * Replaces the session's own model and effort, between turns, by the person who made it. {@code model} is a
     * registered model id open to that person (else {@code model.notOffered}); {@code effort} is none|low|medium|high.
     * An absent field means the session chooses none.
     */
    @WireRecord
    public record SessionModelRequest(String model, String effort) {
    }

    /**
     * Changes what runs the session, between turns, by the person who made it: native|claude|codex, one of the capabilities'
     * available ones (else {@code orchestrator.notAvailable}). The next turn runs on it with the conversation so far.
     */
    @WireRecord
    public record SessionOrchestratorRequest(String orchestrator) {
    }

    /**
     * {@code attachments} are names from the session's file list ({@code GET …/files}) the person sends with this message;
     * absent means none. A message that joins a running workflow carries them too.
     * {@code appScreen} true: a screen that shows an app sent it for the person and answers the {@code canvasLook} entries of
     * mode {@code app} while the turn it starts runs; absent means it did not.
     * {@code screen} is what stood on the person's screen as they said it; absent when the client does not tell it.
     * {@code spoken} is what goes to the agent with a request made by voice; people see {@code text} alone. {@code edits} is the
     * retracted message this one corrects: what went with it, when it was made by voice, goes again. {@code withoutPcNames} is
     * {@code text} and {@code spoken} without the names of the PC, sent once the voice was told some: a deployment that hides them
     * (PCF-I20) takes these in their place.
     */
    @WireRecord
    public record MessageRequest(String text, String clientRequestId, List<String> attachments, Boolean appScreen,
                                 Screen screen, String spoken, String edits, WithoutPcNames withoutPcNames) {
    }

    @WireRecord
    public record WithoutPcNames(String text, String spoken) {
    }

    /**
     * What stands on the person's screen: given with a message, and as the {@code shape} of the answer to a {@code canvasLook}
     * of mode {@code screen}. Every member may be absent, and names and states are all it holds: no value typed into a field
     * and no secret. The agent is given it as data, cut to length.
     *
     * @param device  pc|phone
     * @param cards   the confirmations and questions drawn on it now, which only the person answers
     * @param dialog  the question of a dialog that covers it
     * @param desktop present in the desktop app's main window: the app's own windows. A browser cannot see them
     * @param passedAnswers the last answers to what the person asked in the conversation on this screen that ended while it
     *                      was open and did not stand in view long enough to be read; absent when there are none
     */
    @WireRecord
    public record Screen(String device, ScreenView view, ScreenCanvas canvas, List<ScreenCard> cards, String dialog,
                         ScreenDesktop desktop, List<ScreenAnswer> passedAnswers) {
    }

    /**
     * @param id         the workflow that answered
     * @param question   the start of what the person asked
     * @param secondsAgo since its end reached this screen
     */
    @WireRecord
    public record ScreenAnswer(String id, String question, Long secondsAgo) {
    }

    /**
     * @param kind  conversation|app|other
     * @param name  the screen's title
     * @param shown for an app: normal|fill|fullscreen
     * @param state what the app says of itself (MCP Apps {@code ui/update-model-context}), as text
     */
    @WireRecord
    public record ScreenView(String kind, String id, String name, String shown, String state) {
    }

    /** The Canvas beside the conversation. {@code open} false: it is folded and its tabs stay. {@code state} as an app's. */
    @WireRecord
    public record ScreenCanvas(Boolean open, List<String> tabs, String front, String state) {
    }

    /** @param kind confirmation|question */
    @WireRecord
    public record ScreenCard(String kind, String about) {
    }

    @WireRecord
    public record ScreenDesktop(List<ScreenAsk> open, List<ScreenAsk> ended) {
    }

    /**
     * One window of the desktop app that asks the person, by what it is for.
     *
     * @param end        for one that went: approved|rejected|answered|closed ({@code closed}: no answer was given on this PC)
     * @param secondsAgo since it opened, or since it went
     */
    @WireRecord
    public record ScreenAsk(String about, String conversation, String end, Long secondsAgo) {
    }

    /**
     * The answer to {@code POST /api/dictation} (the body is the recording, its {@code Content-Type} the recorder's format):
     * the words heard, trimmed — empty when nothing was heard. It is a draft for the composer; nothing is sent.
     */
    @WireRecord
    public record DictationResponse(String text) {
    }

    /**
     * {@code mode} is started|joined|posted. {@code posted} is a message that called no agent in a session with several
     * people: it is kept as a person's message and starts no run of the agent, so {@code workflowId} is absent. {@code text} is what was
     * taken, present only where that is {@code withoutPcNames}.
     */
    @WireRecord
    public record MessageResponse(String workflowId, String mode, String text) {
    }

    /**
     * {@code shared} is how many messages the share newly made visible to the whole session — 0 when there was nothing to
     * share (already shared, or never limited to the requester).
     */
    @WireRecord
    public record ShareResponse(Integer shared) {
    }

    /**
     * The answer to taking back a person's message and everything after it ({@code POST …/messages/{entryId}/retract}, an
     * empty body) — the first half of editing a question; the edited text goes to {@code …/messages} as any message does.
     * {@code messages} is how many messages lie from that one on, {@code workflows} how many workflows this call newly
     * took back (0 when the same place was taken back before).
     */
    @WireRecord
    public record RetractResponse(Integer messages, Integer workflows) {
    }

    /**
     * The files of a session's workspace, by name — uploads and what the agent wrote under {@code outputs/}. Only the person
     * who made the session reads them; an upload answers with the files it placed (a zip places what it held).
     */
    @WireRecord
    public record FileList(List<FileItem> items) {
    }

    /**
     * A Canvas page handed over for the frame to load ({@code POST …/canvas-frames}, body the page as {@code text/html}).
     * {@code path} is an address on the same origin that answers {@code GET} once, within a minute, with that page and no
     * sign-in — the token in it is the whole access check. Only the person who made the session hands pages over.
     */
    @WireRecord
    public record CanvasFrame(String path) {
    }

    /**
     * Body of {@code POST /api/sessions/{id}/canvas/app}: save the draft whose entry file is {@code page} (relative to the
     * workspace's outputs) as the caller's app at address {@code id}. {@code visibility} ({@code PERSONAL}, {@code USERS},
     * {@code GROUPS} or {@code ALL}), {@code sharedWith} and {@code sharedWithGroups} are as in the app share request; left out, a new app is {@code PERSONAL} and
     * an existing one keeps its range. The tools the app calls are not given here: a draft that calls a tool is saved through
     * the conversation.
     */
    @WireRecord
    public record CanvasAppInput(String page, String id, String name, String visibility, List<String> sharedWith,
                                 List<String> sharedWithGroups) {
    }

    /**
     * Answer of the save: the app's {@code id}, {@code name}, whether it was just made ({@code created}) or replaced, the
     * {@code visibility} it now has, and its console {@code address}. {@code shareRefused} is set when the app was saved but
     * could not be opened to the range asked, and says why. {@code dataEndpoints} are the Data Endpoints the app calls, given only
     * when others may read it: sharing the app does not share them.
     */
    @WireRecord
    public record CanvasApp(String id, String name, boolean created, String visibility, String address,
                            String shareRefused, List<String> dataEndpoints) {
    }

    /**
     * Body of {@code POST /api/sessions/{id}/canvas/tool-calls}: the {@code tools/call} of the unsaved page open in the Canvas,
     * which the screen sends for the person who made the session. It only reads: a tool that writes, asks the person first or
     * may reach outside is answered {@code error}. The answer is an app's ({@link AppsApi.AppToolCallResult}) and is never
     * {@code confirm}; {@code structured} is there only when it says the same as {@code text}.
     */
    @WireRecord
    public record CanvasToolCall(String name, JsonNode arguments) {
    }

    /**
     * {@code name} is relative to the workspace; {@code modifiedAt} is epoch milliseconds. {@code attached} is true (absent
     * otherwise) for a file a person uploaded to the conversation — the ones that count toward its attachments (CW-I21)
     * and stand as chips in the composer or under the message that carried them; a file the agent made, a text drawn from an uploaded document or sheet and a
     * file unpacked from an uploaded zip are not. {@code partlyUnpacked} is true (absent otherwise) for an uploaded zip whose files were not all unpacked.
     * {@code shownReduced} is true (absent otherwise) for an attached image too large for a model: it is kept as it is, and the model is shown a smaller copy.
     */
    @WireRecord
    public record FileItem(String name, Long size, Long modifiedAt, Boolean attached, Boolean partlyUnpacked,
                           Boolean shownReduced) {
    }

    /**
     * {@code answer} is a string or an object (form). A question card's answer is one string — the picked labels and the
     * written words of a question joined with ", ", one {@code header: answer} line per question when there are several —
     * and {@code answers} carries the same per question, in the question's order: what was picked ({@code selected}) and
     * what was written ({@code text}).
     */
    @WireRecord
    public record AnswerRequest(String questionId, JsonNode answer, List<AnswerPart> answers, Boolean passes) {
    }

    @WireRecord
    public record AnswerPart(List<String> selected, String text) {
    }

    /**
     * {@code decision} is approve|reject. {@code secrets} carries what the person typed into the card's password
     * inputs, by input name; it reaches the waiting tool in memory and is written nowhere. {@code content} carries what
     * the person filled into the card's form fields, by field name: a string, a number or a boolean each. {@code text}
     * is the body of a message card as the person rewrote it; absent sends it as shown.
     */
    @WireRecord
    public record DecisionRequest(String confirmationId, String decision, Map<String, String> secrets,
                                  Map<String, Object> content, String text) {

        public DecisionRequest(String confirmationId, String decision, Map<String, String> secrets) {
            this(confirmationId, decision, secrets, null, null);
        }

        @Override
        public String toString() {
            return "DecisionRequest[confirmationId=" + confirmationId + ", decision=" + decision + ", secrets="
                    + (secrets == null ? "none" : secrets.keySet()) + ", content="
                    + (content == null ? "none" : content.keySet()) + ", text=" + (text == null ? "none" : "rewritten")
                    + "]";
        }
    }

    /** A picture the card took: {@code value} goes as that field's value in the decision's {@code content}. */
    @WireRecord
    public record CardPicture(String value) {
    }

    /**
     * The answer to an accepted decision. {@code issued} are the values the confirmed write made (a password, a code),
     * shown to the person this once — they are in no entry, tool result or record. Absent when the write made none.
     */
    @WireRecord
    public record Decided(List<IssuedValue> issued) {
        @Override
        public String toString() {
            return "Decided[hidden]";
        }
    }

    @WireRecord
    public record IssuedValue(String name, String value) {
        @Override
        public String toString() {
            return "IssuedValue[" + name + "]";
        }
    }

    /** @param text the waiting words exactly as {@code words.waiting} told them */
    @WireRecord
    public record WithdrawRequest(String text) {
    }

    /** @param withdrawn false when the agent had taken the words already: they stand in the conversation */
    @WireRecord
    public record WithdrawResponse(Boolean withdrawn) {
    }

    /** @param sent false when none of the person's words waited: the running answer goes on */
    @WireRecord
    public record SendNowResponse(Boolean sent) {
    }

    /**
     * What goes on in the background after the caller's turns. {@code unlisted} counts tasks nothing more is known of and
     * that cannot be stopped one by one, absent when there is none.
     */
    @WireRecord
    public record BackgroundWork(List<BackgroundTask> tasks, Integer unlisted) {
    }

    /**
     * One background task, as far as its orchestrator told: every field but {@code id} and {@code kind} may be absent.
     * {@code kind} is the orchestrator's own (local_bash|local_agent|local_workflow|…) or {@code command}, a command the
     * conversation waits for. {@code detail} is a subagent's prompt or that command.
     */
    @WireRecord
    public record BackgroundTask(String id, String kind, String title, String agent, String workflow, Long startedAt,
                                 Long tokens, Integer toolCalls, String lastTool, String summary, String detail) {
    }

    @WireRecord
    public record StopBackgroundRequest(List<String> taskIds) {
    }

    /** {@code notRunning}: not running any more, or never the caller's. {@code failed}: it is not known whether they ended. */
    @WireRecord
    public record StopBackgroundResponse(List<String> stopped, List<String> notRunning, List<String> failed) {
    }

    /** interrupt and delete carry an empty object. */
    @WireRecord
    public record EmptyRequest() {
    }

    /**
     * One page of a data table, read again as the caller — their Access Rules and Masking, not those of the person whose
     * call returned it. {@code offset} is the first row's position; {@code more} says the next page starts at
     * {@code offset} plus the rows received. {@code rowCount} is absent when the source does not tell it.
     */
    @WireRecord
    public record TablePage(List<TableColumn> columns, List<List<JsonNode>> rows, Long offset, Long rowCount,
                            Boolean more) {
    }

    /** {@code label} is the display name and absent when there is none. */
    @WireRecord
    public record TableColumn(String name, String label) {
    }

    /**
     * The server's answer to a lookup the workspace made as the caller with a tool the server lets the screen call — the
     * tool's own JSON, out of its {@code success}/{@code data} envelope, so the screen reads the server's shapes. Nothing of
     * it is kept.
     */
    @WireRecord
    public record DataLookup(JsonNode result) {
    }

    /**
     * The screen a tool of the attached data server names in {@code _meta.ui.resourceUri}, as an MCP Apps resource:
     * {@code html} is its body exactly as the server gave it and {@code mimeType} is {@code text/html;profile=mcp-app}.
     */
    @WireRecord
    public record UiResource(String uri, String mimeType, String html) {
    }

    /**
     * The Tool Screen attached now to the tool of one call, with that call's result as the server gave it: {@code input}
     * is the call's arguments, {@code content} its content blocks (without the bytes of images and sounds) and
     * {@code structuredContent} is absent when the server gave none. {@code version} names the screen's version — the
     * failure of a drawing is told with it. Asked for the head only, {@code html}, {@code content} and
     * {@code structuredContent} are absent.
     */
    @WireRecord
    public record ToolScreen(String server, String tool, long version, JsonNode input, String html, JsonNode content,
                             JsonNode structuredContent) {
    }

    /** The version of the Tool Screen that could not draw — never what it was drawing. */
    @WireRecord
    public record ToolScreenFailure(Long version) {
    }

    /**
     * Calls a tool the attached data server marks for the app ({@code _meta.ui.visibility} holds {@code app}), as the
     * caller: {@code arguments} are that tool's own arguments — only the names its {@code inputSchema} declares, each of
     * the JSON shape it declares, no top-level string blank. A tool whose schema takes {@code workflowId} and
     * {@code index} points at a result by its place on the screen ({@code node}, {@code table}) instead. The answer is
     * {@link ScreenResult}. {@code workflowId} is as in {@link SqlRunRequest}.
     */
    @WireRecord
    public record ScreenRequest(JsonNode arguments, String workflowId) {
    }

    /**
     * The answer to a screen tool call: {@code result} is the tool's own JSON, out of its {@code success}/{@code data}
     * envelope, when it finished; {@code pending} instead when the tool writes and the caller is asked first. Exactly
     * one of the two is present. {@code resourceUri} is the screen the tool names for its result
     * ({@code _meta.ui.resourceUri}), when it names one — {@code GET …/ui-resource} reads it.
     */
    @WireRecord
    public record ScreenResult(JsonNode result, ScreenPending pending, String resourceUri) {

        public ScreenResult(JsonNode result, ScreenPending pending) {
            this(result, pending, null);
        }
    }

    /**
     * The question to the caller before a screen tool writes — {@code message} and {@code requestedSchema} as the server
     * wrote them (a form elicitation), or, for a server not registered as asking before its writes, quring's own question
     * naming the server, the tool and every argument, put before the server is called. An answer may bring another: the
     * server's own. The screen shows them to the caller and sends the caller's answer back in a
     * {@link ScreenAnswerRequest} with {@code token} and {@code state} as they are. Only the caller may answer it, only in
     * this session, for the same call, before {@code expiresAt} (epoch milliseconds). {@code id} names the question in the
     * Audit Log.
     */
    @WireRecord
    public record ScreenPending(String id, String message, JsonNode requestedSchema, String state, String token,
                                Long expiresAt) {
    }

    /**
     * The caller's answer to a {@link ScreenPending}, sent to the same tool with the same {@code arguments} and
     * {@code workflowId} as the call that asked. {@code action} is {@code accept} (with {@code content}, the form's values),
     * {@code decline} or {@code cancel}.
     */
    @WireRecord
    public record ScreenAnswerRequest(JsonNode arguments, String workflowId, String token, String state, String action,
                                      JsonNode content) {
    }

    /**
     * Runs SQL in the workspace as the caller. Exactly one of {@code sql} (a statement the screen wrote — the person's
     * own only for those above the SQL floor, a table preview's {@code SELECT *} for everyone) and {@code cursor} (the
     * {@link SqlPage#cursor()} of an earlier page, to read on) is given. A body with {@code table} is refused — the agent
     * writes no statement of its own.
     * {@code workflowId} is the session's Workflow whose answer the workspace slot belongs to, absent when none — it goes
     * into the Audit Log line.
     */
    @WireRecord
    public record SqlRunRequest(String sql, String cursor, String table, String workflowId) {
    }

    /**
     * One page of a SQL run, as the caller's Access Rules and Masking let them read it. {@code offset} is the first row's
     * position and absent on a first page that holds every row; {@code rowCount} is the whole result's and absent when
     * the source did not tell it. {@code cursor} is present only when rows remain: pass it alone to read on — it runs the
     * same SQL again, so rows that changed in between can shift, and it expires after a day. {@code resolvedNames} are the
     * names quvi rewrote before running, absent when none.
     */
    @WireRecord
    public record SqlPage(List<SqlColumn> columns, List<List<JsonNode>> rows, Long offset, Long rowCount, String cursor,
                          List<ResolvedName> resolvedNames) {
    }

    /** {@code type} is absent when the source did not tell it. */
    @WireRecord
    public record SqlColumn(String name, String type) {
    }

    /** A name quvi rewrote before running: {@code kind} (TABLE, COLUMN, …) and the name {@code from} → {@code to}. */
    @WireRecord
    public record ResolvedName(String kind, String from, String to) {
    }

    /**
     * {@code entries} are {@link Entries} objects — the workflows' messages and nodes in stream order — kept as raw JSON
     * because an unknown {@code type} passes through whole.
     */
    @WireRecord
    public record EntryPage(List<JsonNode> entries) {
    }

    /**
     * What a conversation's stream left out, one page: {@code events} are {@link Events} in stream order, {@code earlier} is the
     * {@code upTo} of the page before and absent at the beginning.
     */
    @WireRecord
    public record EventPage(List<JsonNode> events, Long earlier) {
    }

    /**
     * All that was said in one stretch of talk with the voice so far, oldest first. {@code withoutPcNames} is the same without what the
     * voice said once it was told names of the PC: a deployment that hides them (PCF-I20) keeps that in its place.
     */
    @WireRecord
    public record VoiceTalkRequest(List<Entries.VoiceLine> lines, List<Entries.VoiceLine> withoutPcNames) {
    }

    @WireRecord
    public record ReactionPerson(String id, String name) {
    }

    @WireRecord
    public record Reaction(String emoji, Integer count, Boolean mine, List<ReactionPerson> people) {
    }

    @WireRecord
    public record ReactRequest(String emoji, Boolean add) {
    }

    @WireRecord
    public record ReactResponse(Boolean ok, List<Reaction> reactions, List<String> readSessions) {
    }
}
