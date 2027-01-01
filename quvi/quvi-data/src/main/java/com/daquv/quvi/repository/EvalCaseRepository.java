package com.daquv.quvi.repository;

import com.daquv.quvi.entity.EvalCase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Eval Case 는 version 축에 산다 — 업무 조회는 전부 version 으로 한정한다. Universe 로 거는 조회는 해체·개수
 * 표시처럼 version 을 가로질러야 하는 자리만 쓴다.
 */
public interface EvalCaseRepository extends JpaRepository<EvalCase, Integer> {

    List<EvalCase> findByVersionIdOrderByIdAsc(Long versionId);

    long countByVersionIdAndEvalProfile(Long versionId, String evalProfile);

    long countByUniverseId(Long universeId);

    // Universe 해체 시 app 이 자식(tool_limit/text_store)을 명시 정리하기 위한 id 조회 — 모든 version.
    @Query("SELECT t.id FROM EvalCase t WHERE t.universeId = :universeId")
    List<Integer> findIdsByUniverseId(@Param("universeId") Long universeId);

    @Query("SELECT t.id FROM EvalCase t WHERE t.versionId = :versionId")
    List<Integer> findIdsByVersionId(@Param("versionId") Long versionId);

    @Query("SELECT t FROM EvalCase t LEFT JOIN FETCH t.toolLimits WHERE t.id = :id")
    Optional<EvalCase> findByIdWithToolLimits(@Param("id") Integer id);

    /**
     * batch 실행 시 사용. toolLimits 컬렉션을 미리 fetch 해 두어
     * 비동기 worker에서 LazyInitializationException을 피한다.
     */
    @Query("SELECT DISTINCT t FROM EvalCase t LEFT JOIN FETCH t.toolLimits WHERE t.id IN :ids")
    List<EvalCase> findAllByIdInWithToolLimits(@Param("ids") Collection<Integer> ids);

    @Query("SELECT DISTINCT t FROM EvalCase t LEFT JOIN FETCH t.toolLimits "
            + "WHERE t.versionId = :versionId ORDER BY t.id ASC")
    List<EvalCase> findByVersionIdWithToolLimits(@Param("versionId") Long versionId);

    /** 신규 display_no append-only 부여용 — 그 version 의 현재 최대값. 케이스가 없으면 null. */
    @Query("SELECT MAX(t.displayNo) FROM EvalCase t WHERE t.versionId = :versionId")
    Integer findMaxDisplayNoByVersionId(@Param("versionId") Long versionId);

    /** 사람·agent 가 부르는 번호로 케이스 하나. compact 전까지 version 안에서 유일하다. */
    Optional<EvalCase> findByVersionIdAndDisplayNo(Long versionId, Integer displayNo);

    Optional<EvalCase> findByVersionIdAndCaseKey(Long versionId, String caseKey);

    List<EvalCase> findByVersionIdAndCaseKeyIn(Long versionId, Collection<String> caseKeys);

    List<EvalCase> findByCaseKey(String caseKey);

    /** version 축 이전의 행 — 기동 이관만 읽는다. */
    List<EvalCase> findByUniverseIdAndVersionIdIsNullOrderByIdAsc(Long universeId);

    boolean existsByUniverseIdAndVersionIdIsNull(Long universeId);

    @Query("SELECT DISTINCT t.universeId FROM EvalCase t WHERE t.versionId IS NULL")
    List<Long> findUniverseIdsWithUnversionedRows();

    // 채점이 케이스마다 부른다 — run 이 시작할 때 읽어 둔 행이 아니라 지금 값이어야, 같은 때 다시 읽는 Gold SQL 과 어긋나지 않는다.
    @Query("SELECT t.turn0OutcomeType FROM EvalCase t WHERE t.id = :id")
    Optional<String> turn0OutcomeTypeOf(@Param("id") Integer id);

    @Query("SELECT t.turn0GoldSourceId FROM EvalCase t WHERE t.id = :id")
    Optional<Long> turn0GoldSourceIdOf(@Param("id") Integer id);

    /** 기동 보정만 부른다. 값이 이미 있는 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalCase t SET t.turn0OutcomeType = :kind WHERE t.id IN :ids AND t.turn0OutcomeType IS NULL")
    int fillTurn0OutcomeType(@Param("ids") Collection<Integer> ids, @Param("kind") String kind);

    /** 기동 보정만 부른다. 값이 이미 있는 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EvalCase t SET t.turn0GoldSourceId = :sourceId WHERE t.id IN :ids AND t.turn0GoldSourceId IS NULL")
    int fillTurn0GoldSourceId(@Param("ids") Collection<Integer> ids, @Param("sourceId") Long sourceId);
}
