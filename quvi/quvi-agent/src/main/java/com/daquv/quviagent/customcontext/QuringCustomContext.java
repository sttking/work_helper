package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.Ids;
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
 * memory·skill 한 건. 소유와 kind 는 만들 때 정해지고 바뀌지 않는다 — 바뀌면 사람이 만든 것이 배포 전체의 동작으로 올라간다. 본문은
 * text_store 에 있다.
 */
@Entity
@Table(name = "quring_custom_context")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomContext extends InsertedRow<Long> {

    static final String ACTIVE = "ACTIVE";
    static final String DEACTIVE = "DEACTIVE";

    @Id
    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_cd", length = 20, nullable = false)
    private Ownership ownership;

    @Column(name = "owner_key", length = 100, nullable = false)
    private String ownerKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 20, nullable = false)
    private CustomContextKind kind;

    @Column(name = "item_nm", length = 200, nullable = false)
    private String name;

    /** skill 의 적용 조건 — memory 면 null. */
    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "status_cd", length = 20, nullable = false)
    private String status;

    @Column(name = "revision_no", nullable = false)
    private Long revision;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    QuringCustomContext(Ownership ownership, String ownerKey, CustomContextKind kind, String name,
                          String description, boolean on, String by, LocalDateTime at) {
        this.itemId = Ids.newLong();
        this.ownership = ownership;
        this.ownerKey = ownerKey;
        this.kind = kind;
        this.name = name;
        this.description = kind == CustomContextKind.SKILL ? description : null;
        this.status = on ? ACTIVE : DEACTIVE;
        this.revision = 1L;
        this.createdBy = by;
        this.createdAt = at;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    @Override
    public Long getId() {
        return itemId;
    }

    boolean isOn() {
        return ACTIVE.equals(status);
    }

    void edit(String name, String description, String by, LocalDateTime at) {
        this.name = name;
        this.description = kind == CustomContextKind.SKILL ? description : null;
        touched(by, at);
    }

    void turn(boolean on, String by, LocalDateTime at) {
        this.status = on ? ACTIVE : DEACTIVE;
        touched(by, at);
    }

    private void touched(String by, LocalDateTime at) {
        this.revision = revision + 1;
        this.updatedBy = by;
        this.updatedAt = at;
    }
}
