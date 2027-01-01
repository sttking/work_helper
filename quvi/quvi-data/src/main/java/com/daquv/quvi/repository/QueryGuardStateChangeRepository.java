package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardStateChange;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardStateChangeRepository extends JpaRepository<QueryGuardStateChange, Long> {

    /** 한 SQL 의 전이 이력 — "왜 지금 이 상태인가"의 근거. */
    List<QueryGuardStateChange> findBySqlIdOrderByChangedAtDesc(Long sqlId, Pageable pageable);

    /**
     * 목록 화면의 "왜 이 상태인가" 열 — 페이지 단위로 끌어와 sqlId 별 최신 1건만 취한다.
     * 차단 사유는 저장된 라벨이 아니라 <b>마지막 전이의 사유</b>다 — ⛔ 사유 컬럼을 따로 두지 말 것.
     */
    @Query("""
            SELECT c FROM QueryGuardStateChange c
             WHERE c.sqlId IN :sqlIds
             ORDER BY c.changedAt DESC
            """)
    List<QueryGuardStateChange> findBySqlIdInOrderByChangedAtDesc(@Param("sqlIds") List<Long> sqlIds);

    @Query("select c.id from QueryGuardStateChange c where c.sqlId in :sqlIds")
    List<Long> findIdsBySqlIdIn(@Param("sqlIds") List<Long> sqlIds);
}
