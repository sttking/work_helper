package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardAddedVia;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

/**
 * Query Guard 가 아는 물리 SQL 의 조회·집계.
 */
@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardSqlRepository extends JpaRepository<QueryGuardSql, Long> {

    /**
     * DbSource 내 물리 SQL 정확-일치 조회. pool 의 보관·비교 단위가 상위 표현이 아니라 실제로 DB 에
     * 실행되는 물리 SQL 이므로 상태와 무관하게 한 행뿐이다.
     */
    Optional<QueryGuardSql> findByDbConnectionIdAndSqlHash(Long dbConnectionId, String sqlHash);

    Page<QueryGuardSql> findByDbConnectionIdInAndState(Collection<Long> dbConnectionIds, QueryGuardSqlState state,
                                                      Pageable pageable);

    /** pool 재동기·최소 건수 판정 — 그 DbSource 의 SAFE 전량. */
    List<QueryGuardSql> findByDbConnectionIdAndState(Long dbConnectionId, QueryGuardSqlState state);

    long countByDbConnectionIdAndState(Long dbConnectionId, QueryGuardSqlState state);

    long countByDbConnectionIdAndStateAndAddedVia(Long dbConnectionId, QueryGuardSqlState state,
                                                 QueryGuardAddedVia addedVia);

    long countByDbConnectionIdAndStateAndStateChangedAtAfter(
            Long dbConnectionId, QueryGuardSqlState state, LocalDateTime after);

    /**
     * 그 상태에 <b>오래</b> 머물러 있는 것의 수. PENDING 진단용 — 대기는 판정과 실행 사이의 몇 초짜리
     * 경유지라 총 대기 건수는 정상 트래픽에서도 순간적으로 오르내린다. 오래 남아 있는 것만이
     * "판정은 났는데 실행 관측이 안 이어졌다"는 신호다.
     */
    long countByDbConnectionIdAndStateAndStateChangedAtBefore(
            Long dbConnectionId, QueryGuardSqlState state, LocalDateTime before);

    /**
     * 검증 유효기간 만료 대상 수 — 안전은 {@code (SQL, 데이터 상태)} 의 함수라 한 번 검증됐다고 영구
     * 자격이 아니고 재검증 대상이 된다. 마지막 <b>안전</b> 야간 실측이 기준 시점보다 오래됐거나
     * 한 번도 없는 것을 센다. 파생값이라 컬럼으로 들지 않고 매번 계산한다(사실/파생 원칙).
     *
     * <p>{@code thresholdMs} 는 그 DB Source 의 <b>지금</b> 임계({@code QueryGuardSqlLifecycleService#executeCapMs})다.
     * 라벨 술어는 {@code QueryGuardSqlLifecycleService#isTimeout} 과 같아야 한다 — 갈리면 화면의 라벨과 시효가
     * 같은 관측에 대해 다른 말을 한다.</p>
     */
    // timeout 으로 끝난 야간 실측은 검증이 아니다 — 그것까지 세면 실측이 timeout 이라 했는데 운영자가 다시 등록한
    // 항목(SAFE 중 근거가 가장 약한 것)이 방금 검증된 것으로 보여 시효에서 빠진다.
    @Query("""
            SELECT COUNT(s) FROM QueryGuardSql s
             WHERE s.dbConnectionId = :dbConnectionId
               AND s.state = com.daquv.quvi.entity.QueryGuardSqlState.SAFE
               AND NOT EXISTS (
                   SELECT 1 FROM QueryGuardExecution e
                    WHERE e.sqlId = s.id
                      AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                      AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                      AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs)
                      AND e.observedAt >= :since)
            """)
    long countStaleSafe(@Param("dbConnectionId") Long dbConnectionId,
                        @Param("since") LocalDateTime since,
                        @Param("thresholdMs") long thresholdMs);

    /**
     * {@link #countStaleSafe} 가 센 것 중 안전 야간 실측이 <b>한 번도 없는</b> 것 — 새로 등록돼 차례가 안 왔거나 야간 실측이
     * timeout 뿐인 행. 라벨 술어와 {@code thresholdMs} 는 {@link #countStaleSafe} 와 같아야 한다 — 갈리면 목록이 "검증 없음"
     * 이라는 행을 개요가 유효기간 초과로 센다.
     */
    @Query("""
            SELECT COUNT(s) FROM QueryGuardSql s
             WHERE s.dbConnectionId = :dbConnectionId
               AND s.state = com.daquv.quvi.entity.QueryGuardSqlState.SAFE
               AND NOT EXISTS (
                   SELECT 1 FROM QueryGuardExecution e
                    WHERE e.sqlId = s.id
                      AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                      AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                      AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs))
            """)
    long countNeverVerifiedSafe(@Param("dbConnectionId") Long dbConnectionId,
                                @Param("thresholdMs") long thresholdMs);

    /**
     * 재검증 표본 — <b>한 번도 야간 실측을 못 받은 것이 먼저</b>, 그다음 오래된 순.
     * ⛔ {@code last_verified_at ASC} 만으로 정렬하지 말 것 — 미검증(null)이 DBMS 기본 NULLS LAST 로
     * 맨 뒤로 밀려, pool 이 예산보다 크면 영영 재검증되지 않는다.
     *
     * <p><b>{@code s.id ASC} 는 장식이 아니라 굶주림 방지다.</b> 미검증 항목은 정렬키가 전부 NULL 이라
     * 하나의 동률 그룹이 되는데, 보조 정렬키가 없으면 그 안의 순서를 DBMS 가 임의로 정하고 실무적으로는
     * 밤마다 같은 순서를 낸다. 그러면 그 그룹이 예산보다 클 때 <b>매일 밤 같은 앞부분만</b> 뽑히고
     * 나머지는 영영 검증되지 않는다 — NULLS LAST 구멍을 NULL 동률 구멍으로 옮긴 꼴이다.
     * 운영자가 cold-start seed 를 한 번에 여러 건 등록하면 정확히 이 모양이 된다.
     * id 로 순서를 못박으면 앞부분이 검증되는 대로 정렬키가 채워져 뒤로 물러나므로 커서가 전진한다.</p>
     *
     * <p><b>정렬키는 마지막 안전 야간 실측과 마지막 실측 없는 시도 중 늦은 쪽이다.</b> 실측만 키로 쓰면 실행 오류·
     * 본문 없음·관문 제외처럼 실측이 안 나오는 항목은 시도해도 제자리라, 그런 항목이 예산을 채우면 뒤의
     * 항목이 영영 차례를 못 받는다. 시도는 검증이 아니므로 시효·미검증 집계
     * ({@link #countStaleSafe})에는 쓰지 않는다. 안전 라벨 술어와 {@code thresholdMs} 는 {@link #countStaleSafe} 와 같다 —
     * timeout 실측을 이기고 다시 등록된 항목은 미검증으로 앞에 선다.</p>
     */
    @Query("""
            SELECT s FROM QueryGuardSql s
             WHERE s.dbConnectionId = :dbConnectionId
               AND s.state = com.daquv.quvi.entity.QueryGuardSqlState.SAFE
             ORDER BY CASE
                        WHEN s.revalidationAttemptedAt IS NULL
                          THEN (SELECT MAX(e.observedAt) FROM QueryGuardExecution e
                                 WHERE e.sqlId = s.id
                                   AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                                   AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                                   AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs))
                        WHEN (SELECT MAX(e.observedAt) FROM QueryGuardExecution e
                               WHERE e.sqlId = s.id
                                 AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                                 AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                                 AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs)) IS NULL
                          THEN s.revalidationAttemptedAt
                        WHEN s.revalidationAttemptedAt > (SELECT MAX(e.observedAt) FROM QueryGuardExecution e
                                                           WHERE e.sqlId = s.id
                                                             AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                                                             AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                                                             AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs))
                          THEN s.revalidationAttemptedAt
                        ELSE (SELECT MAX(e.observedAt) FROM QueryGuardExecution e
                               WHERE e.sqlId = s.id
                                 AND e.source = com.daquv.quvi.entity.QueryGuardExecutionSource.NIGHTLY
                                 AND (e.capped = FALSE OR (e.capped IS NULL AND (e.timedOut IS NULL OR e.timedOut = FALSE)))
                                 AND (e.executionTimeMs IS NULL OR e.executionTimeMs < :thresholdMs))
                      END ASC NULLS FIRST,
                      s.id ASC
            """)
    List<QueryGuardSql> findRevalidationSample(@Param("dbConnectionId") Long dbConnectionId,
                                               @Param("thresholdMs") long thresholdMs, Pageable pageable);

    /**
     * 승격 표본 — CANDIDATE 진입과 마지막 실측 없는 시도 중 늦은 쪽이 오래된 순. 재검증 표본({@link #findRevalidationSample})과
     * 같은 이유로 시도를 키에 넣고 {@code s.id ASC} 로 동률을 못박는다 — 실측이 안 나오는 후보가 예산을 채우면 뒤의 후보가
     * 영영 승격 차례를 받지 못한다.
     */
    @Query("""
            SELECT s FROM QueryGuardSql s
             WHERE s.dbConnectionId = :dbConnectionId
               AND s.state = com.daquv.quvi.entity.QueryGuardSqlState.CANDIDATE
             ORDER BY CASE
                        WHEN s.revalidationAttemptedAt IS NOT NULL AND s.revalidationAttemptedAt > s.stateChangedAt
                          THEN s.revalidationAttemptedAt
                        ELSE s.stateChangedAt
                      END ASC,
                      s.id ASC
            """)
    List<QueryGuardSql> findPromotionSample(@Param("dbConnectionId") Long dbConnectionId, Pageable pageable);

    @Modifying
    @Query("UPDATE QueryGuardSql s SET s.revalidationAttemptedAt = :at WHERE s.id = :id")
    int markRevalidationAttempted(@Param("id") Long id, @Param("at") LocalDateTime at);

}
