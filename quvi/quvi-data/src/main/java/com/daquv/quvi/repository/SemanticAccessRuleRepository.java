package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SemanticAccessRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SemanticAccessRuleRepository extends JpaRepository<SemanticAccessRule, SemanticAccessRule.PK> {

    /** semantic table 의 Access Rule 목록 — 삽입 순(rls_id) 안정 정렬. */
    List<SemanticAccessRule> findByVersionIdAndTableIdOrderByAccessRuleIdAsc(Long versionId, Long tableId);

    List<SemanticAccessRule> findByVersionIdAndTableIdInOrderByAccessRuleIdAsc(Long versionId, List<Long> tableIds);

    /** semantic table 단위 full-replace 편집 — 기존 규칙 전체 삭제. */
    @Modifying
    @Query("DELETE FROM SemanticAccessRule r WHERE r.versionId = :versionId AND r.tableId = :tableId")
    void deleteByVersionIdAndTableId(@Param("versionId") Long versionId, @Param("tableId") Long tableId);

    @Modifying
    @Query("DELETE FROM SemanticAccessRule r WHERE r.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
