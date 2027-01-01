package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 한 DB connection 의 Query Guard 설정 오버라이드 — {@code quvi_db_connections} 의 1:1 확장.
 *
 * <p><b>왜 별도 테이블인가</b>: Query Guard 를 쓰지 않는 고객이 훨씬 많은데, 이 설정들이 모든 고객이
 * 갖는 핵심 DbSource 테이블의 컬럼 절반을 차지하고 있었다. Query Guard 설정을 하나 늘릴 때마다 핵심 테이블에
 * ALTER 가 들어가고, 쓰지도 않는 고객의 DBA 가 그 changeset 을 검토해야 했다. Query Guard 는 이미 자기
 * 테이블 집합을 따로 갖고 있으므로 DbSource 별 설정도 그쪽에 있는 것이 맞다.</p>
 *
 * <p><b>전 필드 nullable</b> — null 은 "미설정"이고 {@code QueryGuardSettingsResolver} 가 application.yml
 * 글로벌 기본값으로 fallback 한다. 행 자체가 없는 것과 전 필드 null 인 행은 동작이 같다.</p>
 *
 * <p>DbSource 는 파기되지 않고 비활성화만 되므로 이 행을 정리하는 경로도 없다 — DbSource 가 되살아나면
 * 그때 설정도 그대로 돌아와야 한다. DB FK 는 NO ACTION 이며 FK 금지 배포(은행)에서는 아예
 * 생성되지 않는다({@code context="with-fk"}).</p>
 */
@Entity
@Table(name = "quvi_yaja_connection_setting")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardConnectionSetting {

    /** 1:1 확장이라 DbSource id 가 곧 PK — 별도 시퀀스를 두지 않는다. */
    @Id
    @Column(name = "db_connection_id", nullable = false)
    private Long dbConnectionId;

    /** 야간 cycle 참여 여부. 미설정이면 "제외"가 기본(명시적으로 켜야 참여). */
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "enabled")
    private Boolean enabled;

    /** 실측 실행 하드 캡(ms). 안전 라벨 파생의 기준값이기도 하다. */
    @Column(name = "execute_timeout_ms")
    private Integer executeTimeoutMs;

    /**
     * 게이트 차단 임계 — 최근접 이웃 top-1 점수가 이 값 미만이면 BLOCK.
     * ⚠️ 유사도 모델 version 에 묶인 값이라, 모델 교체 시 DbSource 마다 recalibrate 해야 한다.
     */
    @Column(name = "similarity_block_threshold")
    private Double similarityBlockThreshold;

    /**
     * 차단 시작 최소 건수 — 안전 SQL 이 이보다 적으면 BLOCK 하지 않고 전부 PASS. 판정 근거가 아직 없는 것은
     * 게이트가 <b>망가진</b> 것이 아니라 정상 상태이므로 fail-closed 로 귀결하지 않는다.
     */
    @Column(name = "min_safe_pool_size")
    private Integer minSafePoolSize;

    /**
     * BLOCK 시 tool 응답에 실을 최근접 안전 대안 개수 — 차단 응답은 거부 사실만이 아니라 판정 근거와
     * 이 DbSource 에서 통과하는 가장 가까운 안전 형태를 담아야 한다. 판정이 아니라 응답 노브.
     */
    @Column(name = "response_top_k")
    private Integer responseTopK;

    /**
     * 실측 담당자 — 이 연결의 프로브·야간 실측이 누구의 권한으로 나가는가.
     *
     * <p><b>화면에서 고르는 값이 아니라 관측이다</b>: safe pool 을 차단 시작 최소 건수 위로 올린
     * 사람이고, 내려갔다 다시 넘으면 그때 넘긴 사람으로 바뀐다. 칸을 만들어 고르게 하면 그 칸은
     * 아무 사실도 안 딛고 서며, 아무도 고르지 않으면 다시 신원 없는 실행으로 돌아간다.
     *
     * <p>여기 사는 다른 값들과 달리 null 이 "미설정 → 기본값" 이 아니다 — 담당자에 기본값은 없고,
     * 비어 있으면 실측이 돌지 않는다.
     */
    @Column(name = "measurement_operator_user_id", length = 100)
    private String measurementOperatorUserId;
}
