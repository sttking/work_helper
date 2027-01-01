package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.NullableBooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Conversation session 엔티티 (chat thread 식별 단위).
 *
 * <p>한 사용자의 chat thread 를 추적한다. workflowId 와는 다른 식별자다 — sessionId 는 thread,
 * workflowId 는 turn. sessionId 는 클라이언트가 발급 (UUID 권장),
 * workflowId 는 서버가 발급.</p>
 *
 * <p>HTTP auth session(`JSESSIONID`) 과 단어가 겹치지만 다른 domain 이다.</p>
 */
@Entity
@Table(name = "quvi_session")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Session {

    @Id
    @Column(name = "session_id", nullable = false)
    private String sessionId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "session_start", nullable = false)
    private LocalDateTime sessionStart;

    @Column(name = "session_end")
    private LocalDateTime sessionEnd;

    // session_question 은 더 이상 컬럼이 아니다 — 길이 무제한 사용자 첫 발화는 quvi_text_store
    // (entity_type=SESSION, field_name="sessionQuestion") 에 분할 저장한다. 쓰기는
    // SessionService.getOrCreate, 읽기는 TextStoreService.read/readBatch.

    @Enumerated(EnumType.STRING)
    @Column(name = "session_status", nullable = false)
    private SessionStatus sessionStatus;

    // 숨김의 감사 흔적. sessionEnd 와 겸하지 않는다 — 이미 닫힌 session 을 지우면 close 시각이
    // 삭제 시각을 덮어 "언제 지웠나" 가 사라진다. 갈라 두면 두 컬럼의 조합이 "지우기 전에
    // 닫혀 있었는지" 까지 답한다.
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    // 행위자. 지금은 언제나 userId 와 같지만, 관리자·API key 경유 삭제가 생기면 그 추정이
    // 조용히 틀린다 — 상태값보다 먼저 남아야 하는 정보다.
    @Column(name = "deleted_by")
    private String deletedBy;

    // 이 대화에서 고른 Effort Preset. null = 고른 적 없음 — version 의 기본값으로 돈다. 쓰기는 이 칸만 바꾸는
    // SessionRepository#updateEffortPreset 이다: 행 전체를 쓰면 그 사이 지운 대화의 상태를 덮는다.
    @Column(name = "effort_preset", length = 16)
    private String effortPreset;

    // 이 대화를 연 channel 의 표지(SessionService 의 CHANNEL_*). null = 사람이 chat 에서 연 대화 — 있기만 하면 chat 목록에서 빠진다.
    @Column(name = "channel", length = 30)
    private String channel;

    // 사람 없이 이 대화를 연 Conversation Trigger 의 id. null = 사람이 연 대화. channel 에 싣지 않는다 — 그 칸은 있기만 하면 목록에서
    // 빠지지만, Trigger 가 연 대화는 목록에 서고 표시만 붙는다. 행이 설 때만 적는다.
    @Column(name = "conversation_trigger_id", length = 36, updatable = false)
    private String conversationTriggerId;

    // 이 대화의 작업 계획(text_store)을 마지막으로 쓴 turn 의 workflowId — 질문을 고쳐 걷어낸 turn 의 계획을 가른다.
    // 함정: 엔티티로 쓰지 않는다(insertable·updatable = false) — 쓰기는 SessionRepository#updatePlanTurn 이다. 엔티티가 이 칸을
    // 쓰면 먼저 읽어 둔 사본이 닫기·지우기를 저장하는 순간 그 사이 쓴 turn 을 옛 값으로 덮는다.
    @Column(name = "plan_turn", length = 255, insertable = false, updatable = false)
    private String planTurn;

    // Conversation Trigger 가 연 이 대화의 turn 을 화면이 아직 남기지 않았다는 표시. null 이면 맡아 둔 turn 이 없다.
    // 함정: plan_turn 과 같은 까닭으로 엔티티로 쓰지 않는다 — 쓰기는 ConversationTriggerHeldTurns 의 한 문장들이다.
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "trigger_turn_held", insertable = false, updatable = false)
    private Boolean triggerTurnHeld;

    public void close() {
        this.sessionStatus = SessionStatus.closed;
        this.sessionEnd = LocalDateTime.now();
    }

    /** @param actorUserId 지운 사람. 소유자 본인이 아닐 수 있다(관리자 삭제). */
    public void markDeleted(String actorUserId) {
        this.sessionStatus = SessionStatus.deleted;
        this.deletedAt = LocalDateTime.now();
        this.deletedBy = actorUserId;
    }

    // Conversation Trigger 가 연 session 의 id 는 "trigger-{Trigger id(UUID)}-{시작 epoch ms}" 다. chat 목록이 이 앞머리로
    // 사람이 연 대화와 가르고 Trigger 별로 묶는다 — 바꾸면 이미 쌓인 대화가 사람 대화 목록으로 쏟아진다.
    public static final String TRIGGER_SESSION_PREFIX = "trigger-";
    /** session id 안에서 Trigger id 가 시작하는 자리(1부터) — 쿼리 문자열에 상수로 들어가야 해서 앞머리 길이를 따로 적는다. */
    public static final int TRIGGER_ID_FROM = 9;

    public static String triggerSessionId(String triggerId, long startedAtMillis) {
        return TRIGGER_SESSION_PREFIX + triggerId + "-" + startedAtMillis;
    }

    public boolean isDeleted() {
        return this.sessionStatus == SessionStatus.deleted;
    }
}
