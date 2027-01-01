package com.daquv.quvi.repository;

import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UniverseSourceRepository extends JpaRepository<UniverseSource, Long> {

    List<UniverseSource> findAllBySourceKindAndSourceId(UniverseSourceKind sourceKind, Long sourceId);

    List<UniverseSource> findByUniverseId(Long universeId);

    List<UniverseSource> findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(
            Long universeId, UniverseSourceKind sourceKind);

    Optional<UniverseSource> findByUniverseIdAndSourceKindAndSourceId(
            Long universeId, UniverseSourceKind sourceKind, Long sourceId);
}
