package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SemanticExpression;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SemanticExpressionRepository extends JpaRepository<SemanticExpression, SemanticExpression.PK> {

    List<SemanticExpression> findByVersionIdOrderByExpressionIdAsc(Long versionId);

    /** ref 해석용 배치 로드 (N+1 회피) — 지목한 expression 만. */
    List<SemanticExpression> findByVersionIdAndExpressionIdIn(Long versionId, List<Long> expressionIds);

    /** 계약: 0..1 건 — {@code unique (version_id, name)} 이 막는다. */
    Optional<SemanticExpression> findByVersionIdAndName(Long versionId, String name);

    boolean existsByVersionIdAndNameIgnoreCase(Long versionId, String name);

    @Query("SELECT m.expressionId FROM SemanticExpression m WHERE m.versionId = :versionId")
    List<Long> findIdsByVersionId(@Param("versionId") Long versionId);

    // 이름만 — 엔티티를 돌려주지 않아 expr 을 text_store 에서 채우지 않는다
    @Query("SELECT m.name FROM SemanticExpression m WHERE m.versionId = :versionId")
    List<String> findNamesByVersionId(@Param("versionId") Long versionId);

    @Modifying
    @Query("DELETE FROM SemanticExpression m WHERE m.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
