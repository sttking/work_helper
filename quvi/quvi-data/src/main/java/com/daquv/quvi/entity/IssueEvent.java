package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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

import java.time.LocalDateTime;

/** Issue 타임라인 한 줄 — 쌓기만 한다. 댓글 본문은 text store(ISSUE_EVENT, body) 에 산다. */
@Entity
@Table(name = "quvi_issue_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IssueEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_issue_event")
    @SequenceGenerator(name = "seq_quvi_issue_event", sequenceName = "seq_quvi_issue_event", allocationSize = 1)
    @Column(name = "issue_event_id", nullable = false)
    private Long issueEventId;

    @Column(name = "issue_id", nullable = false)
    private Long issueId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_cd", nullable = false, length = 30)
    private IssueEventType type;

    @Column(name = "actor_id", nullable = false, length = 100)
    private String actorId;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "via_agent", nullable = false)
    private Boolean viaAgent;

    @Column(name = "detail", length = 500)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    public IssueEvent(Long issueId, IssueEventType type, String actorId, boolean viaAgent, String detail,
                      LocalDateTime createdAt) {
        this.issueId = issueId;
        this.type = type;
        this.actorId = actorId;
        this.viaAgent = viaAgent;
        this.detail = detail;
        this.createdAt = createdAt == null ? LocalDateTime.now() : createdAt;
    }
}
