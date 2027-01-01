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

/**
 * PR 하나에 대한 검토 판정 한 줄. 쌓기만 한다 — 같은 사람이 다시 판정하면 새 줄이 서고, 그 사람의
 * 판정은 마지막 줄이다.
 *
 * <p>invariant: 승인은 {@code prOpenedAt} 이 그 PR 의 지금 열림({@link LayerVersion#getPrCreatedAt()})과 같은
 * 줄만 센다(초 단위 — {@code SlReviewService}, 열림마다 초가 다르게 연다). PR 을 취소했다 다시 열면 선택 집합이 바뀌므로 앞 열림의 승인이 새 제안을 승인하지 않는다.
 * 변경 요청은 열림을 가리지 않고 그 사람의 마지막 줄인 동안 센다.
 */
@Entity
@Table(name = "quvi_sl_pr_review")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlPrReview {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_sl_pr_review")
    @SequenceGenerator(name = "seq_quvi_sl_pr_review", sequenceName = "seq_quvi_sl_pr_review", allocationSize = 1)
    @Column(name = "sl_pr_review_id", nullable = false)
    private Long slPrReviewId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "pr_opened_at", nullable = false)
    private LocalDateTime prOpenedAt;

    @Column(name = "reviewer_id", nullable = false, length = 100)
    private String reviewerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict_cd", nullable = false, length = 20)
    private SlReviewVerdict verdict;

    @Column(name = "review_comment", length = 1000)
    private String comment;

    @Column(name = "reviewed_at", nullable = false)
    private LocalDateTime reviewedAt;

    @Builder
    public SlPrReview(Long versionId, LocalDateTime prOpenedAt, String reviewerId, SlReviewVerdict verdict,
                      String comment) {
        this.versionId = versionId;
        this.prOpenedAt = prOpenedAt;
        this.reviewerId = reviewerId;
        this.verdict = verdict;
        this.comment = comment;
        this.reviewedAt = LocalDateTime.now();
    }
}
