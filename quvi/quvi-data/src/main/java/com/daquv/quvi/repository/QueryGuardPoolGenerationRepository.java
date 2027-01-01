package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardPoolGeneration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardPoolGenerationRepository extends JpaRepository<QueryGuardPoolGeneration, Long> {

    /** @return 올린 행 수 — 0 이면 그 연결의 행이 아직 없다 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE QueryGuardPoolGeneration g SET g.generation = g.generation + 1 WHERE g.dbConnectionId = :dbConnectionId")
    int increment(@Param("dbConnectionId") long dbConnectionId);

    /** 스칼라로 읽어 1차 캐시의 옛 값을 피한다. */
    @Query("SELECT g.generation FROM QueryGuardPoolGeneration g WHERE g.dbConnectionId = :dbConnectionId")
    Optional<Long> findGeneration(@Param("dbConnectionId") long dbConnectionId);
}
