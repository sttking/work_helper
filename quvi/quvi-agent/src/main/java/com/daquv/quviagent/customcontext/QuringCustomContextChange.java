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

/** 조직 memory·skill 의 Approval Request 한 건 — 항목 하나의 변경 하나. 신청할 때의 항목과 바꿀 값은 text_store 에 있다. */
@Entity
@Table(name = "quring_custom_context_change")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomContextChange extends InsertedRow<Long> {

    /** {@code UNREAD} 는 더 새 버전이 저장한, 이 버전이 모르는 값이다 — 이 버전은 그 신청을 정하지 못한다. */
    enum Action { CREATE, EDIT, ON, OFF, DELETE, UNREAD }

    enum State { PENDING, APPROVED, DECLINED, CANCELED, UNREAD }

    @Id
    @Column(name = "change_id", nullable = false)
    private Long changeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_cd", length = 20, nullable = false)
    private Action action;

    /** 등록이면 승인될 때 채워진다. */
    @Column(name = "item_id")
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 20, nullable = false)
    private CustomContextKind kind;

    @Column(name = "item_nm", length = 200, nullable = false)
    private String name;

    /** 신청할 때의 항목 revision — 등록이면 null. */
    @Column(name = "base_revision_no")
    private Long baseRevision;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", length = 20, nullable = false)
    private State state;

    @Column(name = "requested_by", length = 100, nullable = false)
    private String requestedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "decided_by", length = 100)
    private String decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    // 이 칸이 생기기 전의 줄은 비어 있다 — 조직 소유로 읽는다({@link #owner()}).
    @Enumerated(EnumType.STRING)
    @Column(name = "owner_cd", length = 20)
    private Ownership ownership;

    @Column(name = "owner_key", length = 100)
    private String ownerKey;

    @Builder
    QuringCustomContextChange(Action action, Long itemId, CustomContextKind kind, String name, Long baseRevision,
                                String requestedBy, LocalDateTime requestedAt, Ownership ownership, String ownerKey) {
        this.changeId = Ids.newLong();
        this.ownership = ownership == null ? Ownership.ORGANIZATION : ownership;
        this.ownerKey = ownerKey == null ? Ownership.ORGANIZATION_KEY : ownerKey;
        this.action = action;
        this.itemId = itemId;
        this.kind = kind;
        this.name = name;
        this.baseRevision = baseRevision;
        this.state = State.PENDING;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    @Override
    public Long getId() {
        return changeId;
    }

    Ownership owner() {
        return ownership == null ? Ownership.ORGANIZATION : ownership;
    }

    String ownerKeyOrOrganization() {
        return ownerKey == null ? Ownership.ORGANIZATION_KEY : ownerKey;
    }
}
