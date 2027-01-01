package com.daquv.quviagent.contract;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Stream events, discriminated by {@code type}. {@code seq} is the SSE id and grows within one reader's stream: it counts what
 * that reader is given, so an event another participant may not see leaves no gap. A consumer reads an unknown {@code type} as
 * raw JSON and passes it on; {@code message} and {@code node} stay raw for the same reason.
 */
public final class Events {

    private Events() {
    }

    /** {@code trigger} is person|trigger|background. */
    @WireRecord
    public record WorkflowStarted(Long seq, String type, String workflowId, String trigger, Long at) {
    }

    /**
     * {@code status} is completed|interrupted|failed. {@code quiet} is true where a turn that news opened ended with nothing for
     * the person, absent otherwise.
     */
    @WireRecord
    public record WorkflowCompleted(Long seq, String type, String workflowId, String status, ErrorEnvelope error,
                                    JsonNode usage, Boolean quiet) {
    }

    /** A person's words or the agent's answer; {@code workflowId} is absent for a message that called no agent. */
    @WireRecord
    public record MessageStarted(Long seq, String type, String workflowId, JsonNode message) {
    }

    @WireRecord
    public record MessageCompleted(Long seq, String type, String workflowId, JsonNode message) {
    }

    @WireRecord
    public record MessageDelta(Long seq, String type, String messageId, String text) {
    }

    /** A step of a workflow — a tool call, a question, a confirmation, a task, a compaction or a notice. */
    @WireRecord
    public record NodeStarted(Long seq, String type, String workflowId, JsonNode node) {
    }

    @WireRecord
    public record NodeCompleted(Long seq, String type, String workflowId, JsonNode node) {
    }

    /**
     * A person edited a message of theirs: {@code entryId} and everything after it was taken back. {@code workflowIds} are the
     * workflows taken back whole; the workflow {@code entryId} joined is not among them and is taken back from it on.
     */
    @WireRecord
    public record MessagesRetracted(Long seq, String type, String entryId, List<String> workflowIds) {
    }

    /**
     * The replay that follows starts partway: everything up to {@code seq} is left out and read a page at a time with
     * {@code GET …/sessions/{id}/events?upTo=<seq>}. Sent only to a reader that asked for the recent turns, before the replay.
     */
    @WireRecord
    public record HistoryEarlier(Long seq, String type) {
    }

    @WireRecord
    public record SessionUpdated(Long seq, String type, String state, String title, Long unreadAt) {
    }

    /**
     * The reader's own words sent into the running turn that the agent has not taken yet, all of them, in the order sent.
     * {@code seq} is the last one given, so it is no replay point: a reader takes the latest whatever its number.
     *
     * @param withdrawable true when they can be withdrawn, else absent
     * @param spoken       those of {@code texts} that were requests made by voice, absent when none. Taken back to be edited they
     *                     would lose what went to the agent with them
     * @param attachments  the names of the files sent with each of {@code texts}, in the same order; absent when none carries any
     */
    @WireRecord
    public record WordsWaiting(Long seq, String type, List<String> texts, Boolean withdrawable,
                               List<String> spoken, List<List<String>> attachments) {
    }

    @WireRecord
    public record Usage(Long seq, String type, UsageContext context) {
    }

    @WireRecord
    public record UsageContext(Long used, Long window) {
    }

    @WireRecord
    public record Ping(Long seq, String type) {
    }

    /**
     * One event of the person's session-list stream ({@code GET /api/sessions/stream}). {@code type} is
     * {@code session.changed} — something in that session's row may have changed for this person, read the list again —
     * or {@code session.read} with {@code readAt}, the person's read mark having moved forward on some screen.
     */
    @WireRecord
    public record SessionListEvent(String type, String sessionId, Long readAt) {
    }

    /** The agent is still waiting on that call — not a sign the tool is working. {@code at} is when the signal was made. */
    @WireRecord
    /** @param steps 맡긴 질문의 데이터 에이전트 단계(quvi-data 가 낸 그대로). 없으면 빠진다 */
    public record ToolProgress(Long seq, String type, String workflowId, String nodeId, Long elapsedMs, Long at,
                               JsonNode steps) {
    }
}
