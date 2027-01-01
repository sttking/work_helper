package com.daquv.quviagent.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.daquv.quviagent.apps.AppConfirmationUses;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 화면 도구의 물음 하나를 부른 사람의 화면에 맡기는 표 — 이 agent 가 서명한 글자({@code token})가 누구에게(사람·대화·Workflow) 어느
 * 호출(도구·인자)의 어느 물음(quvi-data 의 {@code requestState})을 낸 것인지와 만료를 든다. 아무것도 저장하지 않는다: 물음은 그 글자와
 * 함께 화면에 있고, 답은 그 글자를 다시 실어 온다 — 인스턴스가 여럿이어도 어느 것이 답을 받든 같다.
 *
 * <p>계약: 한 번만 쓰이는 것은 quvi-data 가 정한다 — 받아들인 답이 그 {@code requestState} 를 소진한다(MSF-C8). 여기는 그 답이 물음을
 * 받은 그 사람의, 그 대화의, 그 호출의 것인지만 가른다. 서버가 아니라 quring 이 부르기 전에 묻는 물음({@link #issueOwn})은 소진할 서버가
 * 없어 {@link #spend} 가 한 번만 받는다.
 */
final class ScreenAsks {

    private static final String PURPOSE = "qsa1";
    private static final ObjectMapper CANONICAL = JsonMappers.DEFAULT.copy()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private final SignedPayloads signed;
    private final Clock clock;
    private final Duration ttl;
    private final AppConfirmationUses uses;

    ScreenAsks(SignedPayloads signed, Clock clock, Duration ttl, AppConfirmationUses uses) {
        this.signed = signed;
        this.clock = clock;
        this.ttl = ttl;
        this.uses = uses;
    }

    /**
     * 화면에 건넬 물음.
     *
     * @param id        이 물음의 감사 id — 묻고 답한 줄이 이 id 로 이어진다
     * @param message   서버가 그 사람의 언어로 쓴 물음 그대로. quring 의 물음이면 무엇을 부르는지다
     * @param state     서버의 {@code requestState} — 열어 보지 않고 답과 함께 돌려준다. quring 의 물음이면 그 id 다
     * @param expiresAt epoch 밀리초 — 이 뒤의 답은 받지 않는다
     * @param callId    묻는 호출의 id — 답을 실은 호출이 잇는다
     */
    record Pending(String id, String message, JsonNode requestedSchema, String state, String token, long expiresAt,
                   String callId) {
    }

    /** 답을 실어 온 글자를 연 결과. */
    sealed interface Opened {

        /**
         * @param inputKey null 이면 서버가 아니라 quring 이 부르기 전에 물은 것이다 — 답은 서버에 가지 않는다
         * @param fields   물음의 입력 칸 이름 — 답의 {@code content} 는 이것만 싣는다
         * @param server   quring 의 물음이 가리킨 서버의 digest. 서버의 물음이면 비어 있다
         * @param callId   물은 호출의 id — 답을 이 id 로 보낸다. 이 칸이 생기기 전에 낸 글자면 null
         */
        record Valid(String id, String inputKey, List<String> fields, String server, long expiresAt, String callId)
                implements Opened {

            boolean own() {
                return inputKey == null;
            }
        }

        /** 이 agent 가 낸 글자가 아니거나, 다른 대화·Workflow·도구·인자·물음의 것이다. */
        record Unknown() implements Opened {
        }

        /** 다른 사람에게 낸 물음이다. */
        record NotYours(String id, String callId) implements Opened {
        }

        record Expired(String id, String callId) implements Opened {
        }
    }

    /** @param callId 이 물음을 받은 호출의 id */
    Pending issue(String person, String sessionId, String workflowId, String tool, Map<String, Object> arguments,
                  McpCallResult.InputRequired ask, String callId) {
        return issue("scr-" + UUID.randomUUID(), person, sessionId, workflowId, tool, arguments, ask.elicitation().message(),
                ask.elicitation().requestedSchema(), ask.requestState(), ask.inputKey(), null, callId);
    }

    /** quring 이 {@code server} 를 부르기 전에 묻는다. 답은 부르기 전에 {@link #spend} 로 쓴다. */
    Pending issueOwn(String person, String sessionId, String workflowId, String tool, Map<String, Object> arguments,
                     McpServer server, String message, Map<String, Object> requestedSchema) {
        String id = "scr-" + UUID.randomUUID();
        return issue(id, person, sessionId, workflowId, tool, arguments, message, requestedSchema, id, null,
                identity(server), McpCall.newId());
    }

    private Pending issue(String id, String person, String sessionId, String workflowId, String tool,
                          Map<String, Object> arguments, String message, Map<String, Object> requestedSchema,
                          String state, String inputKey, String server, String callId) {
        long expiresAt = clock.millis() + ttl.toMillis();
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("i", id);
        body.put("u", person);
        body.put("s", sessionId);
        body.put("w", workflowId == null ? "" : workflowId);
        body.put("t", tool);
        body.put("a", digest(arguments));
        body.put("r", digest(state));
        body.put("c", callId);
        if (inputKey != null) {
            body.put("k", inputKey);
        } else {
            body.put("v", server);
        }
        ArrayNode fields = body.putArray("f");
        fieldsOf(requestedSchema).forEach(fields::add);
        body.put("x", expiresAt);
        // 만료는 서명한 본문의 x 로 잰다 — 지난 답을 "모르는 것" 과 가르려면 서명이 맞는 채로 열려야 한다.
        String token = signed.sign(PURPOSE, body, 0);
        return new Pending(id, message, JsonMappers.DEFAULT.valueToTree(requestedSchema), state, token, expiresAt,
                callId);
    }

    /**
     * quring 의 물음에 온 답을 쓴다.
     *
     * @param server 지금 그 도구를 내는 서버
     * @return 이미 쓴 물음이거나, 그 사이 도구를 내는 서버가 바뀌었으면 거짓 — 사람이 허락한 호출이 아니다
     */
    boolean spend(Opened.Valid own, McpServer server) {
        return own.server().equals(identity(server)) && uses.claim(own.id(), Instant.ofEpochMilli(own.expiresAt()));
    }

    // 이름만이 아니라 주소까지 — 뺐다가 다른 주소로 다시 등록한 같은 이름은 사람이 허락한 서버가 아니다.
    private static String identity(McpServer server) {
        return digest(server.name() + "\n" + server.url());
    }

    Opened open(String token, String state, String person, String sessionId, String workflowId, String tool,
                Map<String, Object> arguments) {
        Optional<JsonNode> verified = signed.verify(PURPOSE, token);
        if (verified.isEmpty() || state == null) {
            return new Opened.Unknown();
        }
        JsonNode body = verified.get();
        String id = body.path("i").asText("");
        if (!body.path("s").asText("").equals(sessionId) || !body.path("t").asText("").equals(tool)
                || !body.path("w").asText("").equals(workflowId == null ? "" : workflowId)
                || !body.path("a").asText("").equals(digest(arguments))
                || !body.path("r").asText("").equals(digest(state))) {
            return new Opened.Unknown();
        }
        String callId = body.path("c").asText(null);
        if (!body.path("u").asText("").equals(person)) {
            return new Opened.NotYours(id, callId);
        }
        if (body.path("x").asLong(0) < clock.millis()) {
            return new Opened.Expired(id, callId);
        }
        List<String> fields = new ArrayList<>();
        body.path("f").forEach(f -> fields.add(f.asText()));
        return new Opened.Valid(id, body.path("k").asText(null), fields, body.path("v").asText(""),
                body.path("x").asLong(), callId);
    }

    private static List<String> fieldsOf(Map<String, Object> schema) {
        List<String> fields = new ArrayList<>();
        if (schema.get("properties") instanceof Map<?, ?> properties) {
            properties.keySet().forEach(name -> fields.add(String.valueOf(name)));
        }
        return fields;
    }

    private static String digest(Object value) {
        try {
            byte[] canonical = value instanceof String text ? text.getBytes(StandardCharsets.UTF_8)
                    : CANONICAL.writeValueAsBytes(value == null ? Map.of() : value);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical), 0, 16);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
