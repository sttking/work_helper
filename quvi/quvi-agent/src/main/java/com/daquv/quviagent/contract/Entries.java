package com.daquv.quviagent.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * The entries of a session — a workflow's messages (userMessage, agentMessage) and nodes (everything else) — discriminated by
 * {@code type}. A consumer shows an unknown {@code type} as a generic entry.
 */
public final class Entries {

    private Entries() {
    }

    /**
     * Who wrote an entry: {@code kind} is person|agent and {@code id} is the person key or the agent member id — the same
     * {@code id} a session's {@code members} list carries. {@code name} is a display copy and may be absent. An entry
     * without {@code author} reads as the session's first person (a user message) or its agent (anything else).
     */
    @WireRecord
    public record Author(String kind, String id, String name) {
    }

    // visibility (on every entry below): requester|session. requester is shown to the person who started the workflow only and
    // an absent value reads as session. A person in a session with several people sees "requester" only on what they asked
    // for, until they share the workflow — the agent's messages then become session.

    // retracted (on the two messages below): true for a message an edited question took back — from the edited message on, the
    // screen folds them into one line and the next workflow's context does not have them. Absent reads as false. The nodes such
    // a cut takes back (tool calls and the rest) are not sent at all.

    /**
     * {@code joined} is true for a message that joined a running workflow. {@code attachments} are the workspace files the
     * person sent with it (shown under the message), absent when none. {@code at} is epoch ms, absent when unknown.
     * {@code origin} is present when the person did not write the message: brief (the first message of a sub-session), relayed
     * (a later message to it), report (what sub-sessions sent back — {@code reports} lists it) or waited (news of what the
     * conversation waited for). {@code spoken} is true for a request the person made by voice: {@code text} is the request
     * alone, and what went to the agent with it is not sent.
     */
    @WireRecord
    public record UserMessage(String type, String id, String text, Boolean joined, Author author, String visibility,
                              Boolean retracted, List<Attachment> attachments, Long at, String origin,
                              List<WorkReport> reports, Boolean spoken) {
    }

    /**
     * One result or question a sub-session sent to the default chat. {@code status} is
     * completed|interrupted|failed|asking, or idle (it stands still and waits for nothing) or held (its news waits at the
     * limit of turns without the person); {@code files} are the result files now in the default chat's workspace, absent
     * when none.
     */
    @WireRecord
    public record WorkReport(String sessionId, String title, String status, List<String> files) {
    }

    /** A file sent with a message — {@code name} as in the workspace's file list, {@code size} in bytes when known. */
    @WireRecord
    public record Attachment(String name, Long size) {
    }

    /**
     * 데이터 서버가 값을 채운 문장 — 답 글의 {@code [[data_response:<id>]]} 자리에 선다. 답이 가리키지 않은 것은 답보다 앞이다.
     *
     * @param parts  문장의 조각({@code text}, 값이면 {@code expression})
     * @param tables 값을 낸 표
     */
    @WireRecord
    public record DataResponse(String type, String id, String text, JsonNode parts, JsonNode tables, Author author,
                               String visibility) {
    }

    /**
     * What a person said to the voice and what it answered, or a part of a meeting it wrote down; it belongs to no turn, and
     * editing a question above it does not take it back. While the talk goes on it comes again under the same {@code id} with more
     * {@code lines}. {@code author} is that person, also for the lines of the voice.
     */
    @WireRecord
    public record VoiceTalk(String type, String id, List<VoiceLine> lines, Author author) {
    }

    /** {@code by} is person|voice|room|far|picture|gap: room is anybody the microphone heard in a meeting, far what
     * other programs of the PC played meanwhile, picture names a file of the conversation with what the meeting's window newly showed, gap says that a time was not written down.
     * {@code at} is when it began, epoch ms by the clock of the screen that heard it. */
    @WireRecord
    public record VoiceLine(String by, String text, Long at) {
    }

    /** {@code phase} is commentary|final; {@code at} is when it was finished, epoch ms, absent when unknown. */
    @WireRecord
    public record AgentMessage(String type, String id, String text, String phase, Author author, String visibility,
                               Boolean retracted, Long at) {
    }

