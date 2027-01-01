package com.daquv.quvi.service.mcp.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;

/**
 * 채팅 확인 카드의 [승인]·[거절] — Orchestrator 의 쓰기(ExecuteSql 의 쓰기, 쓰기 Data Endpoint 의 저장)를 그 대화의 사람이 누른 것만
 * 그 사람으로 돌린다. 카드는 호출을 다시 실어 올 뿐이고 판정은 누를 때 처음부터 다시 한다 — 그 사이 쓰기 설정·울타리가 바뀌었을 수 있다.
 *
 * <p>계약: 누른 사람이 그 대화의 주인이 아니면 아무것도 하지 않는다. 카드에는 따로 정한 수명이 없다 — 승인 전 endpoint 의 수명과
 * 판정이 그것을 막는다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class ChatWriteCardService {

    public static final String KIND_EXECUTE_SQL = "execute_sql";
    public static final String KIND_ENDPOINT_CREATE = "endpoint_create";

    private final SessionRepository sessionRepository;
    private final SettingService settingService;
    private final DbSourceService dbSourceService;
    private final McpDataPlaneService dataPlane;
    private final McpDataEndpointService endpoints;
    private final McpDataEndpointToolService endpointTools;
    private final AgentWriteService writes;

    /**
     * 카드가 실은 호출.
     *
     * @param sql          {@code execute_sql} 의 문장
     * @param pendingSince {@code endpoint_create} 가 물은 승인 전 시각
     */
    public record Card(String sessionId, String kind, String sql, String endpointId, Long pendingSince) {
    }

    /** @return 화면이 카드에 보일 결과 — {@code applied}·{@code message}, 쓰기를 돌렸으면 문장마다 바꾼 행 수 */
    public Map<String, Object> approve(Card card, String userId) {
        requireOwnConversation(card, userId);
        if (KIND_EXECUTE_SQL.equals(kindOf(card))) {
            return executeSql(card, userId);
        }
        endpointTools.requireOpen(userId, McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT);
        Map<String, Object> out = new LinkedHashMap<>(endpoints.approveCreate(userId, card.endpointId(),
                requirePendingSince(card), WriteTrail.VIA_CHAT_CARD));
        out.put("applied", true);
        out.put("message", out.remove("result"));
        return out;
    }

    /** 아무것도 돌리지 않는다. 승인 전 endpoint 는 지운다. */
    public void decline(Card card, String reason, String userId) {
        requireOwnConversation(card, userId);
        if (KIND_EXECUTE_SQL.equals(kindOf(card))) {
            DbSource connection = dbSourceService.defaultDbSourceForTurn(userId).orElse(null);
            writes.declined(userId, connection, card.sql(), reason, WriteTrail.via(WriteTrail.VIA_CHAT_CARD));
            return;
        }
        endpoints.declineCreate(userId, card.endpointId(), requirePendingSince(card), reason,
                WriteTrail.VIA_CHAT_CARD);
    }

    // 데이터 표면의 승인한 쓰기와 같은 길이다 — Tool Policy·질문 목적 관문을 다시 지나고, 처리기가 SX-C6 를 처음부터 다시 판정한다.
    private Map<String, Object> executeSql(Card card, String userId) {
        if (card.sql() == null || card.sql().isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "the card carries no statement");
        }
        McpSession session = new McpSession(UUID.randomUUID().toString(), McpSurface.DATA, userId,
                settingService.universeIdOf(userId), true, System.currentTimeMillis());
        session.markCallScoped();
        JsonNode result = dataPlane.runApprovedWrite(session, userId, Map.of("sql", card.sql()),
                McpPersonReach.CHAT_CARD);
        String raw = result.path("content").path(0).path("text").asText("");
        Map<String, Object> out = new LinkedHashMap<>();
        if (result.path("isError").asBoolean(false)) {
            out.put("applied", false);
            out.put("message", ToolResponse.errorReason(raw) != null ? ToolResponse.errorReason(raw) : raw);
            return out;
        }
        try {
            JsonNode data = JsonMappers.DEFAULT.readTree(raw).path("data");
            out.put("applied", data.path("applied").asBoolean(false));
            out.put("message", data.path("message").asText(""));
            out.put("statements", JsonMappers.DEFAULT.convertValue(data.path("statements"), List.class));
        } catch (Exception e) {
            out.put("applied", false);
            out.put("message", raw);
        }
        return out;
    }

    private void requireOwnConversation(Card card, String userId) {
        if (card == null || card.sessionId() == null || card.sessionId().isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "the card names no conversation");
        }
        Session session = sessionRepository.findBySessionId(card.sessionId())
                .filter(s -> !s.isDeleted()).orElse(null);
        if (session == null || userId == null || !Objects.equals(session.getUserId(), userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "only the person of this conversation can decide on its card");
        }
    }

    private static String kindOf(Card card) {
        String kind = card.kind();
        if (KIND_EXECUTE_SQL.equals(kind)) {
            return kind;
        }
        if (KIND_ENDPOINT_CREATE.equals(kind) && card.endpointId() != null && !card.endpointId().isBlank()) {
            return kind;
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, "unknown card: " + kind);
    }

    private static long requirePendingSince(Card card) {
        if (card.pendingSince() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "the card carries no pending time");
        }
        return card.pendingSince();
    }
}
