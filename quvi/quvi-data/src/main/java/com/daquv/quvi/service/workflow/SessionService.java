package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Conversation Session 관리 서비스.
 *
 * <p>chat 진입 시 sessionId 로 lookup 또는 신규 생성. 사용자가 다른 사용자의 sessionId 를
 * 가로채는 것을 방지 (session 생성 contract).</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    /** quvi_session 의 session_question 은 컬럼이 아니라 text_store 에 저장. */
    static final String SESSION_QUESTION_FIELD = "sessionQuestion";

    // Session#channel 의 값 — 배포에 저장된 값이라 바꾸지 않는다.
    static final String CHANNEL_MCP = "mcp";
    /** Starter Question 확인 실행이 연 대화 — 사람이 친 문장이 아니라 발화 뽑기 재료로 다시 읽지 않는다. */
    static final String CHANNEL_STARTER_VERIFY = "starter-verify";

    /** Eval 가 멀티턴 케이스마다 여는 session 의 예약 접두어 — 이 접두어의 session 은 chat 목록에 서지 않는다. */
    public static final String EVAL_SESSION_PREFIX = "evalrun-";

    /** Agent Test 시절에 연 session 의 접두어 — 이미 쌓인 session 이 이 접두어라 목록에서 계속 뺀다. 새로 열지는 않는다. */
    public static final String FORMER_EVAL_SESSION_PREFIX = "agttest-";

    /**
     * 목록 쪽 넘김의 위치 — 마지막 행의 (시작 시각, session id). 시작 시각만으로는 같은 시각에 열린 대화가 쪽 경계에서 빠진다.
     * 클라이언트에는 불투명한 문자열이다.
     */
    public record SessionCursor(LocalDateTime start, String sessionId) {

        // 소수 초가 있는 DB 에서는 초 단위로 자른 시각이 같은 초의 앞선 행을 건너뛰게 하므로 있는 만큼 싣는다.
        private static final DateTimeFormatter START_FORMAT = new DateTimeFormatterBuilder()
                .appendPattern("yyyy-MM-dd HH:mm:ss")
                .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
                .toFormatter();
        private static final char SEPARATOR = ',';

        public static SessionCursor of(Session last) {
            return new SessionCursor(last.getSessionStart(), last.getSessionId());
        }

        /** 시각만 있는 옛 커서는 session id 를 빈 문자열로 둔다 — 같은 시각의 행은 이어 읽지 않는 옛 동작 그대로다. */
        public static SessionCursor parse(String text) {
            int sep = text.indexOf(SEPARATOR);
            LocalDateTime start = LocalDateTime.parse(sep < 0 ? text : text.substring(0, sep), START_FORMAT);
            return new SessionCursor(start, sep < 0 ? "" : text.substring(sep + 1));
        }

        public String format() {
            return start.format(START_FORMAT) + SEPARATOR + sessionId;
        }
    }
    private static final Pattern TRIGGER_ID = Pattern.compile("[0-9a-fA-F-]{36}");

    private final SessionRepository sessionRepository;
    private final TextStoreService textStoreService;
    private final SettingService settingService;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * sessionId 로 조회 — 없으면 생성. 신규 생성 시 firstQuestion 이 있으면 session_question 에
     * 기록한다(sidebar 표시용).
     *
     * @throws BusinessException ⛔ sessionId 가 <b>다른 사용자 소유</b>면 던진다 — silent 덮어쓰기를
     *         허용하면 남의 session 을 가로챌 수 있다. sessionId·userId 가 비어도 던진다.
     */
    @Transactional
    public Session getOrCreate(String sessionId, String userId, String firstQuestion) {
        return getOrCreate(sessionId, userId, firstQuestion, false);
    }

    /** @param viaMcp 새로 열면 chat 목록에 세우지 않는다 — MCP client 의 대화다. 이미 있는 session 은 그대로 둔다 */
    @Transactional
    public Session getOrCreate(String sessionId, String userId, String firstQuestion, boolean viaMcp) {
        return getOrCreate(sessionId, userId, firstQuestion, viaMcp, null);
    }

    /** @param conversationTriggerId 새로 열면 그 Conversation Trigger 가 연 대화로 표시한다. null 허용 */
    @Transactional
    public Session getOrCreate(String sessionId, String userId, String firstQuestion, boolean viaMcp,
                               String conversationTriggerId) {
        return open(sessionId, userId, firstQuestion, viaMcp ? CHANNEL_MCP : null, conversationTriggerId);
    }

    /** @param channel 새로 열 때만 싣는다 — 이미 있는 session 의 표지는 그대로 둔다 */
    private Session open(String sessionId, String userId, String firstQuestion, String channel,
                         String conversationTriggerId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "sessionId is required");
        }
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "userId is required");
        }

        Optional<Session> existing = sessionRepository.findBySessionId(sessionId);
        if (existing.isPresent()) {
            Session s = existing.get();
            if (!userId.equals(s.getUserId())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "sessionId is owned by another user");
            }
            requireTakesNewTurn(s, userId);
            return s;
        }

        Session created = Session.builder()
                .sessionId(sessionId)
                .userId(userId)
                .universeId(settingService.universeIdOf(userId))
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .channel(channel)
                .conversationTriggerId(conversationTriggerId != null && !conversationTriggerId.isBlank()
                        ? conversationTriggerId : null)
                .build();
        // save() 는 id 가 정해진 entity 를 merge 한다 — 위 조회 뒤 다른 요청이 같은 sessionId 를 커밋했으면 그 SELECT 가
        // 그 행을 보고 UPDATE 로 주인(userId)까지 덮어, 소유자 검사를 건너뛴다. persist 는 INSERT 만 내므로 기본키가 판정한다.
        // 표지 쓰기 전에 flush 해야 남의 session 에 표지를 얹기 전에 진다.
        try {
            entityManager.persist(created);
            entityManager.flush();
        } catch (ConstraintViolationException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "sessionId was opened by a concurrent request");
        }
        // session_question(첫 발화)은 길이 무제한 — 컬럼이 아니라 text_store 에 분할 저장 (sidebar 표시용).
        String firstQ = firstQuestion != null && !firstQuestion.isBlank() ? firstQuestion : null;
        textStoreService.write(TextStoreEntityType.SESSION, sessionId,
                SESSION_QUESTION_FIELD, firstQ);
        return created;
    }

    /** 이 대화에서 고른 Effort Preset. 고른 적 없거나 대화가 없으면 null. */
    @Transactional(readOnly = true)
    public String effortPresetOf(String sessionId) {
        return sessionId == null ? null
                : sessionRepository.findBySessionId(sessionId).map(Session::getEffortPreset).orElse(null);
    }

    /**
     * 이 대화의 Effort Preset 을 갈아 끼운다. null 이면 지운다 — 다음 turn 부터 version 의 기본값으로 돈다.
     *
     * <p>계약: 대화 행이 먼저 있어야 한다({@link #getOrCreate}) — 없으면 아무것도 남지 않는다.
     */
    @Transactional
    public void setEffortPreset(String sessionId, String preset) {
        sessionRepository.updateEffortPreset(sessionId, preset);
    }

    /**
     * 이미 있는 session 이 새 turn 을 받는지. 주인 판정은 부르는 쪽이 먼저 한다.
     *
     * @throws BusinessException 지운 session 이면 NOT_FOUND, 연 Universe 에 더는 서 있지 않으면 SESSION_UNIVERSE_CHANGED
     */
    public void requireTakesNewTurn(Session s, String userId) {
        // 지운 session 에 새 turn 을 붙이면 목록에서 사라진 thread 가 조용히 살아난다 — 진입을 끊는다.
        if (s.isDeleted()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "session not found");
        }
        requireOpenedUniverse(s, userId);
    }

    /**
     * 되물음의 답으로 대기 turn 을 잇는 진입도 새 turn 과 같은 판정을 받는다. 지운 session 은 보지 않는다.
     *
     * @throws BusinessException 연 Universe 에 더는 서 있지 않으면 SESSION_UNIVERSE_CHANGED
     */
    public void requireOpenedUniverse(Session s, String userId) {
        // 새 turn 은 앞 turn 들을 LLM 맥락으로 싣고 그 입력은 Trace 에 남는다 — 다른 Universe 에서 답한 앞 turn 이
        // 지금 Universe Admin 의 Trace 로 새지 않게, 재배정 뒤에는 옛 session 을 잇지 않는다. 대기 turn 의 재개도 그
        // 맥락을 복원해 이으므로 같다. Universe 도장이 없는 옛 행은 비교할 값이 없어 그대로 잇는다.
        if (s.getUniverseId() != null
                && !s.getUniverseId().equals(settingService.universeIdOf(userId))) {
            // detail 을 싣지 않는다 — 사용자에게 가는 문장이 enum 의 안내 문구여야 한다.
            throw new BusinessException(ExceptionMessage.SESSION_UNIVERSE_CHANGED);
        }
    }

    /** sessionIds 중 chat 목록에 서지 않는 것 — 사람이 chat 화면에서 연 대화가 아니다. 빈 입력이면 빈 집합. */
    @Transactional(readOnly = true)
    public Set<String> unlistedAmong(List<String> sessionIds) {
        return new HashSet<>(InListChunks.query(sessionIds, sessionRepository::findUnlistedIdsAmong));
    }

    /** Trigger 가 연 대화의 묶음 하나 — 그 Trigger 의 대화 수와 가장 최근 대화의 시각. */
    public record TriggerGroup(String triggerId, long count, LocalDateTime lastStartedAt) {
    }

    /** 이 사람의 대화 가운데 Trigger 가 연 것을 Trigger 별로, 최근에 열린 Trigger 부터. */
    @Transactional(readOnly = true)
    public List<TriggerGroup> triggerGroups(String userId) {
        return sessionRepository.countTriggerSessionsByTrigger(userId, SessionStatus.deleted).stream()
                .map(r -> new TriggerGroup((String) r[0], ((Number) r[1]).longValue(), (LocalDateTime) r[2]))
                .sorted(Comparator.comparing(TriggerGroup::lastStartedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    /** 한 Trigger 가 연 이 사람의 대화, 최근 것부터. 모양이 Trigger id(UUID)가 아니면 빈 목록이다 — LIKE 와일드카드를 막는다. */
    @Transactional(readOnly = true)
    public List<Session> triggerSessions(String userId, String triggerId, SessionCursor cursor, Pageable pageable) {
        if (triggerId == null || !TRIGGER_ID.matcher(triggerId).matches()) {
            return List.of();
        }
        String prefix = Session.TRIGGER_SESSION_PREFIX + triggerId + "-%";
        return cursor == null
                ? sessionRepository.findTriggerSessions(userId, SessionStatus.deleted, prefix, pageable)
                : sessionRepository.findTriggerSessionsWithCursor(userId, SessionStatus.deleted, prefix, cursor.start(), cursor.sessionId(), pageable);
    }

    /** sessionIds 중 Conversation Trigger 가 연 것 → 그 Trigger 의 id. 빈 입력이면 빈 맵. */
    @Transactional(readOnly = true)
    public Map<String, String> findTriggerIds(List<String> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new HashMap<>();
        for (List<String> chunk : InListChunks.split(sessionIds)) {
            for (Object[] row : sessionRepository.findConversationTriggerIds(chunk)) {
                out.put((String) row[0], (String) row[1]);
            }
        }
        return out;
    }

    /**
     * sessionId → sessionQuestion (text_store SESSION) 일괄 조회. sidebar 등 목록 표시용.
     * 빈 입력이면 빈 맵.
     */
    @Transactional(readOnly = true)
    public Map<String, String> getSessionQuestions(List<String> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return textStoreService.readBatch(TextStoreEntityType.SESSION, sessionIds, SESSION_QUESTION_FIELD);
    }

    public Optional<Session> findBySessionId(String sessionId) {
        return sessionRepository.findBySessionId(sessionId);
    }

    /**
     * sessionId 로 본인 소유 session 을 조회. 없으면 NOT_FOUND(404), 다른 사용자 소유면 NOT_AUTHORIZED(403).
     *
     * <p>chat/{sessionId} 진입 소유권 검증용. System Admin·Universe Admin 예외 없이 순수 userId 일치만 본다 —
     * 이 화면은 역할과 무관하게 본인 session 만 열람 가능.</p>
     */
    @Transactional(readOnly = true)
    public Session getOwnedSession(String sessionId, String userId) {
        Session s = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "session not found"));
        requireOwner(s, userId);
        // 지운 session 은 URL 로 직접 와도 없는 것으로 — 목록에서 사라진 것과 진입이 어긋나지 않게.
        if (s.isDeleted()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "session not found");
        }
        return s;
    }

    /**
     * 사용자 삭제 = 숨김. 행·발화 기록은 남고(append-only) 본인 목록·진입에서만 빠진다.
     * 이미 지운 session 을 다시 지우는 것은 no-op — 목록에서 두 번 누르는 경우가 있다.
     */
    @Transactional
    public void deleteForUser(String sessionId, String userId) {
        Session s = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "session not found"));
        requireOwner(s, userId);
        if (s.isDeleted()) return;
        s.markDeleted(userId);
        sessionRepository.save(s);
    }

    public List<Session> findByUserId(String userId) {
        return sessionRepository.findByUserIdOrderBySessionStartDesc(userId);
    }

    /**
     * Sidebar paging — userId 본인 소유 session 을 (sessionStart, sessionId) desc 로 가져온다. cursor 가 있으면
     * 그 위치 이후, search 가 있으면 sessionQuestion 부분 매칭.
     */
    @Transactional(readOnly = true)
    public List<Session> findForSidebar(String userId, SessionCursor cursor,
                                         String search, Pageable pageable) {
        // MCP 로 연 session 과 Eval 의 session 은 chat 목록에 세우지 않는다 — query 가 거른다(SessionRepository.LISTED_ONLY).
        return sidebarPage(userId, cursor, search, pageable);
    }

    private List<Session> sidebarPage(String userId, SessionCursor cursor, String search, Pageable pageable) {
        boolean hasSearch = search != null && !search.isBlank();
        SessionStatus excluded = SessionStatus.deleted;
        if (cursor != null) {
            return hasSearch
                    ? sessionRepository.findByUserIdForSidebarWithCursorAndSearch(userId, excluded, cursor.start(), cursor.sessionId(), search, pageable)
                    : sessionRepository.findByUserIdForSidebarWithCursor(userId, excluded, cursor.start(), cursor.sessionId(), pageable);
        }
        return hasSearch
                ? sessionRepository.findByUserIdForSidebarWithSearch(userId, excluded, search, pageable)
                : sessionRepository.findByUserIdForSidebar(userId, excluded, pageable);
    }

    @Transactional
    public void close(String sessionId, String userId) {
        Session s = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "session not found"));
        requireOwner(s, userId);
        s.close();
        sessionRepository.save(s);
    }

    private static void requireOwner(Session s, String userId) {
        if (!userId.equals(s.getUserId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "session is owned by another user");
        }
    }
}