    /**
     * {@code state} is run|ok|fail; {@code stopReason} is person|timeout and absent when the call was not cut short.
     * {@code input} and {@code outputHead} are truncated previews, never the ground for an approval; {@code input} is the
     * call's arguments as JSON text, without its SQL statements for a reader below the SQL floor. {@code tables} are the
     * data tables the call returned, in order, and absent when it returned none; a table is opened by its position in this
     * list ({@code GET …/workflows/{workflowId}/nodes/{id}/tables/{n}}). {@code sql} is the statement of a call
     * whose tool declares that argument as SQL ({@code contentMediaType: application/sql}), from its start on — absent on
     * any other call, on a read-on that passed only a cursor, and for
     * a reader below the SQL floor. {@code screen} is present when the call's tool names a screen for its result: the
     * result itself is not carried — the screen calls the tool again, as whoever looks, with {@code screen.input}, the
     * call's own arguments. {@code resultKept} is true when quring kept this call's result for a Tool Screen: the result
     * is not carried — {@code GET …/workflows/{workflowId}/nodes/{id}/tool-screen} gives it with the screen to the person
     * who started the turn, and is not found for anybody else or when no Tool Screen is attached any more.
     */
    @WireRecord
    public record ToolCall(String type, String id, String name, String server, String target, String state,
                           Long startedAt, String stopReason, String input, String outputHead, Long chars,
                           String parentId, Long endedAt, String errorCode, Author author, String visibility,
                           List<Table> tables, String sql, Screen screen, Boolean resultKept) {
    }

    /** The screen of a tool call: its {@code ui://} address and the arguments of the call it draws. */
    @WireRecord
    public record Screen(String uri, Map<String, Object> input) {
    }

    /**
     * A data table's head — never its rows. {@code rowCount} is how many rows the call received and {@code more} that the
     * source had more; the rows are read again, page by page, as whoever opens the table.
     *
     * <p>One per SQL item of the answer, failures included: a failed item has {@code error} and no columns, and has no
     * rows to open. {@code sql} is the statement the data agent wrote, before Access Rules went in. {@code accessRules}
     * are the rules that went into the requester's own run — present only on the requester's view, never on a shared
     * one, since whoever else opens the table is read under their own rules. {@code downloads} are quvi-data's file links
     * for the item as it wrote them (format → URL), opened signed in to QUVI; they go on a shared view too, since whoever
     * else opens one gets the rows under their own Access Rules and Masking.
     */
    @WireRecord
    public record Table(List<TableColumn> columns, Long rowCount, Boolean more, Boolean largeResult, String name,
                        String sql, String notRerunnable, String error, JsonNode queryBreakdown,
                        List<JsonNode> accessRules, JsonNode downloads) {
    }

    /** {@code label} and {@code type} are absent when the source did not tell them. */
    @WireRecord
    public record TableColumn(String name, String label, String type) {
    }

    /**
     * {@code kind} is ask|form, {@code state} open|answered|stale; {@code origin} declared|model reads as model when absent.
     * {@code prompt} is the whole question as text, enough to ask and answer without the structure. {@code questions} is what
     * the question card draws — 1 to 4, each a {@code header} (one word), a {@code question}, 2 to 4 {@code options} or none
     * (answered in the person's own words) and {@code multiSelect}; absent when the agent had no structure to give.
     * {@code answer} is the card's answer as text, once answered.
     * {@code async} is true for a question the turn does not wait on, also one it waited on until the person said something
     * else: it stays open after the workflow ends, and its answer goes to the agent as the person's next message, so
     * {@code answer} is absent unless an agent wrote it on the card. Absent otherwise.
     * {@code no} is the number the card is named by in words: no two cards that stand before one person at once share it.
     * Absent on a card from before cards had numbers.
     */
    @WireRecord
    public record Question(String type, String id, String kind, String prompt, List<JsonNode> fields, String state,
                           String origin, Author author, String visibility, List<AskedQuestion> questions,
                           String answer, Boolean async, String no) {
    }

    /** One question of a question card; {@code options} absent is an open question. */
    @WireRecord
    public record AskedQuestion(String header, String question, List<AskedOption> options, Boolean multiSelect) {
    }

