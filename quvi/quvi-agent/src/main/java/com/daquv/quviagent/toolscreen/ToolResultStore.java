package com.daquv.quviagent.toolscreen;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.CardScreens;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Tool Screen 이 그릴 도구 호출의 결과를 두는 곳 — 서버가 낸 그대로이고, 모델에게 가는 글처럼 자르지 않는다.
 *
 * <p>불변식: 결과는 그 턴을 시작한 사람의 것이다 — 그 사람의 권한으로 읽은 것이라, 다른 사람에게는 있다는 것도 알리지 않는다. 내용은 Audit
 * Log 와 서버 로그에 남기지 않는다.
 */
@Component
public class ToolResultStore implements CardScreens {

    /** 결과 하나({@code content} 와 {@code structuredContent})의 상한 — 넘으면 자르지 않고 두지 않는다. */
    public static final int MAX_BYTES = 1024 * 1024;
    public static final String TEXT = "tool_result";
    private static final String RESULT = "result";
    private static final String HTML = "html";
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** 어느 호출의 결과인가. {@code server}·{@code tool} 은 등록한 서버 이름과 그 서버가 붙인 도구 이름이다. */
    public record Call(String sessionId, String workflowId, String callId, String person, String server, String tool) {
    }

    /**
     * @param structuredContent 서버가 내지 않았으면 null
     * @param html              확인 카드의 미리 보기가 그릴 HTML. 호출의 결과면 null — 지금 붙은 것으로 그린다
     */
    public record Kept(String server, String tool, JsonNode input, JsonNode content, JsonNode structuredContent,
                       String html) {
    }

    private final QuringToolResultRepository results;
    private final LongTexts texts;
    private final TransactionTemplate tx;

    ToolResultStore(QuringToolResultRepository results, LongTexts texts, PlatformTransactionManager transactions) {
        this.results = results;
        this.texts = texts;
        this.tx = new TransactionTemplate(transactions);
    }

    /** @return 두었는가 — 상한을 넘었거나 그 사람이 이미 대화를 지웠으면 두지 않는다 */
    public boolean keep(Call call, Map<String, Object> input, JsonNode content, JsonNode structuredContent) {
        return put(call, input, content, structuredContent, null);
    }

    /** 아직 붙지 않은 HTML 과 그것이 그릴 결과를 확인 카드가 기다리는 동안 둔다 — {@link #drop} 으로 걷는다. */
    public boolean keepPreview(Call call, JsonNode input, JsonNode content, JsonNode structuredContent, String html) {
        return put(call, input, content, structuredContent, html);
    }

    // 아직 끝나지 않은 호출의 화면이라 결과는 비어 있고, 화면은 호출의 인자만 받는다.
    @Override
    public boolean put(Place place, Map<String, Object> arguments, String html) {
        return put(new Call(place.sessionId(), place.workflowId(), place.callId(), place.person(), place.server(), place.tool()),
                arguments, null, null, html);
    }

    @Override
    public void drop(Place place) {
        drop(place.workflowId(), place.callId());
    }

    /** 화면이 받을 결과 — 그림·소리·파일의 바이트는 빠진다. */
    public static ObjectNode drawable(JsonNode content, JsonNode structuredContent) {
        ObjectNode result = MAPPER.createObjectNode();
        result.set("content", withoutBinary(content));
        if (structuredContent != null) {
            result.set("structuredContent", structuredContent);
        }
        return result;
    }

    /** {@link #drawable} 이 둘 수 있는 크기를 넘는가. */
    public static boolean tooLarge(ObjectNode result) {
        try {
            return MAPPER.writeValueAsString(result).getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("a tool result that is not JSON", e);
        }
    }

