package com.daquv.quviagent.askorder;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Ask Order 한 줄 — 단계와 사람은 {@link QuringAskOrderStep}·{@link QuringAskOrderPerson} 에 있다. */
@Entity
@Table(name = "quring_ask_order")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskOrder extends InsertedRow<Long> {

    @Id
    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "order_nm", length = 200, nullable = false)
    private String name;

    @Column(name = "order_desc", length = 1000, nullable = false)
    private String description;

    @Column(name = "universe_id")
    private Long universeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "asker_cd", length = 20, nullable = false)
    private AskerKind askers;

    @Column(name = "asker_group_id")
    private Long askerGroupId;

    // MON,TUE …
    @Column(name = "work_days", length = 40)
    private String workDays;

    @Column(name = "work_from_min")
    private Integer workFrom;

    @Column(name = "work_to_min")
    private Integer workTo;

    @Column(name = "work_zone", length = 64)
    private String workZone;

    @Column(name = "open_limit")
    private Integer openLimit;

    @Column(name = "day_limit")
    private Integer dayLimit;

    @Column(name = "revision_no", nullable = false)
    private long revision;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringAskOrder(Long orderId) {
        this.orderId = orderId;
        this.revision = 1;
    }

    @Override
    public Long getId() {
        return orderId;
    }

    void write(AskOrder.Definition d, String by, LocalDateTime at) {
        name = d.name();
        description = d.description();
        universeId = d.universeId();
        askers = d.everyoneAsks() ? AskerKind.EVERYONE : AskerKind.GROUP;
        askerGroupId = d.askerGroupId();
        AskOrder.WorkHours hours = d.workHours();
        workDays = hours == null ? null : WorkDays.write(hours.days());
        workFrom = hours == null ? null : hours.from();
        workTo = hours == null ? null : hours.to();
        workZone = hours == null ? null : hours.zone();
        openLimit = d.openLimit();
        dayLimit = d.dayLimit();
        updatedBy = by;
        updatedAt = at;
    }

    AskOrder.WorkHours workHours() {
        return workDays == null ? null
                : new AskOrder.WorkHours(WorkDays.read(workDays), workFrom, workTo, workZone);
    }
}
