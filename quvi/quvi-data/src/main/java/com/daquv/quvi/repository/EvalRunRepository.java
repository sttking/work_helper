package com.daquv.quvi.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.LockModeType;

import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.UniverseStatus;

public interface EvalRunRepository extends JpaRepository<EvalRun, Long> {

    Page<EvalRun> findByUniverseIdOrderByStartedAtDesc(Long universeId, Pageable pageable);

    Page<EvalRun> findAllByOrderByStartedAtDesc(Pageable pageable);

    List<EvalRun> findByStatus(EvalRunStatus status);

    List<EvalRun> findByOwnerInstanceAndStatus(String ownerInstance, EvalRunStatus status);

    /**
     * 밖의 agent 가 도는 run 의 답 받기(맡기·마감)를 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 계약은
     * {@code UniverseRepository#lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM EvalRun r WHERE r.id = :id")
    Optional<EvalRun> lockForAnswer(@Param("id") Long id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.lastAnswerAt = :at WHERE r.id = :id")
    int touchAnswer(@Param("id") Long id, @Param("at") LocalDateTime at);

    /** retention: 한 universe 의 status != RUNNING 인 run 중 started_at이 cutoff 이전인 것. */
    List<EvalRun> findByUniverseIdAndStatusNotAndStartedAtBeforeOrderByStartedAtAsc(
            Long universeId, EvalRunStatus status, LocalDateTime cutoff);

    /** retention: 한 universe 의 status != RUNNING 인 run을 started_at DESC로 정렬. */
    List<EvalRun> findByUniverseIdAndStatusNotOrderByStartedAtDesc(Long universeId, EvalRunStatus status);

    // 센 값만 쓴다 — 읽어 둔 EvalRun 을 통째로 저장하면 그 사이 마감이 커밋한 status·finishedAt 을 옛 값으로 되돌린다.
    // 호출자가 transaction 밖이라 UPDATE 가 스스로 연다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.passCount = :passCount, r.failCount = :failCount WHERE r.id = :id")
    int updateCounts(@Param("id") Long id, @Param("passCount") int passCount, @Param("failCount") int failCount);

    // 이 칸만 쓴다 — 읽어 둔 EvalRun 을 통째로 저장하면 그 사이 커밋한 센 값·마감을 옛 값으로 되돌린다. 비어 있을 때만 쓴다: run 마다
    // 시작에 한 번 쓰는 값이고, 기동 보정이 옮길 때 새 코드가 먼저 쓴 값을 덮지 않는다. 호출자가 transaction 밖일 수 있다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.settingsVersionId = :versionId WHERE r.id IN :ids AND r.settingsVersionId IS NULL")
    int fillSettingsVersionId(@Param("ids") Collection<Long> ids, @Param("versionId") Long versionId);