    private boolean put(Call call, Object input, JsonNode content, JsonNode structuredContent, String html) {
        ObjectNode result = drawable(content, structuredContent);
        if (tooLarge(result)) {
            return false;
        }
        String body;
        try {
            result.set("input", MAPPER.valueToTree(input == null ? Map.of() : input));
            body = MAPPER.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("a tool result that is not JSON", e);
        }
        return Boolean.TRUE.equals(tx.execute(status -> {
            // 도는 턴의 대화를 그 사람이 지웠다 — 지운 뒤에 생긴 결과가 남지 않게 한다.
            if (results.present(call.sessionId(), call.person()) == 0) {
                return false;
            }
            String id = UUID.randomUUID().toString();
            results.saveAndFlush(QuringToolResult.builder().resultId(id).sessionId(call.sessionId())
                    .workflowId(call.workflowId()).callId(call.callId()).userId(call.person())
                    .serverName(call.server()).toolName(call.tool())
                    .createdAt(LocalDateTime.now(Clock.systemUTC()).withNano(0)).build());
            texts.write(TEXT, id, RESULT, body);
            if (html != null) {
                texts.write(TEXT, id, HTML, html);
            }
            return true;
        }));
    }

    /** 그 사람이 시작한 턴의 결과만 — 다른 사람의 것은 없는 것과 같다. */
    public Optional<Kept> find(String sessionId, String workflowId, String callId, String person) {
        return tx.execute(status -> ofCall(workflowId, callId).stream()
                .filter(r -> r.getSessionId().equals(sessionId) && r.getUserId().equals(person)).findFirst()
                .flatMap(r -> Optional.ofNullable(texts.read(TEXT, r.getResultId(), RESULT))
                        .map(body -> kept(r, body, texts.read(TEXT, r.getResultId(), HTML)))));
    }

    /** 미리 보기를 걷는다. */
    public void drop(String workflowId, String callId) {
        tx.executeWithoutResult(status -> ofCall(workflowId, callId).forEach(this::delete));
    }

    /** 그 사람이 대화를 지웠다 — 그 대화에 남긴 그 사람의 결과를 모두 지운다. */
    public void forget(String sessionId, String person) {
        tx.executeWithoutResult(status -> results.findBySessionIdAndUserId(sessionId, person).stream()
                .filter(r -> r.getSessionId().equals(sessionId) && r.getUserId().equals(person)).forEach(this::delete));
    }

    // 대소문자를 가리지 않는 collation(MySQL·MSSQL)에서는 표기만 다른 호출과 사람의 줄도 찾힌다 — 꼭 같은 것만 쓴다.
    private List<QuringToolResult> ofCall(String workflowId, String callId) {
        return results.findByWorkflowIdAndCallIdOrderByCreatedAtDesc(workflowId, callId).stream()
                .filter(r -> r.getWorkflowId().equals(workflowId) && r.getCallId().equals(callId)).toList();
    }

    private void delete(QuringToolResult row) {
        texts.delete(TEXT, row.getResultId());
        results.deleteOne(row.getResultId());
    }

    private static Kept kept(QuringToolResult row, String body, String html) {
        try {
            JsonNode read = MAPPER.readTree(body);
            return new Kept(row.getServerName(), row.getToolName(), read.get("input"), read.get("content"),
                    read.get("structuredContent"), html);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a kept tool result cannot be read", e);
        }
    }

    // 긴 글 저장소는 글만 받는다(base64 도 이진이다) — 그림·소리·이진 자원은 그 자리에 있었다는 것만 남긴다.
    private static JsonNode withoutBinary(JsonNode content) {
        ArrayNode out = MAPPER.createArrayNode();
        if (content == null) {
            return out;
        }
        for (JsonNode block : content) {
            JsonNode copy = block.deepCopy();
            String type = block.path("type").asText();
            if (copy instanceof ObjectNode o && ("image".equals(type) || "audio".equals(type))) {
                o.remove("data");
            }
            if (copy.path("resource") instanceof ObjectNode resource) {
                resource.remove("blob");
            }
            out.add(copy);
        }
        return out;
    }
}
