package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import org.hibernate.annotations.DynamicUpdate;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Session 한 줄. 시각은 UTC 벽시계다. */
// 턴의 시작·끝(updatedAt)과 말을 받은 쪽(orchestratorSessionId)이 같은 줄을 동시에 쓴다 — 줄 전체를 쓰면 옛 기록 id 로 되돌려, 다시 연 대화가 맥락을 잃는다.
@DynamicUpdate
@Entity
@Table(name = "quring_session")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSession {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "user_id", length = 255)
    private String userId;

    @Column(name = "session_status", length = 32, nullable = false)
    @StoredCodes(value = {"active"},
            unread = "읽지 않는다")
    private String sessionStatus;

    @Column(name = "session_start", nullable = false)
    private LocalDateTime sessionStart;

    @Column(name = "session_end")
    private LocalDateTime sessionEnd;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "deleted_by", length = 255)
    private String deletedBy;

    @Column(name = "title", length = 255)
    private String title;

    @Column(name = "universe_id")
    private Long universeId;

    // 대화가 고른 모델 — 자체 루프는 등록 모델의 id, Claude Code·Codex 는 그 오케스트레이터의 모델 이름. 고르지 않았으면 null.
    @Column(name = "model", length = 255)
    private String model;

    // 대화가 고른 생각 수준(none|low|medium|high) — 고르지 않았으면 null, 모델의 것이다.
    @Column(name = "effort", length = 16)
    private String effort;

    // model·effort 를 고른 때 대화를 돌리던 어댑터. 다른 어댑터의 고름은 쓰지 않는다. null 은 이 칸이 생기기 전의 것으로 자체 루프의 것이다.
    @Column(name = "model_orchestrator", length = 16)
    private String modelOrchestrator;

    @Column(name = "orchestrator_adapter", length = 64, nullable = false)
    @StoredCodes(value = {},
            unread = "그 대화의 다음 턴이 이 버전에서 열리지 않는다 — 이름은 adapter 가 정한다")
    private String orchestratorAdapter;

    @Column(name = "orchestrator_session_id", length = 128, nullable = false)
    private String orchestratorSessionId;

    // 사람 없이 도는 일이 그 사람의 이름으로 연 대화면 그 일 — 목록·확인할 메시지·끝난 턴을 읽는 일이 이 대화를 보지 않는다. 사람이 연 대화는 null.
    @Column(name = "unlisted_for", length = 32)
    private String unlistedFor;

    // 계정 풀이 이 대화에 준 계정의 이름 — 세션 기록이 그 계정의 설정 디렉토리에 있어 재시작 뒤에도 같은 계정에서 열려야 한다. 풀을 안 쓰면 null.
    @Column(name = "credential_account", length = 100)
    private String credentialAccount;

    // 오케스트레이터의 턴이 계정의 한도로 끝난 때와 그때 쓰던 계정 — 사람이 그 뒤에 말하거나 앱이 이어 가기를 보내면 비운다.
    @Column(name = "limit_stopped_at")
    private LocalDateTime limitStoppedAt;

    @Column(name = "limit_stopped_account", length = 100)
    private String limitStoppedAccount;

    // 이 대화를 연 기본 채팅. 사람이 연 대화는 null — 아래 둘도 함께 비어 있다.
    @Column(name = "parent_session_id", length = 255)
    private String parentSessionId;

    @Column(name = "opened_by_workflow_id", length = 64)
    private String openedByWorkflowId;

    @Column(name = "task", length = SubSessionStore.TASK_MAX)
    private String task;

    // 이 대화를 연 기본 채팅이 다 됐다고 목록에서 뺀 때. 턴이나 말이 서거나 사람이 고정하면 비운다. 목록에 서는 대화는 null.
    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    // 사람의 방이면 그 종류(RoomStore.Kind 의 값), AI 대화는 null. 한 번 정하면 바뀌지 않는다.
    @Column(name = "room_kind", length = 16)
    @StoredCodes(value = {"direct", "group", "notice"},
            unread = "목록에 서지 않고 열리지 않는다")
    private String roomKind;

    // 공지방의 참가자가 따라가는 Group. 다른 방과 AI 대화는 null.
    @Column(name = "audience_group_id")
    private Long audienceGroupId;

    // 에이전트가 읽지 않는 방이 된 때. 에이전트가 읽는 방과 AI 대화는 null.
    @Column(name = "agents_closed_at")
    private LocalDateTime agentsClosedAt;

    // 머지 차단을 켠 때. 꺼져 있으면 null. 줄 전체를 저장하는 곳이 옛 값으로 되돌리지 않게 QuringSessionRepository 의 UPDATE 만 쓴다.
    @Column(name = "merge_blocked_at", insertable = false, updatable = false)
    private LocalDateTime mergeBlockedAt;

    // 이 대화를 연 바깥 MCP client 의 id. 이 quring 안에서 연 대화는 null. 한 번 적고 바꾸지 않는다 — QuringSessionRepository 의 UPDATE 만 쓴다.
    @Column(name = "opened_by_client", length = 2048, insertable = false, updatable = false)
    private String openedByClient;

    // 이 대화의 오케스트레이터 세션에 붙을 때마다 오른다 — 낮은 수로 오는 쪽은 밀려난 것이다. QuringSessionRepository 의 UPDATE 만 쓴다.
    @Column(name = "orchestrator_epoch", insertable = false, updatable = false)
    private Long orchestratorEpoch;

    @Builder
    QuringSession(String sessionId, String userId, String sessionStatus,
                    String orchestratorAdapter, String orchestratorSessionId, LocalDateTime now) {
        this.sessionId = sessionId;
        this.userId = userId;
        this.sessionStatus = sessionStatus;
        this.orchestratorAdapter = orchestratorAdapter;
        this.orchestratorSessionId = orchestratorSessionId;
        this.sessionStart = now;
        this.updatedAt = now;
    }
}
