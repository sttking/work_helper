package com.daquv.quviagent.market;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 누군가 유지 담당에게 낸 수정 제안 하나 — 그 사람이 본 revision 위의 내용 전체. 결정된 뒤에도 남는다. */
@Entity
@Table(name = "quring_market_proposal")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MarketProposal extends InsertedRow<Long> {

    /** {@code UNREAD} 는 더 새 버전이 저장한, 이 버전이 모르는 값이다 — 열린 제안으로 치지 않는다. */
    enum State { OPEN, TAKEN, DECLINED, WITHDRAWN, UNREAD }

    @Id
    @Column(name = "proposal_id", nullable = false)
    private Long proposalId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "proposal_no", nullable = false)
    private Integer number;

    @Column(name = "author", length = 100, nullable = false)
    private String author;

    @Column(name = "base_revision_no", nullable = false)
    private Integer baseRevision;

    @Column(name = "note", length = 500)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", length = 16, nullable = false)
    private State state;

    @Column(name = "bundle_hash", length = 64)
    private String bundleHash;

    @Column(name = "display_nm", length = 255)
    private String title;

    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "decided_by", length = 100)
    private String decidedBy;

    @Column(name = "taken_revision_no")
    private Integer takenRevision;

    @Override
    public Long getId() {
        return proposalId;
    }

    @Builder
    MarketProposal(Long proposalId, Long itemId, Integer number, String author, Integer baseRevision, String note,
                   String bundleHash, String title, String description, LocalDateTime createdAt) {
        this.proposalId = proposalId;
        this.itemId = itemId;
        this.number = number;
        this.author = author;
        this.baseRevision = baseRevision;
        this.note = note;
        this.state = State.OPEN;
        this.bundleHash = bundleHash;
        this.title = title;
        this.description = description;
        this.createdAt = createdAt;
    }

    void decide(State to, String by, Integer revision, LocalDateTime at) {
        this.state = to;
        this.decidedBy = by;
        this.decidedAt = at;
        this.takenRevision = revision;
    }
}
