package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Issue — Universe 안에서 누가 언제까지 무엇을 고치는지 남긴 작업 한 건. 본문은 text store(ISSUE, body) 에 산다.
 *
 * <p>invariant: 닫혀 있으면 닫힌 사유와 시각이 있고, 열려 있으면 둘 다 없다 — {@link #close}·{@link #reopen} 만 상태를 바꾼다.
 * {@code universeId} 는 만든 때의 Universe 이고 바뀌지 않는다.
 */
@Entity
@Table(name = "quvi_issue")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Issue {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_issue")
    @SequenceGenerator(name = "seq_quvi_issue", sequenceName = "seq_quvi_issue", allocationSize = 1)
    @Column(name = "issue_id", nullable = false)
    private Long issueId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "title", nullable = false, length = 300)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", nullable = false, length = 30)
    private IssueKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", nullable = false, length = 20)
    private IssueState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason_cd", length = 20)
    private IssueCloseReason closeReason;

    @Column(name = "assignee_id", length = 100)
    private String assigneeId;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Builder
    public Issue(Long universeId, String title, IssueKind kind, String assigneeId, LocalDate dueDate, String createdBy,
                 LocalDateTime createdAt) {
        this.universeId = universeId;
        this.title = title;
        this.kind = kind;
        this.assigneeId = assigneeId;
        this.dueDate = dueDate;
        this.createdBy = createdBy;
        this.state = IssueState.OPEN;
        // 시각을 받는 것은 옛 신고를 옮길 때뿐이다 — 신고가 들어온 때가 Issue 가 열린 때다.
        this.createdAt = createdAt == null ? LocalDateTime.now() : createdAt;
        this.updatedAt = this.createdAt;
    }

    public boolean isOpen() {
        return state == IssueState.OPEN;
    }

    public void rename(String title) {
        this.title = title;
        touch();
    }

    public void changeKind(IssueKind kind) {
        this.kind = kind;
        touch();
    }

    public void assign(String assigneeId) {
        this.assigneeId = assigneeId;
        touch();
    }

    public void due(LocalDate dueDate) {
        this.dueDate = dueDate;
        touch();
    }

    public void close(IssueCloseReason reason) {
        close(reason, LocalDateTime.now());
    }

    public void close(IssueCloseReason reason, LocalDateTime at) {
        this.state = IssueState.CLOSED;
        this.closeReason = reason;
        this.closedAt = at;
        this.updatedAt = at;
    }

    public void reopen() {
        this.state = IssueState.OPEN;
        this.closeReason = null;
        this.closedAt = null;
        touch();
    }

    /** 댓글·연결처럼 행의 칸은 그대로인데 Issue 가 움직인 일 — 목록의 "최근 움직인 순" 이 이 시각이다. */
    public void touch() {
        touch(LocalDateTime.now());
    }

    public void touch(LocalDateTime at) {
        this.updatedAt = at;
    }
}
