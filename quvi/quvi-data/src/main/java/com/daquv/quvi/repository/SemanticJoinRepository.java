package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SemanticJoin;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SemanticJoinRepository extends JpaRepository<SemanticJoin, SemanticJoin.PK> {

    List<SemanticJoin> findByVersionIdOrderByNameAsc(Long versionId);

    /** 계약: 0..1 건 — {@code unique (version_id, name)} 이 막는다. */
    Optional<SemanticJoin> findByVersionIdAndName(Long versionId, String name);

    boolean existsByVersionIdAndNameIgnoreCase(Long versionId, String name);

    @Query("SELECT j.joinId FROM SemanticJoin j WHERE j.versionId = :versionId")
    List<Long> findIdsByVersionId(@Param("versionId") Long versionId);

    // 이름만 — 엔티티를 돌려주지 않아 expr 을 text_store 에서 채우지 않는다
    @Query("SELECT j.name FROM SemanticJoin j WHERE j.versionId = :versionId")
    List<String> findNamesByVersionId(@Param("versionId") Long versionId);

    @Modifying
    @Query("DELETE FROM SemanticJoin j WHERE j.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