    /** {@code preview} is text to read before picking, line breaks as written; absent when the agent gave none. */
    @WireRecord
    public record AskedOption(String label, String description, String preview) {
    }

    /**
     * {@code state} is waiting|approved|rejected|expired|done; {@code origin} declared|model reads as model when absent.
     * {@code changes} lists what changes, from the current value to the new one; {@code secretFields} names the
     * password inputs the card shows — their values travel only in the decision, never in an entry. {@code form} is the
     * fields the person fills on the card ({@code properties}, {@code required}), as the server asked; the values travel
     * only in the decision. {@code decidedAt} is when it stopped waiting (epoch millis); absent while it waits.
     * {@code message} is there when the card sends a message to a room. {@code page} is quring's own page (path and query)
     * where the person types the secret and decides; it is there only while the card waits. {@code preview} is where
     * the screen reads a Tool Screen that is not attached yet, as it reads a call's; it too is there only while the card
     * waits. {@code arguments} are the arguments of the call quring itself asks about, a line each and none cut.
     * {@code no} is the card's number, as a {@link Question}'s.
     */
    @WireRecord
    public record Confirmation(String type, String id, String tool, List<String> summary, Long rowCap, Long expiresAt,
                               String state, String origin, Author author, String visibility, List<Change> changes,
                               String warning, List<String> secretFields, Map<String, Object> form, Long decidedAt,
                               ConfirmMessage message, String page, ConfirmPreview preview,
                               List<String> arguments, String no, List<ConfirmSection> sections, String source,
                               Map<String, String> secretNames) {
    }

    /** What is no changed item but has to be read before pressing: a list, or a text kept as it is written. */
    @WireRecord
    public record ConfirmSection(String name, List<String> items, String text) {
    }

    /**
     * The session, turn and call id that {@code tool-screen} is asked with for a card's preview. {@code summary} stands in
     * place of the card's own while the preview is drawn; absent when the preview says nothing of the card's words.
     */
    @WireRecord
    public record ConfirmPreview(String sessionId, String workflowId, String callId, List<String> summary) {
    }

    /**
     * A message to a room, waiting on its card or ended there. {@code to} is the person's or the room's name, {@code kind}
     * direct|group|notice, {@code personId} the other person of a 1:1. {@code files} are files of the session's workspace.
     * {@code result} is sent|failed once the decision was carried out, absent before. {@code replyTo} is the message it
     * answers, as it was when the card came up.
     */
    @WireRecord
    public record ConfirmMessage(String to, String kind, String personId, String text, List<ConfirmFile> files,
                                 String result, ConfirmOriginal replyTo) {
    }

    /** {@code text} is the first line, absent when only files ({@code files}, their number) were sent. */
    @WireRecord
    public record ConfirmOriginal(String author, String text, Integer files) {
    }

    @WireRecord
    public record ConfirmFile(String name, Long size) {
    }

    /**
     * {@code picture} is there only while the card waits and only when the item is a picture. {@code edit}, also only while it
     * waits, is the input the person may change the new value in, shaped as one field of {@code form}; the changed value goes in
     * the decision's {@code content} under {@code target}.
     */
    @WireRecord
    public record Change(String target, String from, String to, ChangePicture picture, Map<String, Object> edit,
                         ChangeShown shown, Boolean kept) {
    }

    /**
     * The item and its two values in the person's words. {@code rawFrom} and {@code rawTo} are the stored values those words
     * stand for, absent where the words are the value.
     */
    @WireRecord
    public record ChangeShown(String name, String from, String to, String rawFrom, String rawTo) {
    }

    /**
     * The two pictures of a changed item. {@code now} and {@code then} name kept images of {@code /api/branding/images};
     * absent is the product's own. {@code pick} says the new one is the card's: given (read it at the card's
     * {@code pictures/{field}}) or wanted (the person has to choose it before approving).
     */
    @WireRecord
    public record ChangePicture(String field, String now, String then, String pick) {
    }

    /**
     * {@code state} is run|ok|fail|stopped. {@code kind} is absent for a subagent; {@code background} is what the call
     * {@code parentId} left running, such as a shell command.
     */
    @WireRecord
    public record Task(String type, String id, String title, String state, String parentId, String lastTool,
                       String kind, Author author, String visibility) {
    }

