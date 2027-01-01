package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * {@link QueryGuardSql} 의 상태가 바뀐 사건 1건 — <b>강등 이력이 남는 자리</b>.
 *
 * <p>"재검증에서 안전 라벨을 잃은 항목은 safe pool 에서 강등된다"가 정해진 귀결이고, 그 명제가
 * 검증 가능하려면 강등이 일어났다는 기록이 있어야 한다. ⛔ 강등을 <b>행 삭제</b>로 처리하지 말 것 —
 * 근거가 통째로 사라지고 검증 이력까지 FK 로 끌려간다.</p>
 *
 * <p>{@link #executionId} 는 그 전이를 촉발한 실측을 가리킨다 — "무엇을 재고 강등했나"가 이어진다.
 * 직접 등록처럼 실측이 없는 전이에서는 null.</p>
 */
@Entity
@Table(name = "quvi_yaja_state_change")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardStateChange {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_yaja_state_change")
    @SequenceGenerator(name = "seq_quvi_yaja_state_change", sequenceName = "seq_quvi_yaja_state_change",
                       allocationSize = 1)
    private Long id;

    @Column(name = "sql_id", nullable = false)
    private Long sqlId;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    /** 최초 편입이면 null. */
    @Enumerated(EnumType.STRING)
    @Column(name = "from_state", length = 16)
    private QueryGuardSqlState fromState;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_state", length = 16, nullable = false)
    private QueryGuardSqlState toState;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 24, nullable = false)
    private QueryGuardStateChangeReason reason;

    /** 전이를 촉발한 실측(있으면). 강등이면 timeout 난 그 실행. */
    @Column(name = "execution_id")
    private Long executionId;

    @Column(name = "note", length = 1000)
    private String note;
}
