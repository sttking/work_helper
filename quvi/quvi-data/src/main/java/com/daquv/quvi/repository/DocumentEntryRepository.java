package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.util.InListChunks;

public interface DocumentEntryRepository extends JpaRepository<DocumentEntry, Long> {

    List<DocumentEntry> findByVersionId(Long versionId);

    Optional<DocumentEntry> findByVersionIdAndDocumentId(Long versionId, Long documentId);

    /**
     * 계약: {@code documentIds} 는 IN 리스트로 전개되므로 호출자가 {@link InListChunks} 로 잘라 넘긴다 —
     * Oracle 의 IN expression 1000개 제한(ORA-01795) 때문.
     */
    List<DocumentEntry> findByVersionIdAndDocumentIdIn(Long versionId, Collection<Long> documentIds);

    List<DocumentEntry> findByUniverseIdAndName(Long universeId, String name);

    List<DocumentEntry> findByUniverseId(Long universeId);

    @Query("SELECT DISTINCT e.name FROM DocumentEntry e WHERE e.universeId = :universeId")
    List<String> findNamesByUniverseId(@Param("universeId") Long universeId);
}
