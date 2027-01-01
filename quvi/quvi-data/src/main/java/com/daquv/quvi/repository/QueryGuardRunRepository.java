package com.daquv.quvi.repository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardRunRepository extends JpaRepository<QueryGuardRun, Long> {

    List<QueryGuardRun> findByRunIdOrderByStartedAtAsc(String runId);

    /** 사이클 목록 요약용 — 페이지 안 runId 들의 row 를 한 번에 당긴다(사이클마다 조회하지 않는다). */
    List<QueryGuardRun> findByRunIdIn(List<String> runIds);

    boolean existsByStepNameAndStartedAtGreaterThanEqualAndStartedAtLessThan(
            String stepName, LocalDateTime fromInclusive, LocalDateTime toExclusive);

    long countByStatus(QueryGuardRunStatus status);

    Optional<QueryGuardRun> findFirstByStepNameAndStatusOrderByStartedAtDesc(String stepName, QueryGuardRunStatus status);

    Optional<QueryGuardRun> findFirstByStepNameOrderByStartedAtDesc(String stepName);

    /**
     * 사이클 목록의 키 — 한 사이클을 묶는 건 {@code run_id} 이고 {@code step_name='cycle'} row 는 그
     * 요약일 뿐이다. cycle row 로 목록을 만들면 그 행이 없는 run 이 통째로 안 보인다.
     */
    @Query(value = "select r.runId from QueryGuardRun r group by r.runId order by min(r.startedAt) desc",
            countQuery = "select count(distinct r.runId) from QueryGuardRun r")
    Page<String> findRunIdsOrderByStartedAtDesc(Pageable pageable);

    List<QueryGuardRun> findByStatus(QueryGuardRunStatus status);

    /**
     * {@code read} 가 읽힌 그대로 — 아직 {@code from} 이고, 같은 소유 쌍이고, {@code startedBefore} 보다 먼저 시작했을 때만
     * {@code to} 로 닫는다. 1 이면 이 호출이 닫았다 — 읽은 뒤 다른 process 의 재개나 마감이 커밋했으면 0.
     */
    // 소유 미기록 row 가 있어 소유 비교를 세 문장으로 나눴다 — null 파라미터를 "IS NULL" 로 비교하는 한 문장은 DBMS 마다 다르게 읽힌다.
    default int closeIfUnchanged(QueryGuardRun read, QueryGuardRunStatus from,
                                 QueryGuardRunStatus to, LocalDateTime endedAt, LocalDateTime startedBefore) {
        if (read.getOwnerInstance() == null) {
            return closeUnownedIf(read.getId(), from, to, endedAt, startedBefore);
        }
        if (read.getOwnerBootId() == null) {
            return closeBootlessIf(read.getId(), from, to, endedAt, startedBefore, read.getOwnerInstance());
        }
        return closeOwnedIf(read.getId(), from, to, endedAt, startedBefore, read.getOwnerInstance(), read.getOwnerBootId());
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QueryGuardRun r SET r.status = :to, r.endedAt = :endedAt WHERE r.id = :id"
            + " AND r.status = :from AND r.startedAt < :startedBefore"
            + " AND r.ownerInstance = :owner AND r.ownerBootId = :boot")
    int closeOwnedIf(@Param("id") Long id, @Param("from") QueryGuardRunStatus from,
                     @Param("to") QueryGuardRunStatus to, @Param("endedAt") LocalDateTime endedAt,
                     @Param("startedBefore") LocalDateTime startedBefore,
                     @Param("owner") String owner, @Param("boot") String boot);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QueryGuardRun r SET r.status = :to, r.endedAt = :endedAt WHERE r.id = :id"
            + " AND r.status = :from AND r.startedAt < :startedBefore"
            + " AND r.ownerInstance = :owner AND r.ownerBootId IS NULL")
    int closeBootlessIf(@Param("id") Long id, @Param("from") QueryGuardRunStatus from,
                        @Param("to") QueryGuardRunStatus to, @Param("endedAt") LocalDateTime endedAt,
                        @Param("startedBefore") LocalDateTime startedBefore, @Param("owner") String owner);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QueryGuardRun r SET r.status = :to, r.endedAt = :endedAt WHERE r.id = :id"
            + " AND r.status = :from AND r.startedAt < :startedBefore AND r.ownerInstance IS NULL")
    int closeUnownedIf(@Param("id") Long id, @Param("from") QueryGuardRunStatus from,
                       @Param("to") QueryGuardRunStatus to, @Param("endedAt") LocalDateTime endedAt,
                       @Param("startedBefore") LocalDateTime startedBefore);
}