    // fillSettingsVersionId 와 같은 이유로 이 칸들만, 비어 있을 때만 쓴다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.startedOnKind = :kind, r.startedOnBranchName = :branchName,"
            + " r.startedOnBranchVersion = :branchVersion, r.startedOnBranchVersionId = :branchVersionId,"
            + " r.startedOnBaseVersionId = :baseVersionId, r.startedOnBaseVersionNumber = :baseVersionNumber,"
            + " r.startedOnBaseBranchName = :baseBranchName WHERE r.id = :id AND r.startedOnKind IS NULL")
    int fillStartedOn(@Param("id") Long id, @Param("kind") String kind, @Param("branchName") String branchName,
                   @Param("branchVersion") Integer branchVersion, @Param("branchVersionId") Long branchVersionId,
                   @Param("baseVersionId") Long baseVersionId, @Param("baseVersionNumber") Integer baseVersionNumber,
                   @Param("baseBranchName") String baseBranchName);

    @Query("SELECT DISTINCT r.settingsVersionId FROM EvalRun r WHERE r.universeId = :universeId"
            + " AND r.settingsVersionId IS NOT NULL")
    List<Long> findSettingsVersionIdsByUniverseId(@Param("universeId") Long universeId);

    // 마감은 이 두 칸만 쓴다 — 읽어 둔 EvalRun 을 통째로 저장하면 시작 직후 따로 쓴 시작 위치·설정 version 을 NULL 로 되돌린다.
    /** 어떤 status 의 run 이든 닫는다. 0 이면 행이 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.status = :to, r.finishedAt = :finishedAt WHERE r.id = :id")
    int close(@Param("id") Long id, @Param("to") EvalRunStatus to, @Param("finishedAt") LocalDateTime finishedAt);

    /** 1 이면 이 호출이 {@code from} 인 run 을 닫았다 — 그 사이 다른 마감이 커밋했으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.status = :to, r.finishedAt = :finishedAt WHERE r.id = :id AND r.status = :from")
    int closeIfStatus(@Param("id") Long id, @Param("from") EvalRunStatus from, @Param("to") EvalRunStatus to,
                      @Param("finishedAt") LocalDateTime finishedAt);

    /**
     * {@link #closeIfStatus} 에 "마지막 활동이 {@code idleBefore} 보다 이르다" 를 더한 것 — 마지막 활동은 저장된 결과의 turn
     * 중 가장 늦은 시작, 없으면 run 의 시작이다. 판정이 이 문장 안에 있어, 읽은 뒤 저장된 결과나 커밋된 마감을 놓치지 않는다.
     */
    // 하위 질의는 갱신 대상 표를 읽지 않는다 — MySQL 은 UPDATE 의 하위 질의가 그 표를 읽으면 거절한다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRun r SET r.status = :to, r.finishedAt = :finishedAt WHERE r.id = :id AND r.status = :from"
            + " AND r.startedAt < :idleBefore AND (r.lastAnswerAt IS NULL OR r.lastAnswerAt < :idleBefore)"
            + " AND NOT EXISTS (SELECT w.workflowId FROM Workflow w"
            + " WHERE w.workflowStart >= :idleBefore AND w.workflowId IN"
            + " (SELECT res.workflowId FROM EvalRunResult res WHERE res.runId = :id))")
    int closeIfIdle(@Param("id") Long id, @Param("from") EvalRunStatus from, @Param("to") EvalRunStatus to,
                    @Param("finishedAt") LocalDateTime finishedAt, @Param("idleBefore") LocalDateTime idleBefore);

    /**
     * 같은 Universe·같은 version 에서 이 run 직전에 끝난 run 중 같은 Effort Preset 인 것 — 단계가 다른 run 과 견주면
     * 단계 차이가 고친 것과 섞인다. 호출자는 COMPLETED 를 준다: 중단·오류로 끝난 run 은 결과가 부분이라 비교 기준이
     * 되면 회귀로 읽힌다. 단계 없이 돈 run 은 {@code ...OnNoPreset} 쪽으로 찾는다.
     * 첫 행만 필요하니 {@code pageable} 은 한 건짜리로 준다.
     */
    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId = :versionId"
            + " AND r.status = :status AND r.id < :id AND r.effortPreset = :preset ORDER BY r.id DESC")
    List<EvalRun> findPreviousOnPreset(@Param("universeId") Long universeId, @Param("versionId") Long versionId,
            @Param("status") EvalRunStatus status, @Param("id") Long id, @Param("preset") String preset,
            Pageable pageable);

    /** 위와 같되 version 미지정(NULL) run 라인. */
    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId IS NULL"
            + " AND r.status = :status AND r.id < :id AND r.effortPreset = :preset ORDER BY r.id DESC")
    List<EvalRun> findPreviousOnPresetWithoutVersion(@Param("universeId") Long universeId,
            @Param("status") EvalRunStatus status, @Param("id") Long id, @Param("preset") String preset,
            Pageable pageable);

    // 단계 없이 돈 run 끼리 — IS NULL 로 따로 묻는다. 빈 문자열로 맞바꿔 COALESCE 로 견주면 Oracle 은 '' 를 NULL 로
    // 읽어 NULL = NULL 이 되고, 단계 없는 run 은 견줄 직전 run 을 영영 못 찾는다.
    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId = :versionId"
            + " AND r.status = :status AND r.id < :id AND r.effortPreset IS NULL ORDER BY r.id DESC")
    List<EvalRun> findPreviousOnNoPreset(@Param("universeId") Long universeId, @Param("versionId") Long versionId,
            @Param("status") EvalRunStatus status, @Param("id") Long id, Pageable pageable);

    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId IS NULL"
            + " AND r.status = :status AND r.id < :id AND r.effortPreset IS NULL ORDER BY r.id DESC")
    List<EvalRun> findPreviousOnNoPresetWithoutVersion(@Param("universeId") Long universeId,
            @Param("status") EvalRunStatus status, @Param("id") Long id, Pageable pageable);

    @Query("SELECT DISTINCT r.universeId FROM EvalRun r WHERE r.versionId IS NULL")
    List<Long> findUniverseIdsWithUnversionedRuns();

    List<EvalRun> findByUniverseIdAndVersionIdIsNull(Long universeId);

    boolean existsByUniverseIdAndVersionIdIsNull(Long universeId);

    /** 한 semantic layer version 에 속한 run 들 — version 삭제 cascade / merge 의 결과 재연결 용. */
    List<EvalRun> findByVersionId(Long versionId);

    // run 목록 page 의 filter 조합 넷 — 빈 filter 를 `:p IS NULL` 로 받으면 type 없는 NULL bind 가 벤더별로 갈린다.
    // 정렬은 Pageable 이 싣는다. 파생 질의로 되돌리지 말 것 — 비어 있을 수 있는 열의 NULLS LAST 를 Spring Data 는
    // 문자열 JPQL 에서만 받는다.
    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId")
    Page<EvalRun> findPage(@Param("universeId") Long universeId, Pageable pageable);

    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId = :versionId")
    Page<EvalRun> findPageOfVersion(@Param("universeId") Long universeId, @Param("versionId") Long versionId,
                                    Pageable pageable);

    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.triggeredBy = :triggeredBy")
    Page<EvalRun> findPageBy(@Param("universeId") Long universeId, @Param("triggeredBy") String triggeredBy,
                             Pageable pageable);

    @Query("SELECT r FROM EvalRun r WHERE r.universeId = :universeId AND r.versionId = :versionId"
            + " AND r.triggeredBy = :triggeredBy")
    Page<EvalRun> findPageOfVersionBy(@Param("universeId") Long universeId, @Param("versionId") Long versionId,
                                      @Param("triggeredBy") String triggeredBy, Pageable pageable);

    @Query("SELECT DISTINCT r.triggeredBy FROM EvalRun r"
            + " WHERE r.universeId = :universeId AND r.triggeredBy IS NOT NULL ORDER BY r.triggeredBy")
    List<String> findDistinctTriggeredByByUniverseId(@Param("universeId") Long universeId);

    // 뒤집힘 창의 run 들 — 몇 개를 읽을지는 EvalRunComparisonService.FLIP_WINDOW 에서 Limit 로 받는다. 이름에 TopN 을
    // 박으면 그 상수를 바꿔도 읽는 run 수는 그대로라 화면이 알리는 창과 판정하는 창이 소리 없이 갈린다.
    List<EvalRun> findByUniverseIdAndVersionIdAndStatusAndIdLessThanOrderByIdDesc(
            Long universeId, Long versionId, EvalRunStatus status, Long id, Limit limit);

    List<EvalRun> findByUniverseIdAndVersionIdIsNullAndStatusAndIdLessThanOrderByIdDesc(
            Long universeId, EvalRunStatus status, Long id, Limit limit);

    List<EvalRun> findByUniverseIdAndVersionIdAndStatusOrderByIdDesc(
            Long universeId, Long versionId, EvalRunStatus status, Limit limit);

    List<EvalRun> findByUniverseIdAndVersionIdIsNullAndStatusOrderByIdDesc(
            Long universeId, EvalRunStatus status, Limit limit);

    /** 그 version 에서 그 Effort Preset 으로 돈 가장 최근 run. */
    Optional<EvalRun> findFirstByUniverseIdAndVersionIdAndStatusAndEffortPresetOrderByIdDesc(
            Long universeId, Long versionId, EvalRunStatus status, String effortPreset);

    /** 위와 같되 version 미지정(NULL) run 라인. */
    Optional<EvalRun> findFirstByUniverseIdAndVersionIdIsNullAndStatusAndEffortPresetOrderByIdDesc(
            Long universeId, EvalRunStatus status, String effortPreset);

    /** 모든 Branch 를 통틀어 가장 늦게 시작한 run 중 이 status 인 것 — run 목록의 기본 정렬(최신순)과 같은 축. */
    Optional<EvalRun> findFirstByUniverseIdAndStatusOrderByStartedAtDescIdDesc(Long universeId, EvalRunStatus status);

    /** Universe 해체용 — 정렬·페이지 없이 그 Universe 의 run 전부. */
    List<EvalRun> findByUniverseId(Long universeId);

    /**
     * 이 run 이 결과를 받는가 — 행이 남아 있고 그 Universe 에 해체 표시가 서 있지 않으면 1, 아니면 0. Universe 행이 없는 run 은
     * 받는 쪽으로 센다: 해체는 run 을 anchor 보다 먼저 지우므로, Universe 가 사라진 뒤에는 run 행도 이미 없다.
     */
    @Query("SELECT COUNT(r) FROM EvalRun r WHERE r.id = :runId AND NOT EXISTS ("
            + "SELECT u.universeId FROM Universe u WHERE u.universeId = r.universeId AND u.status = :dissolving)")
    long countAcceptingResults(@Param("runId") Long runId, @Param("dissolving") UniverseStatus dissolving);
}
