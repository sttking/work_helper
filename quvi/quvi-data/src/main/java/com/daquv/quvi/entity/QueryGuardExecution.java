package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * "이 SQL 이 돌았고 N ms 걸렸다"는 <b>사실</b> 1건 — 라이브·야간 관측을 모두 담는다.
 *
 * <p><b>안전 라벨을 저장하지 않는다</b>: 저장하는 것은 실행시간이고, "지금 안전한가"는 조회 시점의
 * DbSource 임계값에 대해 파생한다. 임계를 조이면 과거 관측이 즉시 재분류된다.</p>
 *
 * <p>⚠️ <b>timeout 도 사실이므로 기록한다</b>({@link #timedOut}). 통과한 것만 남기면 "왜 강등됐나"의
 * 측정 근거가 없어진다.</p>
 */
@Entity
@Table(name = "quvi_yaja_execution")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_yaja_execution")
    @SequenceGenerator(name = "seq_quvi_yaja_execution", sequenceName = "seq_quvi_yaja_execution", allocationSize = 1)
    private Long id;

    @Column(name = "sql_id", nullable = false)
    private Long sqlId;

    @Column(name = "observed_at", nullable = false)
    private LocalDateTime observedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", length = 16, nullable = false)
    private QueryGuardExecutionSource source;

    /** 실측 소요(ms). timeout 이면 캡 한계값이 박힌다 — 0 이나 null 이 아니라 정직하게 캡 값. */
    @Column(name = "execution_time_ms")
    private Long executionTimeMs;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "timed_out")
    private Boolean timedOut;

    /**
     * {@link #executionTimeMs} 가 끝난 시간이 아니라 캡에 막힌 하한인가(끊겼거나 캡 값으로 적혔다).
     * null 은 이 사실을 남기기 전의 관측이다 — 끊겼는지 모르므로 저장된 {@link #timedOut} 을 지킨다.
     */
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "capped")
    private Boolean capped;
}
