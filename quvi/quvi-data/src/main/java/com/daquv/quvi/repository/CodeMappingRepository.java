package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CodeMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CodeMappingRepository extends JpaRepository<CodeMapping, Long> {

    List<CodeMapping> findByVersionIdOrderByColumnHint(Long versionId);

    Optional<CodeMapping> findByVersionIdAndColumnHint(Long versionId, String columnHint);

    /** Universe 해체용 — 모든 version 의 행과, 기동 이동이 아직 못 옮긴 옛 행까지. */
    List<CodeMapping> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);

    /** version 축에 오르기 전의 옛 행 — 기동 이동만 읽는다. */
    List<CodeMapping> findByVersionIdIsNullOrderByUniverseIdAscIdAsc();

    List<CodeMapping> findByUniverseIdAndVersionIdIsNullOrderByIdAsc(Long universeId);

    boolean existsByUniverseIdAndVersionIdIsNull(Long universeId);
}
