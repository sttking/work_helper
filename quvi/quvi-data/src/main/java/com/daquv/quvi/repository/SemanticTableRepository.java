package com.daquv.quvi.repository;

import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SemanticTableRepository extends JpaRepository<SemanticTable, SemanticTable.PK> {

    List<SemanticTable> findByVersionIdOrderByNameAsc(Long versionId);

    boolean existsByVersionId(Long versionId);

    /** ref 해석용 배치 로드 (N+1 회피) — semantic column 이 딛는 semantic table 만. */
    List<SemanticTable> findByVersionIdAndTableIdIn(Long versionId, List<Long> tableIds);

    Optional<SemanticTable> findByVersionIdAndName(Long versionId, String name);

    /**
     * 계약: 0..N 건. 이름 유일 제약은 DB collation 을 따르므로 대소문자만 다른 두 이름이 공존할 수 있다 —
     * 핸들이 겹치는지 볼 때는 이것을 쓴다.
     */
    List<SemanticTable> findAllByVersionIdAndNameIgnoreCase(Long versionId, String name);

    /**
     * 계약: 0..N 건. 물리 table 이름은 version 안에서 유일하지 않다 — 소스마다, 한 소스 안에서도
     * schema 마다 같은 이름이 있을 수 있다. 한 테이블을 짚으려면 {@code SemanticTablePhysicalTables} 를 쓸 것.
     */
    List<SemanticTable> findAllByVersionIdAndTableNameIgnoreCase(Long versionId, String tableName);

    /** 계약: 0..N 건 — 한 소스 안에서도 schema·database 가 다르면 같은 이름이 여럿이다. */
    List<SemanticTable> findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
            Long versionId, Long universeSourceId, String tableName);

    /** 이 binding 들의 semantic table 가운데 {@code statuses} 인 version 의 것 — 어느 Universe 의 것이든. */
    @Query("SELECT m FROM SemanticTable m WHERE m.universeSourceId IN :universeSourceIds AND m.versionId IN "
            + "(SELECT v.versionId FROM LayerVersion v WHERE v.status IN :statuses)")
    List<SemanticTable> findAllOfBindingsInVersions(@Param("universeSourceIds") Collection<Long> universeSourceIds,
                                                    @Param("statuses") Collection<LayerVersionStatus> statuses);

    @Query("SELECT DISTINCT m.universeSourceId FROM SemanticTable m WHERE m.versionId = :versionId")
    List<Long> findDistinctUniverseSourceIdsByVersionId(@Param("versionId") Long versionId);

    @Modifying
    @Query("DELETE FROM SemanticTable m WHERE m.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
