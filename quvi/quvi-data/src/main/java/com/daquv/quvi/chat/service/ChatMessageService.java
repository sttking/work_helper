package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatMessageDto;
import com.daquv.quvi.chat.dto.ChatMessagePageDto;
import com.daquv.quvi.chat.entity.ChatMessage;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.workflow.SessionService;
import com.daquv.quvi.service.workflow.TurnRetractionService;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 화면에 보인 발화의 영속화·판독. 본문의 <b>모양</b>은 여기서 정하지 않는다 — 화면이 조립한
 * 문자열을 그대로 받아 그대로 돌려준다.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Transactional
public class ChatMessageService {

    public static final String FIELD = "message";

    private final ChatMessageRepository chatMessageRepository;
    private final ChatTextStoreService chatTextStoreService;
    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final WorkflowRepository workflowRepository;
    private final TurnRetractionService turnRetractionService;
    private final ChatVocRepository chatVocRepository;

    public Long save(String userId, String sessionId, ChatMessageRole role, String message) {
        return save(userId, sessionId, role, message, null);
    }

    /**
     * @param turnWorkflowId 이 말이 속한 turn — 그 turn 이 이미 철회됐으면 이 말도 철회된 채로 남는다. null 이면 보지 않는다
     * @throws BusinessException 그 session 이 다른 사용자 것이면 NOT_AUTHORIZED. 사용자 발화는 session 진입과 같이 지운
     *         session 이면 NOT_FOUND, Universe 가 바뀐 session 이면 SESSION_UNIVERSE_CHANGED. 아직 없는 session 은 받는다
     */
    public Long save(String userId, String sessionId, ChatMessageRole role, String message, String turnWorkflowId) {
        Optional<Session> existing = requireOwner(userId, sessionId);
        // 사용자 발화는 session 진입보다 먼저 온다 — 진입이 거절할 turn 의 발화를 여기서 받으면 답 없는 질문으로 대화에 남는다.
        // 답(AGENT)은 이미 받아들인 turn 의 것이라 거르지 않는다.
        if (role == ChatMessageRole.USER) {
            existing.ifPresent(s -> sessionService.requireTakesNewTurn(s, userId));
        }
        Long messageId = record(sessionId, role, message, null);
        // 도는 turn 의 질문을 고치면 그 turn 의 답·합류한 말은 잘라낸 뒤에 닿는다(사람이 멈춘 turn 은 멈춤이 자리 잡은 뒤에야
        // 답을 남긴다) — 자리로 자른 창 밖이라, 그대로 두면 맥락에서 빠진 turn 의 답이 화면에만 남는다.
        if (turnRetractionService.isRetracted(turnWorkflowId)) {
            chatMessageRepository.markRetracted(List.of(messageId), LocalDateTime.now());
        }
        return messageId;
    }

    private Long record(String sessionId, ChatMessageRole role, String message, String opensTurnWorkflowId) {
        ChatMessage saved = chatMessageRepository.save(ChatMessage.builder()
                .sessionId(sessionId)
                .role(role)
                .opensTurnWorkflowId(opensTurnWorkflowId)
                .build());
        chatTextStoreService.insert(
                ChatTextStoreEntityType.MESSAGE, String.valueOf(saved.getMessageId()), FIELD, message);
        return saved.getMessageId();
    }

    /**
     * 최신 turn 이 page 0 이다 — 화면이 받아서 뒤집어 그린다.
     *
     * @throws BusinessException 그 session 이 다른 사용자 것이면 NOT_AUTHORIZED — 운영자도 남의 대화는 여기서 못 읽는다.
     *         지운 session 이면 session 진입과 같이 NOT_FOUND
     */
    @Transactional(readOnly = true)
    public ChatMessagePageDto pageOf(String userId, String sessionId, int page, int size) {
        if (requireOwner(userId, sessionId).filter(Session::isDeleted).isPresent()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "session not found");
        }
        Page<ChatMessage> rows = chatMessageRepository.findBySessionIdOrderByCreatedAtDescMessageIdDesc(
                sessionId, PageBounds.of(Math.max(0, page), Math.max(1, size)));
        return new ChatMessagePageDto(hydrate(rows.getContent()), rows.getTotalElements(), turnElapsedMs(sessionId),
                myVocCounts(userId, sessionId));
    }

    private Map<String, Long> turnElapsedMs(String sessionId) {
        Map<String, Long> out = new HashMap<>();
        for (Object[] row : workflowRepository.findEndedTimesBySessionId(sessionId)) {
            long ms = Duration.between((LocalDateTime) row[1], (LocalDateTime) row[2]).toMillis();
            if (ms >= 0) out.put((String) row[0], ms);
        }
        return out;
    }

    // 읽는 사람 본인이 낸 것만 센다 — 남이 낸 신고가 이 사람 화면에 '남김' 으로 서지 않게.
    private Map<String, Long> myVocCounts(String userId, String sessionId) {
        Map<String, Long> out = new HashMap<>();
        for (String workflowId : chatVocRepository.findWorkflowIdsOfReporterInSession(userId, sessionId)) {
            out.merge(workflowId, 1L, Long::sum);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<ChatMessageDto> allOf(String sessionId) {
        return hydrate(chatMessageRepository.findBySessionIdOrderByCreatedAtAscMessageIdAsc(sessionId));
    }

    // 첫 발화는 session 이 서기 전에 저장된다 — 없는 ID 는 막지 않고, 있는 ID 는 session 진입과 같이 주인만 쓰고 읽는다.
    private Optional<Session> requireOwner(String userId, String sessionId) {
        Optional<Session> existing = sessionRepository.findBySessionId(sessionId);
        existing.filter(s -> userId == null || !userId.equals(s.getUserId()))
                .ifPresent(s -> {
                    throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "session is owned by another user");
                });
        return existing;
    }

    /** 본문은 한 번에 모아 읽는다 — 행마다 읽으면 페이지 하나가 N+1 이 된다. */
    private List<ChatMessageDto> hydrate(List<ChatMessage> rows) {
        List<String> ids = rows.stream().map(m -> String.valueOf(m.getMessageId())).toList();
        Map<String, String> bodies =
                chatTextStoreService.readBatch(ChatTextStoreEntityType.MESSAGE, ids, FIELD);
        // 철회 표시는 거르지 않고 싣는다 — 이유는 ChatMessageDto 에.
        return rows.stream()
                .map(m -> new ChatMessageDto(
                        m.getMessageId(),
                        m.getRole() == null ? null : m.getRole().name(),
                        m.getCreatedAt(),
                        bodies.get(String.valueOf(m.getMessageId())),
                        m.getRetractedAt() == null ? null : m.getRetractedAt().toString()))
                .toList();
    }
}
