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

import java.time.LocalDateTime;

/** Issue 가 가리키는 대상 하나. 복사가 아니라 가리킴이라 대상이 사라져도 이 줄은 남는다. */
@Entity
@Table(name = "quvi_issue_link")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IssueLink {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_issue_link")
    @SequenceGenerator(name = "seq_quvi_issue_link", sequenceName = "seq_quvi_issue_link", allocationSize = 1)
    @Column(name = "issue_link_id", nullable = false)
    private Long issueLinkId;

    @Column(name = "issue_id", nullable = false)
    private Long issueId;

    @Enumerated(EnumType.STRING)
    @Column(name = "link_type_cd", nullable = false, length = 20)
    private IssueLinkType type;

    @Column(name = "ref_id", nullable = false, length = 200)
    private String refId;

    @Column(name = "label", length = 300)
    private String label;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    public IssueLink(Long issueId, IssueLinkType type, String refId, String label) {
        this.issueId = issueId;
        this.type = type;
        this.refId = refId;
        this.label = label;
        this.createdAt = LocalDateTime.now();
    }
}
