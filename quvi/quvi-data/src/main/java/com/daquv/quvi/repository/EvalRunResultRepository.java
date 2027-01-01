package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalRunResult;

public interface EvalRunResultRepository extends JpaRepository<EvalRunResult, Long> {

    List<EvalRunResult> findByRunIdOrderByIdAsc(Long runId);

    // test_sql 삭제 시 eval_case_id 참조를 app 이 SET NULL 대행(DB FK SET NULL 의존 금지).
    @Modifying
    @Query("UPDATE EvalRunResult r SET r.evalCaseId = null WHERE r.evalCaseId IN :evalCaseIds")
    void nullifyEvalCaseIds(@Param("evalCaseIds") Collection<Integer> evalCaseIds);

    /** 이름이 이미 있는 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRunResult r SET r.evalProfile = :name WHERE r.id IN :ids AND r.evalProfile IS NULL")
    int fillEvalProfile(@Param("ids") Collection<Long> ids, @Param("name") String name);

    /** 번호가 이미 있는 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRunResult r SET r.matchedGoldVariant = :variant WHERE r.id = :id AND r.matchedGoldVariant IS NULL")
    int fillMatchedGoldVariant(@Param("id") Long id, @Param("variant") Integer variant);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalRunResult r SET r.maskingMaterialRequired = TRUE"
            + " WHERE r.id IN :ids AND r.maskingMaterialRequired IS NULL")
    int markMaskingMaterialRequired(@Param("ids") Collection<Long> ids);

    List<EvalRunResult> findByEvalCaseIdInOrderByIdAsc(Collection<Integer> evalCaseIds);

    List<EvalRunResult> findByRunIdIn(Collection<Long> runIds);

    List<EvalRunResult> findByRunIdAndIdGreaterThanOrderByIdAsc(Long runId, Long id, Pageable pageable);

    long countByRunId(Long runId);

    boolean existsByRunIdAndEvalCaseId(Long runId, Integer evalCaseId);

    void deleteByRunId(Long runId);

    /** run 의 축별 집계 재계산용 — overall_passed 는 pending 이면 NULL 이다. */
    long countByRunIdAndOverallPassed(Long runId, Boolean overallPassed);

    long countByRunIdAndOverallPassedIsNull(Long runId);

    /** 마감 시 FAIL 로 확정할 잔여 pending 행 — 위 count 와 같은 조건의 조회판. */
    List<EvalRunResult> findByRunIdAndOverallPassedIsNull(Long runId);

    // 시간·Trajectory 축을 못 지난 결과는 Result 축이 Grain·Range·Undecidable 이어도 Fail 이다(화면 배지·run 비교의 Bucket 과 같은
    // 규칙). 축 칸이 비면(옛 행) 지난 것으로 본다.
    String AXES_HELD = " AND (r.timePassed IS NULL OR r.timePassed = TRUE)"
            + " AND (r.trajectoryPassed IS NULL OR r.trajectoryPassed = TRUE)";

    /**
     * runId 별로 실제 persist 된 결과 행의 pass/fail 수를 한 번에 집계한다 (list/summary 카운트
     * 재계산용 — N+1 count 회피). pass=overall_passed TRUE, fail=overall_passed FALSE,
     * NULL(pending/미판정)은 어느 쪽도 아님. 결과 행이 0건인 run 은 결과에 등장하지 않으므로
     * 호출부에서 0 으로 처리한다. vendor-neutral JPQL (CASE/SUM).
     */
    @Query("SELECT r.runId AS runId,"
            + " SUM(CASE WHEN r.overallPassed = TRUE THEN 1 ELSE 0 END) AS passCount,"
            + " SUM(CASE WHEN r.overallPassed = FALSE THEN 1 ELSE 0 END) AS failCount,"
            + " SUM(CASE WHEN r.overallPassed = FALSE AND r.resultVerdict = :grain" + AXES_HELD + " THEN 1 ELSE 0 END)"
            + " AS grainMismatchCount,"
            + " SUM(CASE WHEN r.overallPassed = FALSE AND r.resultVerdict = :range" + AXES_HELD + " THEN 1 ELSE 0 END)"
            + " AS rangeWiderCount,"
            + " SUM(CASE WHEN r.overallPassed = FALSE AND r.resultVerdict = :undecidable" + AXES_HELD + " THEN 1 ELSE 0 END)"
            + " AS undecidableCount"
            + " FROM EvalRunResult r WHERE r.runId IN :runIds GROUP BY r.runId")
    List<RunResultCount> aggregateCountsByRunIds(@Param("runIds") Collection<Long> runIds,
                                                 @Param("grain") Verdict grain,
                                                 @Param("range") Verdict range,
                                                 @Param("undecidable") Verdict undecidable);

