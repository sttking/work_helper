package com.daquv.quviagent.market;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 마켓 항목의 revision 하나 — 쓴 뒤 고치지 않는다. 앱은 번들 해시와 그 manifest 의 이름, skill 은 적용 조건이고 skill 본문은 긴 글
 * 표에 있다.
 */
@Entity
@Table(name = "quring_market_revision")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MarketRevision extends InsertedRow<Long> {

    @Id
    @Column(name = "revision_id", nullable = false)
    private Long revisionId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "revision_no", nullable = false)
    private Integer revision;

    @Column(name = "saved_by", length = 100, nullable = false)
    private String savedBy;

    @Column(name = "saved_at", nullable = false)
    private LocalDateTime savedAt;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "bundle_hash", length = 64)
    private String bundleHash;

    @Column(name = "display_nm", length = 255)
    private String title;

    @Column(name = "description", length = 4000)
    private String description;

    /** 받아들인 수정 제안의 번호 — 유지 담당이 직접 저장했으면 null. */
    @Column(name = "proposal_no")
    private Integer proposal;

    @Override
    public Long getId() {
        return revisionId;
    }

    @Builder
    MarketRevision(Long revisionId, Long itemId, Integer revision, String savedBy, LocalDateTime savedAt, String note,
                   String bundleHash, String title, String description, Integer proposal) {
        this.revisionId = revisionId;
        this.itemId = itemId;
        this.revision = revision;
        this.savedBy = savedBy;
        this.savedAt = savedAt;
        this.note = note;
        this.bundleHash = bundleHash;
        this.title = title;
        this.description = description;
        this.proposal = proposal;
    }
}
