package com.daquv.quvi.service.mcp.server;

import java.util.List;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 데이터 표면이 켠 배포에서만 내는 시작 질문 읽기 도구(ListStarterQuestions)의 이름·설명·입력 스키마.
 *
 * <p>설명의 독자는 handler 코드를 못 보는 밖의 client 다. 이 도구는 사람이 빈 대화 화면에서 보는 목록을 그 사람의 Universe 에서
 * 읽어 가는 길이라, 데이터에 묻는 질문이 아님을 첫 문장에 적는다.
 */
public final class McpStarterQuestionCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    public static final String TOOL_LIST_STARTER_QUESTIONS = "ListStarterQuestions";

    private McpStarterQuestionCatalog() {}

    public static List<String> names() {
        return List.of(TOOL_LIST_STARTER_QUESTIONS);
    }

    static ObjectNode tool() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.set("properties", MAPPER.createObjectNode());
        schema.put("additionalProperties", false);

        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_LIST_STARTER_QUESTIONS);
        tool.put("description",
                "Lists the Starter Questions of the signed-in user's Universe: the sentences the web chat offers on its empty "
                + "conversation screen as first questions. It reads only and asks the data agent nothing — to get data, "
                + "use ExecuteSql. Takes no argument: the Universe is the user's own, never a parameter. "
                + "Returns `questions` (each `{question}`) in the order the web chat shows them — the ones the Universe's "
                + "operator pinned first, then ones drawn anew on every call — and `redrawable`, true when calling "
                + "again may give other drawn lines. An empty list is a normal answer (the user has no Universe, or "
                + "the Universe offers none). A sentence is the user's to send or edit: hand it over as a suggestion, "
                + "and do not send it as the user's question on your own.");
        tool.set("inputSchema", schema);
        return tool;
    }
}
