package com.daquv.quvi.service.mcp.server;

import java.util.List;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 데이터 표면이 내는 VOC 등록 도구(RegisterVoc)의 이름·설명·입력 스키마.
 *
 * <p>설명의 독자는 handler 코드를 못 보는 밖의 agent 다 — 언제 권할지가 곧 이 도구의 계약이라 설명이 그 시점을 정한다.
 * 사유 목록은 없다: 내용을 agent 가 자유롭게 풍부히 쓰고 사람이 승인창에서 확인한다.
 */
public final class McpVocCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    public static final String TOOL_REGISTER_VOC = "RegisterVoc";
    static final String ARG_WORKFLOW_ID = "workflowId";
    static final String ARG_CONTENT = "content";
    static final int CONTENT_MAX = 4000;

    /**
     * 펼치기 전에 읽히는 자리(chat 의 지연 도구 목록, 데이터 표면의 instructions)에 서는 권유 시점 — 설명은 펼쳐야 보이므로 이 문장이
     * 없으면 모델은 "VOC" 라는 말이 이름과 맞을 때만 도구를 연다.
     */
    public static final String GROUP = "VOC";
    public static final String WHEN = "When the user doubts or disputes an answer they received — it contradicts what they "
            + "know, another source or what they expected — and trying again in this conversation did not fix it, or the "
            + "cause looks beyond what you can change (data that is not there, a definition that differs): offer once, "
            + "for that answer, to leave it for the operators as a VOC — instead of asking the user again for conditions or data "
            + "you cannot get yourself; the user confirms it themselves";

    /** 밖의 agent 가 VOC 를 등록했다고 말하지 않게 — 등록은 사람이 확인해 보낼 때만 선다. */
    public static final String SENT_BY_THE_USER = "If the user declines, do not offer it again for that answer. A VOC "
            + "exists only when the user sends it: RegisterVoc puts a draft before them to confirm, so never say you "
            + "registered it or will keep it on file — and when RegisterVoc is refused, no draft stands either.";

    private McpVocCatalog() {}

    public static List<String> names() {
        return List.of(TOOL_REGISTER_VOC);
    }

    static ObjectNode tool() {
        ObjectNode props = MAPPER.createObjectNode();
        props.set(ARG_WORKFLOW_ID, MAPPER.createObjectNode().put("type", "string")
                .put("description", "`workflowId` of the most recent answer the user is objecting to."));
        props.set(ARG_CONTENT, MAPPER.createObjectNode().put("type", "string").put("maxLength", CONTENT_MAX)
                .put("description", "The VOC text the user reviews and edits before it is registered. First line: one "
                        + "sentence naming the problem — it becomes the Issue title. Then, as plain text: what the user "
                        + "asked, what the answer said (the figures that are in question), what the user says is wrong "
                        + "or expected, and anything you checked or tried that the operators should know. Mark what the "
                        + "user said as theirs, and your own observations as yours; do not present your guess as the "
                        + "user's words. The question, answer and SQL of that answer are attached by the server — "
                        + "do not paste them."));
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.set("properties", props);
        ArrayNode required = schema.putArray("required");
        required.add(ARG_WORKFLOW_ID);
        required.add(ARG_CONTENT);
        schema.put("additionalProperties", false);

        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_REGISTER_VOC);
        tool.put("description",
                "Leaves a VOC (the user's objection to an answer) for the operators of the user's Universe, who read it "
                + "and reply to the user on the web screen. Nothing is stored until the user reviews the text you wrote and "
                + "confirms it themselves: in a form their client shows, or, in the web chat, in a card under your answer "
                + "(then do not say it was registered); a client that can show neither writes nothing. The user can "
                + "withdraw a registered VOC until an operator answers it; you cannot. "
                + "When to offer it: the user's own words about an answer they received show doubt, contradiction, "
                + "surprise or a gap from what they expected — about what the answer says, such as a figure that "
                + "differs from what they expected or from another source — and the answer still looks wrong after you "
                + "tried to fix it in the conversation (asked again, checked what differs), or the cause looks beyond "
                + "what you can change (data that is not there, a definition that differs). Fix first: a user who says "
                + "an answer is wrong wants a right one, not a report. Judge by what they mean, from the whole "
                + "conversation, not by particular words or by a fixed pattern. "
                + "When not to: when the user is exploring (a follow-up for more detail), asks to change how the answer "
                + "is shown (format, wording, language, chart), or has not questioned the answer. Never offer it on "
                + "your own initiative for an answer nobody questioned, and never ask the user to rate an answer. "
                + "How: ask the user first, in your own words, whether to leave it with the operators, and call this only "
                + "if they agree. Ask once per answer; if they decline, do not offer it again for that answer. "
                + "Takes the `workflowId` of the answer being questioned and the VOC text; returns whether it was "
                + "registered and the VOC Issue number, or that nothing was written.");
        tool.set("inputSchema", schema);
        return tool;
    }
}
