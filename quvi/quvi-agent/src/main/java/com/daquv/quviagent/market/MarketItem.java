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
 * 마켓 항목 하나 — 앱이나 skill. 내용은 revision 에 있고 이 줄은 이름·유지 담당·최신 revision 번호를 든다. 내린 항목은 줄이 남고
 * {@code nameKey} 가 그 항목만의 값으로 바뀌어 이름이 풀린다.
 */
@Entity
@Table(name = "quring_market_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MarketItem extends InsertedRow<Long> {

    @Id
    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 16, nullable = false)
    private MarketKind kind;

    @Column(name = "item_nm", length = 200, nullable = false)
    private String name;

    // 탭 안에서 하나 — 유일 키가 두 사람의 같은 이름 올리기를 가른다.
    @Column(name = "name_key", length = 200, nullable = false)
    private String nameKey;

    @Column(name = "requirements", length = 4000)
    private String requirements;

    @Column(name = "maintainer", length = 100, nullable = false)
    private String maintainer;

    @Column(name = "offered_to", length = 100)
    private String offeredTo;

    @Column(name = "latest_revision_no", nullable = false)
    private Integer latestRevision;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "taken_down_at")
    private LocalDateTime takenDownAt;

    @Column(name = "taken_down_by", length = 100)
    private String takenDownBy;

    @Override
    public Long getId() {
        return itemId;
    }

    @Builder
    MarketItem(Long itemId, MarketKind kind, String name, String nameKey, String requirements, String maintainer,
               Integer latestRevision, String createdBy, LocalDateTime createdAt) {
        this.itemId = itemId;
        this.kind = kind;
        this.name = name;
        this.nameKey = nameKey;
        this.requirements = requirements;
        this.maintainer = maintainer;
        this.latestRevision = latestRevision;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    boolean isUp() {
        return takenDownAt == null;
    }

    void saved(int revision, LocalDateTime at) {
        this.latestRevision = revision;
        this.updatedAt = at;
    }

    void requirements(String text, LocalDateTime at) {
        this.requirements = text;
        this.updatedAt = at;
    }

    void offer(String to, LocalDateTime at) {
        this.offeredTo = to;
        this.updatedAt = at;
    }

    void maintainer(String to, LocalDateTime at) {
        this.maintainer = to;
        this.offeredTo = null;
        this.updatedAt = at;
    }

    // 이름은 풀어 준다 — 같은 이름을 다시 올리면 새 항목이다. 이 값은 이름의 꼴이 될 수 없어 다른 이름과 겹치지 않는다.
    void takenDown(String by, LocalDateTime at) {
        this.takenDownAt = at;
        this.takenDownBy = by;
        this.offeredTo = null;
        this.nameKey = "{down:" + itemId + "}";
        this.updatedAt = at;
    }
}
