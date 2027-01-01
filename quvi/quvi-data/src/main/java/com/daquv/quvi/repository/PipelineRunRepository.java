package com.daquv.quvi.repository;

import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.entity.PipelineRun;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 실행 목록의 거르기(상태·기간)는 {@link JpaSpecificationExecutor} 로 — 비운 조건은 문장에 들지 않는다. */
public interface PipelineRunRepository extends JpaRepository<PipelineRun, Long>, JpaSpecificationExecutor<PipelineRun> {

    List<PipelineRun> findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(Long pipelineId, Pageable page);

    List<PipelineRun> findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(Long pipelineId);

    List<PipelineRun> findByPipelineIdAndRawKeptOrderByStartedAtDescPipelineRunIdDesc(Long pipelineId, Boolean rawKept);

    @Query("SELECT r FROM PipelineRun r WHERE r.pipelineId IN :ids AND r.pipelineRunId IN"
            + " (SELECT MAX(x.pipelineRunId) FROM PipelineRun x WHERE x.pipelineId IN :ids AND x.state <> :skipped"
            + " GROUP BY x.pipelineId)")
    List<PipelineRun> findLatestOf(@Param("ids") Collection<Long> ids, @Param("skipped") PipelineRunState skipped);

    Optional<PipelineRun> findFirstByPipelineIdAndStateOrderByPipelineRunIdDesc(Long pipelineId, PipelineRunState state);

    /** 끝난 실행만, 최근 것부터 — 이어진 실패를 센다. */
    @Query("SELECT r FROM PipelineRun r WHERE r.pipelineId = :pipelineId AND r.state IN :states"
            + " ORDER BY r.pipelineRunId DESC")
    List<PipelineRun> findEnded(@Param("pipelineId") Long pipelineId,
                                @Param("states") Collection<PipelineRunState> states, Pageable page);

    Optional<PipelineRun> findFirstByPipelineIdAndTriggerAndPeriodFromAndPeriodToOrderByPipelineRunIdAsc(
            Long pipelineId, PipelineRunTrigger trigger, LocalDate periodFrom, LocalDate periodTo);

    long countByState(PipelineRunState state);

    List<PipelineRun> findByStateOrderByPipelineRunIdAsc(PipelineRunState state);

    /** 기다리던 실행이 자리를 얻는다 — 1 이면 이 쪽이 얻었다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PipelineRun r SET r.state = :running, r.startedAt = :now"
            + " WHERE r.pipelineRunId = :id AND r.state = :waiting")
    int promote(@Param("id") Long id, @Param("waiting") PipelineRunState waiting,
                @Param("running") PipelineRunState running, @Param("now") LocalDateTime now);

    @Query("SELECT r.state FROM PipelineRun r WHERE r.pipelineRunId = :id")
    Optional<PipelineRunState> stateOf(@Param("id") Long id);

    /** 실행이 제 끝을 적는다 — 아직 RUNNING 일 때만. 0 이면 그 사이 UNKNOWN 으로 닫혔으니 덮지 않았다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PipelineRun r SET r.state = :state, r.endedAt = :endedAt, r.failureReason = :reason,"
            + " r.errorId = :errorId, r.rowsFetched = :fetched, r.rowsLoaded = :loaded,"
            + " r.rowsQuarantined = :quarantined, r.rowsFiltered = :filtered, r.rowsRounded = :rounded,"
            + " r.rowsNulled = :nulled, r.slicesEmpty = :slicesEmpty, r.rawKept = :rawKept"
            + " WHERE r.pipelineRunId = :id AND r.state = :running")
    int end(@Param("id") Long id, @Param("running") PipelineRunState running, @Param("state") PipelineRunState state,
            @Param("endedAt") LocalDateTime endedAt, @Param("reason") String reason, @Param("errorId") String errorId,
            @Param("fetched") Long fetched, @Param("loaded") Long loaded, @Param("quarantined") Long quarantined,
            @Param("filtered") Long filtered, @Param("rounded") Long rounded, @Param("nulled") Long nulled,
            @Param("slicesEmpty") Long slicesEmpty, @Param("rawKept") Boolean rawKept);

    /** 끝을 받지 못한 실행을 닫는다 — 아직 {@code open} 의 상태일 때만. 0 이면 그 사이 제 끝을 적었다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PipelineRun r SET r.state = :closed, r.failureReason = :reason, r.endedAt = :now"
            + " WHERE r.pipelineRunId = :id AND r.state IN :open")
    int close(@Param("id") Long id, @Param("open") Collection<PipelineRunState> open,
              @Param("closed") PipelineRunState closed, @Param("reason") String reason,
              @Param("now") LocalDateTime now);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PipelineRun r WHERE r.pipelineId = :pipelineId")
    int deleteByPipelineId(@Param("pipelineId") Long pipelineId);
}
