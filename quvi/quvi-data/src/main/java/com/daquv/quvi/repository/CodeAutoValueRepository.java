package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CodeAutoValue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface CodeAutoValueRepository extends JpaRepository<CodeAutoValue, Long> {

    /** 계약: {@code collectionIds} 는 IN 리스트로 전개되므로 호출자가 청크(≤500)로 잘라 넘긴다. */
    List<CodeAutoValue> findByCollectionIdIn(Collection<Long> collectionIds);

    long countByCollectionId(Long collectionId);

    @Query("SELECT COUNT(v) FROM CodeAutoValue v WHERE v.collectionId IN "
            + "(SELECT c.id FROM CodeCollection c WHERE c.universeId = :universeId)")
    long countByCollectionUniverseId(@Param("universeId") Long universeId);

    // 한 수집이 수만 행이다 — 파생 deleteBy 는 행마다 읽고 지워서 쓰지 않는다.
    @Modifying
    @Query("DELETE FROM CodeAutoValue v WHERE v.collectionId = :collectionId")
    int deleteByCollectionId(@Param("collectionId") Long collectionId);
}
