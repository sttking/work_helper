package com.daquv.quvi.service.mcp.server;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * MCP 표면에서 비밀이 걸린 확인 카드 — 비밀 칸에 사람이 값을 치거나 저장이 비밀을 발급하는 카드를, 부른 client 가 사람에게 여는
 * 링크(URL 방식 elicitation)로 연다. 그 페이지는 콘솔 대화 화면의 같은 카드를 그리고, [적용]은 콘솔 카드의 [적용]과 같은 길로 그
 * 사람으로 실행한다. 값은 사람의 브라우저에서 quvi 로만 가고 client·agent 는 링크와 결과(적용됐는지)만 본다.
 *
 * <p>계약: 링크의 토큰은 client 를 지나므로 공격자가 고칠 수 있는 입력이다 — {@code requestState} 와 다른 용도 키로 서명하고, 연 사람이
 * 토큰의 사람이 아니면 아무것도 보이지 않는다. 카드는 {@code requestState} 의 한 번 쓰기 표식을 함께 쓴다: 페이지의 [적용]·[취소]와
 * client 의 재시도 가운데 먼저 소진한 쪽 하나만 정한다. 비밀은 어디에도 보관하지 않는다 — 페이지가 그 요청 안에서 저장한다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpSecretCard {

    public static final String PAGE_PATH = "/quvi-bot/secret-card";
    // 함정: 페이지(quvibot-secret-card.js)가 이 이름으로 토큰을 읽는다 — 바꾸면 링크가 열리지 않는다.
    static final String CARD_PARAM = "card";
    // 페이지 주소는 요청 줄 하나에 실린다 — nginx 의 기본 요청 줄 한도(8k) 안에 둔다. 넘는 카드는 링크로 열지 않는다.
    static final int MAX_URL_CHARS = 6000;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** 재시도가 읽는 페이지의 결과. */
    enum Outcome { APPLIED, CANCELLED, RUNNING_OR_FAILED, OPEN }

    private final McpSignedEnvelope envelope;
    private final McpOAuthGrantStore uses;
    private final ConfirmCardApplyService confirmCards;
    private final AuditLogService auditLogService;
    private final String baseUrl;
    private final Clock clock;

    @Autowired
    public McpSecretCard(McpOAuthSigningKey signingKey, McpOAuthGrantStore uses, ConfirmCardApplyService confirmCards,
                         AuditLogService auditLogService, PublicBaseUrl publicBaseUrl) {
        this(signingKey, uses, confirmCards, auditLogService, publicBaseUrl, Clock.systemUTC());
    }

    McpSecretCard(McpOAuthSigningKey signingKey, McpOAuthGrantStore uses, ConfirmCardApplyService confirmCards,
                  AuditLogService auditLogService, PublicBaseUrl publicBaseUrl, Clock clock) {
        this.envelope = new McpSignedEnvelope(signingKey, "quvi-mcp-secret-card-v1", McpSignedEnvelope.FULL_TAG);
        this.uses = uses;
        this.confirmCards = confirmCards;
        this.auditLogService = auditLogService;
        this.baseUrl = publicBaseUrl.value();
        this.clock = clock;
    }

    /** 확인 카드 응답이 비밀을 사람에게 받거나 보이는 것인가 — 그 카드는 form 으로 묻지 않는다. */
    static boolean needsSecretCard(JsonNode data) {
        return data.path("confirmRequired").asBoolean(false) && data.path("card").isObject()
                && (nonEmpty(data.path("secretFields")) || nonEmpty(data.path("issues")));
    }

    /**
     * 그 카드를 여는 페이지 주소. 너무 커서 링크에 실리지 않으면 null.
     *
     * @param data 도구가 돌려준 확인 카드 응답 — 그 {@code card} 가 [적용]이 실행할 호출이다
     * @param exp  {@code requestState} 와 같은 만료(epoch ms)
     */
    String link(String use, String userId, JsonNode data, long exp) {
        ObjectNode shown = data.deepCopy();
        // message 는 agent 에게 하는 말이다 — 콘솔 카드도 사람에게 보이지 않는다.
        shown.remove("message");
        ObjectNode body = MAPPER.createObjectNode();
        body.put("j", use);
        body.put("u", userId);
        body.put("x", exp);
        body.set("d", shown);
        // 사람이 읽는 말과 저장된 값을 함께 실어 길다 — 압축하지 않으면 칸이 많은 카드가 링크에 들어가지 않는다.
        String token = envelope.seal(Base64.getUrlEncoder().withoutPadding().encodeToString(
                deflated(McpToolSupport.serialize(MAPPER, body))));
        String url = baseUrl + PAGE_PATH + "?" + CARD_PARAM + "=" + token;
        return url.length() > MAX_URL_CHARS ? null : url;
    }

    /** 재시도가 보는 페이지의 결과 — 소진만 되고 결과 표식이 없으면 [적용]이 아직 돌거나 서버에서 실패했다. */
    Outcome outcome(String use) {
        if (uses.requestStateMarked(use, McpOAuthGrantStore.MARK_APPLIED)) {
            return Outcome.APPLIED;
        }
        if (uses.requestStateMarked(use, McpOAuthGrantStore.MARK_CANCELLED)) {
            return Outcome.CANCELLED;
        }
        return uses.requestStateClaimed(use) ? Outcome.RUNNING_OR_FAILED : Outcome.OPEN;
    }

    /** 카드를 띄운 쪽에서 닫았다(거절·만료·턴 중지) — 페이지가 나중에 쓰지 못하게 닫는다. 이미 페이지가 소진했으면 false. */
    boolean close(String use, long expMillis) {
        if (!uses.claimRequestState(use, expMillis / 1000, clock.millis() / 1000)) {
            return false;
        }
        uses.markRequestState(use, McpOAuthGrantStore.MARK_CLOSED, expMillis / 1000, clock.millis() / 1000);
        return true;
    }

    // ── 페이지 ──────────────────────────────────────────────────────────────

    /**
     * 페이지가 그릴 카드 — 콘솔 대화 화면이 그리는 확인 카드 응답 그대로다. {@code answered} 면 이미 정해져 누를 데가 없다. 페이지에서
     * 정하기 전에 닫힌 카드는 그리지 않고 닫혔다고 거절한다.
     */
    public Map<String, Object> view(String token, String userId) {
        ObjectNode body = open(token, userId);
        if (uses.requestStateMarked(body.path("j").asText(), McpOAuthGrantStore.MARK_CLOSED)) {
            throw closed();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("card", MAPPER.convertValue(body.path("d"), new TypeReference<Map<String, Object>>() {}));
        out.put("expiresAt", body.path("x").asLong());
        out.put("answered", uses.requestStateClaimed(body.path("j").asText()));
        return out;
    }

    /**
     * 이 링크의 [적용]이 읽힌 카드인가 — 읽힌 카드의 누름은 거절돼도 {@link #apply} 가 그 카드의 tool 줄로 남긴다. 읽히지 않는
     * 링크(서명이 맞지 않거나 비었다)는 실은 호출을 알 수 없으므로 부른 쪽의 공통 입구가 막힌 시도로 남겨야 한다.
     */
    public boolean readable(String token) {
        return decoded(token).isPresent();
    }

    /**
     * 카드의 [적용] — 콘솔 카드의 [적용]과 같은 길로 이 사람으로 실행한다. 응답은 누른 사람의 브라우저에만 가므로 발급한 비밀도
     * 여기에만 싣는다.
     *
     * @param secrets 사람이 카드의 비밀 칸에 친 값(칸 이름 → 값). 어디에도 남기지 않는다
     */
    public ConfirmCardApplied apply(String token, Map<String, String> secrets, String userId) {
        ObjectNode body = decoded(token).orElseThrow(McpSecretCard::invalid);
        JsonNode card = body.path("d").path("card");
        String tool = card.path("tool").asText();
        Long versionId = card.path("versionId").isNumber() ? card.path("versionId").asLong() : null;
        Map<String, Object> arguments = MAPPER.convertValue(card.path("arguments"),
                new TypeReference<Map<String, Object>>() {});
        String use = body.path("j").asText();
        long exp = body.path("x").asLong();
        try {
            requireOpener(body, userId);
            if (!uses.claimRequestState(use, exp / 1000, clock.millis() / 1000)) {
                throw spent(use);
            }
        } catch (BusinessException e) {
            // 공통 입구는 이 누름을 넘겨받은 것으로 친다 — 도구에 닿기 전의 거절(남의 링크·만료·이미 답한 카드)도 여기서
            // 그 카드의 tool 줄로 남기지 않으면 어디에도 없다. 그 뒤의 거절은 ConfirmCardApplyService 가 남긴다.
            ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, userId, tool, arguments, e.getMessage());
            throw e;
        }
        ConfirmCardApplied applied;
        try {
            applied = confirmCards.apply(versionId, tool, arguments, secrets, userId);
        } catch (BusinessException e) {
            // 거절은 쓰기 전에 난다 — 사람이 고쳐 다시 누를 수 있게 소진을 거둔다. 서버 실패는 어디까지 썼는지 모르므로 둔다.
            if (McpToolSupport.isRefusal(e)) {
                uses.releaseRequestState(use, e);
            }
            throw e;
        }
        uses.markRequestState(use, McpOAuthGrantStore.MARK_APPLIED, exp / 1000, clock.millis() / 1000);
        return applied;
    }

    /** 카드의 [취소] — 아무것도 쓰지 않고, 재시도가 취소로 읽게 적는다. */
    public void cancel(String token, String userId) {
        ObjectNode body = open(token, userId);
        String use = body.path("j").asText();
        long exp = body.path("x").asLong();
        if (!uses.claimRequestState(use, exp / 1000, clock.millis() / 1000)) {
            throw spent(use);
        }
        uses.markRequestState(use, McpOAuthGrantStore.MARK_CANCELLED, exp / 1000, clock.millis() / 1000);
    }

    private ObjectNode open(String token, String userId) {
        ObjectNode body = decoded(token).orElseThrow(McpSecretCard::invalid);
        requireOpener(body, userId);
        return body;
    }

    private static byte[] deflated(String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream to = new DeflaterOutputStream(out)) {
            to.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private Optional<ObjectNode> decoded(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Optional<String> encoded = envelope.open(token.trim());
        if (encoded.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of((ObjectNode) MAPPER.readTree(
                    new InflaterInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(encoded.get())))));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private void requireOpener(ObjectNode body, String userId) {
        // 다른 사람의 링크는 무엇이 걸렸는지도 보이지 않는다 — 만료와 같은 문장으로 거절한다.
        if (userId == null || !userId.equals(body.path("u").asText(null))) {
            log.info("MCP 비밀 카드 — 다른 사람의 링크 (userId={})", userId);
            throw invalid();
        }
        if (body.path("x").asLong(0) < clock.millis()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 카드는 만료됐습니다 — MCP client 에서 같은 요청을 다시 하세요.");
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "이 카드를 열 수 없습니다 — 이 링크를 받은 사람으로 로그인했는지 확인하고, MCP client 에서 같은 요청을 다시 하세요.");
    }

    private BusinessException spent(String use) {
        return uses.requestStateMarked(use, McpOAuthGrantStore.MARK_CLOSED) ? closed()
                : new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 답한 카드입니다 — 다시 하려면 MCP client 에서 요청하세요.");
    }

    private static BusinessException closed() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "대화에서 닫힌 카드입니다 — 저장하지 않았고, 이 화면에서는 저장할 수 없습니다. 다시 하려면 MCP client 에서 요청하세요.");
    }

    private static boolean nonEmpty(JsonNode list) {
        return list.isArray() && !list.isEmpty();
    }
}
