package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.service.starterquestion.StarterQuestionChatViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 데이터 표면의 MCP {@code prompts} — 부른 사람의 Universe 의 Starter Question 을 빈 대화 화면이 보이는 그대로, 인자 없는 prompt
 * 하나씩으로 낸다. 어느 client 든 같은 길로 첫 질문을 받는다.
 *
 * <p>계약: 이름은 문장에서 나온다 — 같은 문장은 어느 호출에서나 같은 이름이다. 뽑힌 문장은 다시 뽑으면 목록에서 빠질 수 있고, 그
 * 뒤의 {@code prompts/get} 은 모르는 prompt 다. 신원은 요청 스레드의 token 이다({@link StarterQuestionChatViewService#forCaller}).
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpStarterQuestionPrompts {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    static final String NAME_PREFIX = "starter-";
    /** {@code prompts/list} 의 {@code _meta} — 다시 읽으면 뽑힌 문장이 달라질 수 있는가. */
    public static final String META_REDRAWABLE = "com.daquv.quvi/redrawable";

    private final StarterQuestionChatViewService view;

    public static boolean owns(String name) {
        return name != null && name.startsWith(NAME_PREFIX);
    }

    public JsonNode list() {
        StarterQuestionChatDto shown = read();
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode prompts = result.putArray("prompts");
        for (StarterQuestionChatDto.Item item : shown.questions()) {
            ObjectNode prompt = prompts.addObject();
            prompt.put("name", nameOf(item.question()));
            prompt.put("title", item.question());
            prompt.put("description", "A Starter Question of your Universe: sends this sentence to this server as your "
                    + "question.");
        }
        result.putObject("_meta").put(META_REDRAWABLE, shown.redrawable());
        return result;
    }

    /** @return 이 사람의 지금 목록에 그 이름이 없으면 null */
    public JsonNode get(String name) {
        if (!owns(name)) {
            return null;
        }
        for (StarterQuestionChatDto.Item item : read().questions()) {
            if (name.equals(nameOf(item.question()))) {
                ObjectNode result = MAPPER.createObjectNode();
                result.put("description", "A Starter Question of your Universe");
                ObjectNode message = result.putArray("messages").addObject();
                message.put("role", "user");
                message.putObject("content").put("type", "text").put("text", item.question());
                return result;
            }
        }
        return null;
    }

    // 목록은 화면의 장식이다 — 못 읽으면 오류가 아니라 빈 목록이다.
    private StarterQuestionChatDto read() {
        try {
            return view.forCaller();
        } catch (RuntimeException e) {
            log.warn("MCP prompts: Starter Question 을 읽지 못해 빈 목록으로 낸다", e);
            return new StarterQuestionChatDto(List.of(), false);
        }
    }

    static String nameOf(String question) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(question.strip().getBytes(StandardCharsets.UTF_8));
            return NAME_PREFIX + HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
