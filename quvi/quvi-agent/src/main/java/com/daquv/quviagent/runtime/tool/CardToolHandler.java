package com.daquv.quviagent.runtime.tool;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 결과를 그리는 MCP Apps 자원({@code _meta.ui.resourceUri})을 밝힌 도구의 결과를 이 턴의 카드로 남긴다 — 어느 서버·어느 도구든 같은
 * 규칙이다. 결과의 {@code structuredContent} 가 {@code text}(사람에게 보일 문장)를 실었으면 카드로 남기고 답 글의
 * {@code [[data_response:id]]} 자리에 세운다. 다른 도구 호출은 모두 {@link McpToolHandler} 가 그대로 부른다.
 *
 * <p>계약: 한 인스턴스는 한 턴의 것이다 — 카드는 그 턴에 쌓인다. 도구 호출은 모두 같은 {@link ToolGate} 를 지나 같은 신원·감사다.
 */
public final class CardToolHandler implements ToolHandler, AnswerShaper {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final ToolGate gate;
    private final Map<String, String> screens;
    private final List<LlmMessage> earlier;
    private final ToolImages images;
    private final Map<String, String> screenOfCall = new ConcurrentHashMap<>();
    private final List<Map<String, Object>> cards = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> shown = Collections.synchronizedSet(new HashSet<>());

    /**
     * @param cardTools 서버가 결과를 그리는 자원을 밝힌 도구 이름 — {@link #cardTools}
     * @param earlier   이 턴이 이어받은 대화 — 카드 id 를 앞 턴들 다음으로 매긴다
     */
    public CardToolHandler(ToolGate gate, Set<String> cardTools, List<LlmMessage> earlier) {
        this(gate, cardTools.stream().collect(Collectors.toMap(name -> name, name -> "")), earlier);
    }

    /** @param screens 서버가 결과를 그리는 자원을 밝힌 도구 이름 → 그 자원의 주소 — {@link #screens} */
    public CardToolHandler(ToolGate gate, Map<String, String> screens, List<LlmMessage> earlier) {
        this(gate, screens, earlier, ToolImages.NONE);
    }

    public CardToolHandler(ToolGate gate, Map<String, String> screens, List<LlmMessage> earlier, ToolImages images) {
        this.images = images;
        this.gate = gate;
        this.screens = Map.copyOf(screens);
        this.earlier = List.copyOf(earlier);
    }

    /** 서버가 결과를 그리는 MCP Apps 자원을 밝힌 도구. */
    public static Set<String> cardTools(Collection<McpToolSpec> specs) {
        return screens(specs).keySet();
    }

    /** 서버가 결과를 그리는 MCP Apps 자원을 밝힌 도구의 이름 → 그 자원의 주소. */
    public static Map<String, String> screens(Collection<McpToolSpec> specs) {
        Map<String, String> out = new HashMap<>();
        specs.stream().filter(s -> s.uiResourceUri() != null && !s.uiResourceUri().isBlank())
                .forEach(s -> out.put(s.name(), s.uiResourceUri()));
        return out;
    }

    @Override
    public String screenOf(String toolCallId) {
        return screenOfCall.get(toolCallId);
    }

    // 붙은 서버의 도구다 — 무엇을 받는지는 그 서버가 정하고 스스로 거절한다.
    @Override
    public boolean judgesUndeclaredArguments(String toolName) {
        return true;
    }

    @Override
    public boolean asksAtGate() {
        return true;
    }

    @Override
    public boolean canHandle(String toolName) {
        return screens.containsKey(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        ToolGate.Called result = gate.callStructured(control, toolCallId, toolName,
                arguments == null ? Map.of() : arguments);
        String text = result.text();
        JsonNode structured = result.structured();
        if (ToolResponse.isError(text) || structured == null || !structured.path("text").isTextual()) {
            // 문장 카드가 아닌 결과는 그 도구가 밝힌 화면이 그린다 — 결과는 싣지 않고 화면이 같은 호출을 보는 사람으로 다시 한다.
            String screen = screens.get(toolName);
            if (!ToolResponse.isError(text) && screen != null && !screen.isBlank()) {
                screenOfCall.put(toolCallId, screen);
            }
            return images.show(control, toolName, result, text);
        }
        return images.show(control, toolName, result, withPlacement(text, recordCard(structured), toolName));
    }

    // ===== 카드 =====

    // 값을 채운 문장을 턴에 — 화면이 카드로 연다. 답 글이 이 문장을 가리킬 id 는 대화 안의 호출 순서다(앞 턴이 매긴 것 다음).
    private String recordCard(JsonNode structured) {
        Map<String, Object> card = MAPPER.convertValue(structured, new TypeReference<Map<String, Object>>() {});
        synchronized (cards) {
            String id = DataResponseRefs.nextId(earlier, cards);
            card.put(DataResponseRefs.ID_KEY, id);
            cards.add(card);
            return id;
        }
    }

    // 모델이 읽는 결과에 id 와 놓는 법을 싣는다 — 서버의 notice 는 카드를 그리지 않는 client 용("그대로 보여라")이라, 대화에서는 카드로
    // 서는 문장을 답에 다시 쓰지 않고 가리키게 바꾼다. 읽지 못하는 모양이면 원문 그대로 둔다.
    private static String withPlacement(String text, String id, String toolName) {
        try {
            JsonNode parsed = MAPPER.readTree(text);
            if (!(parsed instanceof ObjectNode filled)) {
                return text;
            }
            filled.put(DataResponseRefs.ID_KEY, id);
            filled.put("notice", "The user sees `text` as a card — the server filled every number in it from the rows. Put "
                    + DataResponseRefs.tokenOf(id) + " in your answer where that sentence belongs, and do not write the "
                    + "sentence or its numbers yourself; for another number, call " + toolName + " again.");
            return MAPPER.writeValueAsString(filled);
        } catch (JsonProcessingException e) {
            return text;
        }
    }

    // 없는 칸은 null 그대로 — JSON null 로 바꾸면 화면에 빈 칸이 실린다.
    private static JsonNode tree(Object value) {
        return value == null ? null : MAPPER.valueToTree(value);
    }

    @Override
    public Shaped shape(String text) {
        List<Map<String, Object>> turnCards;
        synchronized (cards) {
            turnCards = List.copyOf(cards);
        }
        List<Map<String, Object>> all = DataResponseRefs.withEarlierCards(text, turnCards, earlier);
        String screen = DataResponseRefs.tidy(text, all);
        String history = DataResponseRefs.resolve(screen, all);
        List<Entry.DataResponse> fresh = new ArrayList<>();
        for (Map<String, Object> card : all) {
            Object id = card.get(DataResponseRefs.ID_KEY);
            if (id != null && shown.add(id.toString())) {
                fresh.add(new Entry.DataResponse(id.toString(), String.valueOf(card.get("text")),
                        tree(card.get("parts")), tree(card.get("tables"))));
            }
        }
        return new Shaped(screen, history, fresh);
    }
}