    default List<RunResultCount> aggregateCountsByRunIds(Collection<Long> runIds) {
        return aggregateCountsByRunIds(runIds, Verdict.GRAIN_MISMATCH, Verdict.RANGE_WIDER, Verdict.UNDECIDABLE);
    }

    /**
     * 여러 run 의 통과하지 못한 케이스 번호를 판정과 함께 한 번에. evalCaseId 가 null 인 행(케이스가 그 사이
     * 삭제됨)은 가리킬 번호가 없으므로 제외한다 — 호출부는 카운트와의 차로 그 건수를 안다.
     * vendor-neutral JPQL.
     */
    @Query("SELECT r.runId AS runId, r.evalCaseId AS evalCaseId, r.resultVerdict AS resultVerdict"
            + " FROM EvalRunResult r"
            + " WHERE r.runId IN :runIds AND r.overallPassed = FALSE AND r.evalCaseId IS NOT NULL")
    List<RunFailedTest> findNotPassedTestsByRunIds(@Param("runIds") Collection<Long> runIds);

    /**
     * 여러 run 결과의 case_key 와 판정. 가리키는 Eval Case 행이 없는 결과(evalCaseId 가 비었거나 그 행이 지워짐)는 짝지을
     * 수 없으므로 빠진다. vendor-neutral theta join.
     */
    @Query("SELECT r.runId AS runId, r.id AS id, r.evalCaseId AS evalCaseId, t.caseKey AS caseKey,"
            + " r.overallPassed AS overallPassed, r.resultVerdict AS resultVerdict,"
            + " r.timePassed AS timePassed, r.trajectoryPassed AS trajectoryPassed"
            + " FROM EvalRunResult r, EvalCase t WHERE r.evalCaseId = t.id AND r.runId IN :runIds")
    List<RunCaseVerdict> findCaseVerdictsByRunIds(@Param("runIds") Collection<Long> runIds);

    /**
     * 한 Universe 의 각 evalCaseId 별 "최신" 결과 1건 — 특정 semantic layer version 으로 한정.
     * eval 페이지(선택 version)와 ReadEval view status(state.versionId)가 "현재 편집 중인 version 기준"
     * 상태를 보는 데 사용 — 다른 version/다른 사용자 run 의 결과가 섞이지 않는다.
     * max(id)=최신 insert (run 누적이므로 더 최근 run 의 결과가 더 큰 id). vendor-neutral theta join.
     * version 미부여(NULL) run 은 매칭되지 않는다.
     */
    @Query("SELECT r FROM EvalRunResult r WHERE r.id IN ("
            + " SELECT MAX(r2.id) FROM EvalRunResult r2, EvalRun tr"
            + " WHERE r2.runId = tr.id AND tr.universeId = :universeId"
            + " AND tr.versionId = :versionId"
            + " GROUP BY r2.evalCaseId)")
    List<EvalRunResult> findLatestPerTestByUniverseIdAndVersionId(
            @Param("universeId") Long universeId, @Param("versionId") Long versionId);

    /**
     * 여러 version 의 (version, evalCaseId) 별 최신 결과 1건 — 갈라져 나온 version 들의 결과로 빈 케이스를 채울 때
     * 어느 version 의 것을 쓸지는 호출자가 version 순서로 고른다. NULL run 은 매칭되지 않는다.
     */
    @Query("SELECT r FROM EvalRunResult r WHERE r.id IN ("
            + " SELECT MAX(r2.id) FROM EvalRunResult r2, EvalRun tr"
            + " WHERE r2.runId = tr.id AND tr.universeId = :universeId"
            + " AND tr.versionId IN :versionIds"
            + " GROUP BY tr.versionId, r2.evalCaseId)")
    List<EvalRunResult> findLatestPerVersionAndTestByUniverseIdAndVersionIdIn(
            @Param("universeId") Long universeId, @Param("versionIds") Collection<Long> versionIds);

    /**
     * version 미부여(NULL) run 만의 케이스별 최신 결과 — <b>ACTIVE main 이 없는 Universe 전용</b>.
     * run 은 현재 main 에 묶이므로 version 이 빈 run 은 main 이 없을 때 생긴 것뿐이다.
     * 파라미터 없는 {@code IS NULL} 로 쓴다 — 위 쿼리에 null 을 넘기면 {@code = NULL} 항의
     * 평가가 벤더별로 갈린다.
     */
    @Query("SELECT r FROM EvalRunResult r WHERE r.id IN ("
            + " SELECT MAX(r2.id) FROM EvalRunResult r2, EvalRun tr"
            + " WHERE r2.runId = tr.id AND tr.universeId = :universeId"
            + " AND tr.versionId IS NULL"
            + " GROUP BY r2.evalCaseId)")
    List<EvalRunResult> findLatestPerTestByUniverseIdAndVersionIdIsNull(
            @Param("universeId") Long universeId);
}
