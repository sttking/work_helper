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

/**
 * 한 사람의 구독 하나 — 그 사람에게 실리는 이름(별칭)과 잡아 둔 revision. {@code heldRevision} 이 null 이면 업데이트를 따라가 최신이
 * 실린다.
 */
@Entity
@Table(name = "quring_market_pick")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MarketPick extends InsertedRow<Long> {

    @Id
    @Column(name = "pick_id", nullable = false)
    private Long pickId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 16, nullable = false)
    private MarketKind kind;

    @Column(name = "alias_nm", length = 200, nullable = false)
    private String alias;

    // 한 사람의 한 탭 안에서 하나 — 유일 키가 같은 별칭의 두 구독을 가른다.
    @Column(name = "alias_key", length = 200, nullable = false)
    private String aliasKey;

    @Column(name = "held_revision_no")
    private Integer heldRevision;

    @Column(name = "picked_at", nullable = false)
    private LocalDateTime pickedAt;

    @Override
    public Long getId() {
        return pickId;
    }

    @Builder
    MarketPick(Long pickId, Long itemId, String userId, MarketKind kind, String alias, String aliasKey,
               Integer heldRevision, LocalDateTime pickedAt) {
        this.pickId = pickId;
        this.itemId = itemId;
        this.userId = userId;
        this.kind = kind;
        this.alias = alias;
        this.aliasKey = aliasKey;
        this.heldRevision = heldRevision;
        this.pickedAt = pickedAt;
    }

    boolean follows() {
        return heldRevision == null;
    }

    int carried(int latest) {
        return heldRevision == null ? latest : heldRevision;
    }

    /** @param revision null 이면 업데이트를 따라간다 */
    void hold(Integer revision) {
        this.heldRevision = revision;
    }
}