    @WireRecord
    public record Compaction(String type, String id, Author author, String visibility) {
    }

    /**
     * A file the workflow made or changed in the session's workspace. {@code name} is relative to the workspace
     * ({@code outputs/…}) and opens it with {@code GET …/sessions/{id}/files/content?name=}.
     */
    @WireRecord
    public record File(String type, String id, String name, Long size, Author author, String visibility) {
    }

    /**
     * The workflow's work plan. The agent sends the whole list again under the same {@code id} each time it changes it; a
     * consumer replaces the node by {@code id}. {@code status} is pending|in_progress|completed.
     */
    @WireRecord
    public record Plan(String type, String id, List<Todo> todos, Author author, String visibility) {
    }

    @WireRecord
    public record Todo(String content, String status) {
    }

    /**
     * A request to open the workspace page {@code name} ({@code outputs/…html}) in the Canvas pane. The page is read with
     * {@code GET …/sessions/{id}/canvas?name=}. With {@code answer} true the tab shows an answer as the
     * conversation has it, and {@code name} is the tab's title; absent for a file. The answer is that of this entry's own
     * workflow, or of the workflow {@code of} of the same conversation.
     */
    @WireRecord
    public record Canvas(String type, String id, String name, Boolean answer, String of, Author author, String visibility) {
    }

    /**
     * A request that the screen of the person who started the workflow look at ({@code mode} look), operate
     * ({@code mode} control) or tell and change the tabs of ({@code mode} tabs) the
     * Canvas, call the tools of the app it shows ({@code mode} app), or tell what stands on it ({@code mode} screen: {@code shape} is a {@link SessionApi.Screen}), and answer in the same workflow, with {@code POST …/answers} and the node's {@code id} as {@code questionId}.
     * {@code name} is the page to look at, the tab that must be in front to operate it, or the tab to change or wait for; absent
     * for the tab in front. {@code actions} are the steps to do in order; for tabs at most one, {@code action}
     * open|close|show_tab|close_tab with {@code discard} to close a tab that holds unsaved work. {@code waitMs} is how long the workflow waits for the answer, in
     * milliseconds: the screen does nothing for it after that. {@code state} is open|answered|stale, as for a question.
     */
    @WireRecord
    public record CanvasLook(String type, String id, String mode, String name, List<JsonNode> actions, Long waitMs, String state,
                             Author author, String visibility) {
    }

    /** Up to three questions the person may ask next, offered after a completed workflow. */
    @WireRecord
    public record FollowUps(String type, String id, List<String> questions, Author author, String visibility) {
    }

    /**
     * {@code trigger.failed} and {@code trigger.off} are the system's words in the session: a Conversation Trigger of its
     * owner failed, or was switched off for failing. They belong to no workflow. {@code agent.said} is what an agent
     * told the person with CallHuman: {@code text} and {@code detail} are its words, {@code source} the title and
     * {@code sessionId} the id of the session it came from, both absent when it was said by this session itself. That
     * session may have been deleted since. {@code account.full} tells a System Admin that conversations were moved off a
     * nearly full Claude account, or that there is no account to move them to: {@code text} is written in that person's
     * language.
     *
     * @param source 실패한 쪽의 이름 — {@code failure.*} 줄의 provider·MCP Server, {@code trigger.*} 줄의 트리거. 그 밖의 줄에는 없다
     * @param detail 사유 한 줄 — provider 가 4xx 로 거절하며 적은 것({@code failure.llm.*})이나 트리거가 실패한 까닭, 있을 때만
     * @param at     적힌 때(epoch ms) — {@code trigger.*}·{@code agent.said}·{@code account.full} 줄에만
     */
    @WireRecord
    public record Notice(String type, String id, String level, String code, String text, String visibility,
                         String source, String detail, Long at, String sessionId) {

        public Notice(String type, String id, String level, String code, String text, String visibility,
                      String source, String detail, Long at) {
            this(type, id, level, code, text, visibility, source, detail, at, null);
        }
    }
}
