package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 게이트가 판정을 낸 사건 1건.
 *
 * <p><b>PASS 도 남긴다.</b> BLOCK 만 기록하면 "차단된 게 없다"와 "게이트가 안 돌았다"가 같은 0 이
 * 되어 구분할 수 없다 — 결과 0 과 측정 누락을 같은 값으로 합치면 안 된다.</p>
 *
 * <p>SQL 본문을 자기가 들지 않고 {@link QueryGuardSql} 을 가리킨다 — ⛔ 여기에 본문을 따로 저장하면
 * pool 과 <b>같은 SQL 이 두 번</b> 들어간다.</p>
 *
 * <p>이 테이블만 쿼리 실행마다 증가한다(다른 것들은 SQL 단위로 dedup 된다) — 보존 기간 대상.
 * 오래된 행이 낡는 이유는 safe 항목에 시효가 있는 이유와 같다: 안전은 {@code (SQL, 데이터 상태)}
 * 의 함수이고 데이터는 자라므로, 옛 점수·소요시간 쌍은 지금의 작동점 보정 근거가 되지 못한다.</p>
 */
@Entity
@Table(name = "quvi_yaja_verdict")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardVerdict {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_yaja_verdict")
    @SequenceGenerator(name = "seq_quvi_yaja_verdict", sequenceName = "seq_quvi_yaja_verdict", allocationSize = 1)
    private Long id;

    @Column(name = "sql_id", nullable = false)
    private Long sqlId;

    @Column(name = "judged_at", nullable = false)
    private LocalDateTime judgedAt;

    /**
     * PASS / BLOCK / PASS_IMMATURE / PASS_NO_BASELINE ({@code QueryGuardSqlLifecycleService.VERDICT_*}).
     * 인프라 실패로 인한 fail-closed BLOCK 은 여기 남지 않는다 — 기록 경로 자체를 못 타서다.
     */
    @Column(name = "verdict", length = 24, nullable = false)
    private String verdict;

    /** 최근접 이웃 top-1 점수. 이웃이 없으면 null. */
    @Column(name = "top_score")
    private Double topScore;

    /**
     * 판정 당시 실효 임계(DbSource 오버라이드 반영 후). 사후 재현이 불가하므로 함께 박는다 —
     * 임계는 운영 중 바뀌는 tunable 이라 지금 값으로 과거 판정을 설명할 수 없다.
     */
    @Column(name = "applied_threshold")
    private Double appliedThreshold;

    /** 판정을 낸 유사도 모델. 모델 교체 시 점수 스케일이 달라지므로 옛 판정과 섞이지 않게 하는 단서. */
    @Column(name = "model_version", length = 64)
    private String modelVersion;

    /** 사건 대응 진입점 — SQL 단위로 dedup 된 {@link QueryGuardSql} 은 "누가 언제"를 모른다. */
    @Column(name = "user_id", length = 100)
    private String userId;

    @Column(name = "workflow_id", length = 255)
    private String workflowId;

    /** 판정 사유 문자열(JSON 배열). fail-closed 사유도 여기 담긴다. */
    @Column(name = "rationale_json", length = 4000)
    private String rationaleJson;
}
