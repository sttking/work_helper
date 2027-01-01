package com.daquv.quvi.service.mcp.server;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 이미 쌓인 {@code AskData} turn 의 기록을 읽는다 — 그 turn 이라는 표지(turn 행의 컬럼)와 끝난 순간의 기록(상태·시각·문구는 turn 행의
 * 컬럼, 열람자별 응답 JSON 은 turn(WORKFLOW) 의 text_store). 새로 쓰지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class AskDataStore {

    // 열람자별 응답 — 운영자용과 일반 사용자용. 가릴 것이 없던 turn 은 운영자용 하나뿐이다.
    static final String FIELD_RESPONSE = "askDataResponse";
    static final String FIELD_RESPONSE_USERS = "askDataResponseUsers";

    private final TextStoreService textStoreService;
    private final StoredValueCipher storedValueCipher;
    private final WorkflowRepository workflowRepository;

    /**
     * 멈추거나 끝난 순간의 기록. {@code timestamp} 는 ISO-8601 UTC. {@code message} 는 응답 없이 끝난 길의 문구 — 실패
     * 사유가 남은 실패면 사람에게 나간 실패 문장(오류 ID 포함), 아니면 합성 문구다. 응답이 있으면 null.
     * {@code userResponse} 는 일반 사용자용 응답이 따로 서야 하는 turn 인가 — 참이면 그것을 읽지 못할 때 운영자용으로
     * 대신하지 않는다. null 은 이 표지가 생기기 전에 쓴 기록이다. {@code errorCode} 는 응답 없이 끝난 실패가 사람의 할 일
     * ({@link WorkflowFailure#USER_ACTION})일 때만 선다.
     */
    public record Record(String state, String timestamp, String message, Boolean userResponse, String errorCode) {
    }

    public boolean isAskDataTurn(String workflowId) {
        return workflowRepository.existsByWorkflowIdAndStartedByAskDataTrue(workflowId);
    }

    /** 호출자 자신의 끝난 AskData 답(응답 JSON) — 남의 것·없는 것·아직 도는 것은 null. */
    public JsonNode finishedAnswerOf(String userId, boolean operator, String workflowId) {
        Workflow turn = workflowRepository.findByWorkflowId(workflowId).orElse(null);
        if (turn == null || userId == null || !userId.equals(turn.getUserId()) || !isAskDataTurn(workflowId)
                || turn.getWorkflowStatus() == WorkflowStatus.active) {
            return null;
        }
        JsonNode json = readResponse(workflowId, operator).json();
        return json != null && json.isObject() ? json : null;
    }

    public Optional<Record> readRecord(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId)
                .filter(w -> w.getAskDataState() != null)
                .map(w -> new Record(w.getAskDataState(), timestampOf(w.getAskDataRecordedAt()), w.getAskDataMessage(),
                        w.getAskDataUserResponse(), w.getAskDataErrorCode()));
    }

    // 기록의 시각은 ISO-8601 UTC 로 오가고, 행에는 다른 시각 컬럼처럼 이 JVM 의 지역 시각으로 둔다.
    public static LocalDateTime recordedAt(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(timestamp), ZoneId.systemDefault());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String timestampOf(LocalDateTime recordedAt) {
        return recordedAt == null ? null : recordedAt.atZone(ZoneId.systemDefault()).toInstant().toString();
    }

    /**
     * 열람자에게 낼 응답. {@code json} 이 null 이면 응답이 없거나 깨진 것이고, {@code unreadable} 이면 응답은 있으나
     * 복호화하지 못한 것이다 — 둘을 같은 빈 값으로 내면 "답이 없다" 로 읽힌다.
     */
    public record Response(JsonNode json, boolean unreadable) {
        static final Response NONE = new Response(null, false);
        static final Response UNREADABLE = new Response(null, true);
    }

    /** 일반 사용자용이 따로 서지 않는 turn 이면 운영자용이 곧 그것이다. */
    public Response readResponse(String workflowId, boolean operator) {
        String stored = operator ? null
                : textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, FIELD_RESPONSE_USERS);
        if (stored == null) {
            // 따로 서야 할 일반 사용자용이 없다(쓰기 실패) — 운영자용으로 대신하면 일반 사용자에게 가릴 값이 나간다.
            if (!operator && readRecord(workflowId).map(r -> Boolean.TRUE.equals(r.userResponse())).orElse(false)) {
                return Response.UNREADABLE;
            }
            stored = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, FIELD_RESPONSE);
        }
        if (stored == null || stored.isBlank()) {
            return Response.NONE;
        }
        String opened = storedValueCipher.open(stored);
        if (opened == null) {
            return Response.UNREADABLE;
        }
        try {
            return new Response(JsonMappers.DEFAULT.readTree(opened), false);
        } catch (Exception e) {
            log.warn("AskData 응답 해석 실패 - workflowId={}, msg={}", workflowId, e.toString());
            return Response.NONE;
        }
    }
}
