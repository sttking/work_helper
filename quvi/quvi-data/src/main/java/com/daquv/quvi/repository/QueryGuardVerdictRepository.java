package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardVerdict;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardVerdictRepository extends JpaRepository<QueryGuardVerdict, Long> {

    // 판정 행은 DbSource 를 들지 않는다 — 그 SQL 행의 DbSource 로 좁힌다.
    // 정렬은 Pageable 이 싣는다 — 질의에 ORDER BY 를 넣으면 그 순서가 늘 앞에 붙어 고른 열이 둘째 키가 된다.
    @Query("""
            SELECT v FROM QueryGuardVerdict v
             WHERE v.sqlId IN (SELECT s.id FROM QueryGuardSql s WHERE s.dbConnectionId IN :dbConnectionIds)
            """)
    Page<QueryGuardVerdict> findInConnections(@Param("dbConnectionIds") Collection<Long> dbConnectionIds,
                                              Pageable pageable);

    @Query("""
            SELECT v FROM QueryGuardVerdict v
             WHERE v.sqlId IN (SELECT s.id FROM QueryGuardSql s WHERE s.dbConnectionId IN :dbConnectionIds)
               AND v.verdict = :verdict
            """)
    Page<QueryGuardVerdict> findInConnectionsByVerdict(@Param("dbConnectionIds") Collection<Long> dbConnectionIds,
                                                       @Param("verdict") String verdict, Pageable pageable);

    /**
     * 차단 발생 횟수 — ⛔ 카운터 컬럼을 만들지 말 것. 사실(판정 기록)만 저장하고 횟수는 질의 시 센다.
     */
    long countBySqlIdAndVerdict(Long sqlId, String verdict);

    List<QueryGuardVerdict> findBySqlIdOrderByJudgedAtDesc(Long sqlId, Pageable pageable);

    /**
     * 보존 기간 경과 행의 id, 오래된 id 순. 야간 cycle 의 정리 단계가 호출한다 — 이 테이블만 쿼리 실행마다
     * 증가하므로 정책이 없으면 무한히 쌓인다.
     */
    // ⛔ 한 문장 bulk DELETE 로 되돌리지 말 것 — 오래 밀린 뒤의 첫 정리가 판정이 쓰는 같은 테이블을 긴 트랜잭션으로 붙든다.
    @Query("select v.id from QueryGuardVerdict v where v.judgedAt < :before order by v.id")
    List<Long> findIdsJudgedBefore(@Param("before") LocalDateTime before, Pageable pageable);

    /**
     * 목록 화면의 "차단 근거"(점수·임계) 열 — sqlId 별 최신 판정만. 같은 시각 판정이 둘이면 둘 다 오므로
     * 호출측이 sqlId 별 첫 행(id 큰 쪽)을 취한다.
     */
    // ⛔ IN 으로 전 이력을 받아 앱에서 접지 말 것 — 판정은 실행마다 쌓여 자주 도는 SQL 은 한 페이지가 수만 행이 된다.
    // 벤더별 window function 차이를 안 타도록 상관 MAX 로 쓴다(idx_yaja_verdict_sql 이 받는다).
    @Query("""
            SELECT v FROM QueryGuardVerdict v
             WHERE v.sqlId IN :sqlIds
               AND v.judgedAt = (SELECT MAX(x.judgedAt) FROM QueryGuardVerdict x WHERE x.sqlId = v.sqlId)
             ORDER BY v.id DESC
            """)
    List<QueryGuardVerdict> findLatestBySqlIdIn(@Param("sqlIds") List<Long> sqlIds);

    /** sqlId 별 특정 판정 횟수 — 목록의 "차단 N회" 열. */
    @Query("""
            SELECT v.sqlId, COUNT(v) FROM QueryGuardVerdict v
             WHERE v.sqlId IN :sqlIds AND v.verdict = :verdict
             GROUP BY v.sqlId
            """)
    List<Object[]> countByVerdictGrouped(@Param("sqlIds") List<Long> sqlIds,
                                         @Param("verdict") String verdict);

    @Query("select v.id from QueryGuardVerdict v where v.sqlId in :sqlIds")
    List<Long> findIdsBySqlIdIn(@Param("sqlIds") List<Long> sqlIds);
}
