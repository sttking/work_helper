package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardExecution;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardExecutionRepository extends JpaRepository<QueryGuardExecution, Long> {

    List<QueryGuardExecution> findBySqlIdOrderByObservedAtDesc(Long sqlId, Pageable pageable);

    /**
     * 목록 화면의 검증 시각 열 — sqlId 별 <b>안전</b> 라벨이 난 최신 NIGHTLY 관측만. 같은 시각 관측이 둘이면 둘 다
     * 오므로 호출측이 sqlId 별 첫 행(id 큰 쪽)을 취한다. 라벨 술어와 {@code thresholdMs} 는
     * {@code QueryGuardSqlRepository#countStaleSafe} 와 같다 — 갈리면 "N건 시효 초과" 배너와 행 배지가 다른 말을 한다.
     */
    // ⛔ IN 으로 전 이력을 받아 앱에서 접지 말 것 — 한 페이지가 보존 기간의 관측 전량을 읽는다.
    // 벤더별 window function 차이를 안 타도록 상관 MAX 로 쓴다(idx_yaja_execution_sql 이 받는다).
    @Query("""
            SELECT e FROM QueryGuardExecution e
             WHERE e.sqlId IN :sqlIds
               AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
               AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
               AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs)
               AND e.observedAt = (SELECT MAX(x.observedAt) FROM QueryGuardExecution x
                                    WHERE x.sqlId = e.sqlId
                                      AND x.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                                      AND (x.capped = FALSE OR (x.capped IS NULL AND (x.timedOut IS NULL OR x.timedOut = FALSE)))
                                      AND (x.executionTimeMs IS NULL OR x.executionTimeMs < :thresholdMs))
             ORDER BY e.id DESC
            """)
    List<QueryGuardExecution> findLatestSafeNightlyBySqlIdIn(
            @Param("sqlIds") List<Long> sqlIds, @Param("thresholdMs") long thresholdMs);

    /**
     * sqlId 별 출처·라벨 무관 최신 관측 — 목록 화면의 "최근 실측" 열과 safe pool 적재가 쓴다. 이력 전체를
     * 올려 첫 행만 쓰지 않도록 DB 에서 거른다(반복 실행되는 SQL 은 보존 기간 동안 관측이 실행마다 쌓인다). 같은 시각 관측이
     * 둘이면 둘 다 온다 — id 내림차순이라 호출자가 첫 행을 고르면 늘 같은 하나다.
     */
    @Query("""
            SELECT e FROM QueryGuardExecution e
             WHERE e.sqlId IN :sqlIds
               AND e.observedAt = (SELECT MAX(x.observedAt) FROM QueryGuardExecution x WHERE x.sqlId = e.sqlId)
             ORDER BY e.id DESC
            """)
    List<QueryGuardExecution> findLatestBySqlIdIn(@Param("sqlIds") List<Long> sqlIds);

    /**
     * Bench "테스트 대상 고르기" picker — 출처 무관 최신 실측을 배치로 끌어와 서비스가 sqlId 별 최신
     * 1건만 취한다(safe 는 야간 재검증, candidate 는 라이브 등 소스가 섞여 있어도 가장 최근 관측 하나).
     */
    @Query("""
            SELECT e FROM QueryGuardExecution e
             WHERE e.sqlId IN :sqlIds
             ORDER BY e.observedAt DESC
            """)
    List<QueryGuardExecution> findBySqlIdInOrderByObservedAtDesc(@Param("sqlIds") List<Long> sqlIds);

    /**
     * 보존 기간이 지나 지워도 되는 관측의 id — 단 <b>각 (SQL, 출처) 조합의 최신 1건은 남긴다.</b>
     *
     * <p>왜 최신을 남기나: safe pool 의 안전에는 시효가 있어 각 항목은 마지막 안전 검증 시점을
     * 가져야 하는데, 그 시점은 컬럼이 아니라
     * 이 관측들의 {@code MAX(observedAt)} 으로 파생된다. 보존 기간만 보고 지우면 <b>다음 검증이 오기 전에 직전
     * 검증 기록이 사라지는</b> 구간이 생긴다 — 야간 예산이 pool 보다 작으면(기본 100건/DbSource/밤,
     * 보존 30일) 큰 pool 은 재검증 차례가 오기 전에 컷오프를 넘기므로 이게 예외가 아니라 정상 상태가
     * 된다. 그러면 실제로 검증된 항목이 "미검증"으로 보여 재검증 순서가 뒤틀리고, 강등 이력
     * ({@code quvi_yaja_state_change.execution_id})이 사라진 행을 가리키게 된다.</p>
     *
     * <p>그래서 규칙은 <b>"검증받고 나서 지운다"</b> — 더 새로운 관측이 생긴 뒤에야 옛 관측이
     * 지워진다. SQL 하나당 출처별 1건은 영구적으로 남으므로 증가량은 pool 크기에 비례해 유계다.</p>
     */
    // ⛔ 이 조건을 bulk DELETE 의 WHERE 로 옮기지 말 것 — 지우는 테이블을 같은 문장의 서브쿼리가 다시 읽으면
    // MySQL 이 거부한다(ERROR 1093). id 를 먼저 읽고 호출측이 id 로 나눠 지운다. 한 번에 읽는 수는 Pageable 이 자른다 —
    // 지워도 "최신 1건"은 그대로라 다음 조각은 늘 첫 쪽을 다시 읽으면 된다.
    @Query("""
            SELECT e.id FROM QueryGuardExecution e
             WHERE e.observedAt < :before
               AND e.observedAt < (SELECT MAX(x.observedAt) FROM QueryGuardExecution x
                                    WHERE x.sqlId = e.sqlId AND x.source = e.source)
             ORDER BY e.id
            """)
    List<Long> findIdsOlderThanKeepingLatest(@Param("before") LocalDateTime before, Pageable pageable);

    @Query("select e.id from QueryGuardExecution e where e.sqlId in :sqlIds")
    List<Long> findIdsBySqlIdIn(@Param("sqlIds") List<Long> sqlIds);
}
