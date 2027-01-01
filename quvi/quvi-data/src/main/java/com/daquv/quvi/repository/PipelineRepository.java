package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Pipeline;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 일정 차지와 실행 표시는 조건을 건 UPDATE 한 문장이다 — 1 이면 이긴 것이다. 사람의 저장은 {@link #findForUpdate} 로 행을 잡고
 * 고치므로, 그 사이 다른 instance 가 건 실행 표시를 옛 값으로 덮지 않는다. 고치는 문장은 부르는 쪽에 트랜잭션이 없으면 제 것을 연다.
 */
public interface PipelineRepository extends JpaRepository<Pipeline, Long> {

    List<Pipeline> findAllByOrderByNameAsc();

    List<Pipeline> findByEnabled(Boolean enabled);

    List<Pipeline> findByTargetDbSourceId(Long targetDbSourceId);

    List<Pipeline> findByUpstreamPipelineId(Long upstreamPipelineId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Pipeline p WHERE p.pipelineId = :id")
    Optional<Pipeline> findForUpdate(@Param("id") Long id);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.lastFireAt = :point, p.revision = p.revision + 1"
            + " WHERE p.pipelineId = :id AND p.revision = :revision")
    int claimFire(@Param("id") Long id, @Param("revision") long revision, @Param("point") LocalDateTime point);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.runningRunId = :runId, p.runningOwnerInstanceId = :owner, p.runningOwnerBootId = :boot,"
            + " p.runningSince = :since, p.skippedCount = 0, p.revision = p.revision + 1"
            + " WHERE p.pipelineId = :id AND p.runningRunId IS NULL")
    int markRunning(@Param("id") Long id, @Param("runId") Long runId, @Param("owner") String owner,
                    @Param("boot") String boot, @Param("since") LocalDateTime since);

    /** WAITING 이던 실행이 자리를 얻었다 — 그것을 도는 instance 가 주인이다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.runningOwnerInstanceId = :owner, p.runningOwnerBootId = :boot,"
            + " p.runningSince = :since, p.revision = p.revision + 1 WHERE p.pipelineId = :id AND p.runningRunId = :runId")
    int claimOwner(@Param("id") Long id, @Param("runId") Long runId, @Param("owner") String owner,
                   @Param("boot") String boot, @Param("since") LocalDateTime since);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.skippedCount = p.skippedCount + 1, p.revision = p.revision + 1 WHERE p.pipelineId = :id")
    int countSkip(@Param("id") Long id);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.runningRunId = NULL, p.runningOwnerInstanceId = NULL, p.runningOwnerBootId = NULL,"
            + " p.runningSince = NULL, p.revision = p.revision + 1 WHERE p.pipelineId = :id AND p.runningRunId = :runId")
    int clearRunning(@Param("id") Long id, @Param("runId") Long runId);

    /** 신선도 초과를 한 번만 알린다 — 비어 있을 때만 적어 이긴 쪽이 알린다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.staleNotifiedAt = :at, p.revision = p.revision + 1"
            + " WHERE p.pipelineId = :id AND p.staleNotifiedAt IS NULL")
    int markStaleNotified(@Param("id") Long id, @Param("at") LocalDateTime at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Pipeline p SET p.staleNotifiedAt = NULL, p.revision = p.revision + 1"
            + " WHERE p.pipelineId = :id AND p.staleNotifiedAt IS NOT NULL")
    int clearStaleNotified(@Param("id") Long id);

    @Query("SELECT p FROM Pipeline p WHERE p.runningRunId IS NOT NULL")
    List<Pipeline> findRunning();

    @Query("SELECT COUNT(p) FROM Pipeline p WHERE p.runningRunId IS NOT NULL AND p.runningOwnerInstanceId = :owner"
            + " AND p.runningOwnerBootId = :boot")
    long countRunningOwnedBy(@Param("owner") String owner, @Param("boot") String boot);
}
