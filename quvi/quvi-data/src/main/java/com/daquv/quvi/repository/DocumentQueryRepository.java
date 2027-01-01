package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.daquv.quvi.entity.DocumentQuery;

public interface DocumentQueryRepository extends JpaRepository<DocumentQuery, Long> {

    List<DocumentQuery> findByUniverseIdOrderByNameAsc(Long universeId);

    long countByUniverseId(Long universeId);

    List<DocumentQuery> findByVersionIdOrderByNameAsc(Long versionId);

    Optional<DocumentQuery> findByVersionIdAndName(Long versionId, String name);

    Optional<DocumentQuery> findByVersionIdAndRef(Long versionId, Long ref);

    List<DocumentQuery> findByVersionIdIsNull();

    List<DocumentQuery> findByUniverseIdAndVersionIdIsNull(Long universeId);

    boolean existsByUniverseIdAndVersionIdIsNull(Long universeId);
}
