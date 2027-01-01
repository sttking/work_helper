package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedtime.DatabaseClock;
import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JavaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Session 의 참가자 한 줄 — 사람이거나 에이전트. 나간 참가자는 {@code leftAt} 이 있다. 시각은 UTC 벽시계다({@code markedAt} 만 DB
 * 시각이다).
 */
@Entity
@Table(name = "quring_session_member")
@IdClass(QuringSessionMemberId.class)
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSessionMember {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Id
    @Column(name = "member_id", length = 255, nullable = false)
    private String memberId;

    @Column(name = "kind", length = 16, nullable = false)
    @StoredCodes(value = {"person", "agent"},
            unread = "사람으로 세지 않아 읽을 수 없다")
    private String kind;

    @Column(name = "agent_name", length = 64)
    private String agentName;

    @Column(name = "display_name", length = 255)
    private String displayName;

    @Column(name = "joined_at", nullable = false)
    private LocalDateTime joinedAt;

    @Column(name = "left_at")
    private LocalDateTime leftAt;

    // 아래 셋은 조건부 UPDATE 로만 쓴다 — 읽음이 뒤로 가지 않게, marked_at 은 DB 시각이게.
    @Column(name = "read_at", insertable = false, updatable = false)
    private LocalDateTime readAt;

    @Column(name = "pinned_at", insertable = false, updatable = false)
    private LocalDateTime pinnedAt;

    @Column(name = "marked_at", insertable = false, updatable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime markedAt;

    @Column(name = "group_id", length = 255, insertable = false, updatable = false)
    private String groupId;

    // 방에서의 자리(그 방의 workflow_seq) — 들어올 때의 마지막 말. AI 대화는 null.
    @Column(name = "joined_seq")
    private Integer joinedSeq;

    // 읽은 마지막 말 · 목록에서 지울 때의 마지막 말. 조건부 UPDATE 로만 쓴다.
    @Column(name = "read_seq", insertable = false, updatable = false)
    private Integer readSeq;

    @Column(name = "hidden_seq", insertable = false, updatable = false)
    private Integer hiddenSeq;

    // 공지방에 쓸 사람으로 정해진 때. 읽기만 하는 사람과 다른 방은 null.
    @Column(name = "writer_at")
    private LocalDateTime writerAt;

    @Builder
    QuringSessionMember(String sessionId, String memberId, String kind, String agentName,
                          String displayName, LocalDateTime joinedAt) {
        this.sessionId = sessionId;
        this.memberId = memberId;
        this.kind = kind;
        this.agentName = agentName;
        this.displayName = displayName;
        this.joinedAt = joinedAt;
    }
}
