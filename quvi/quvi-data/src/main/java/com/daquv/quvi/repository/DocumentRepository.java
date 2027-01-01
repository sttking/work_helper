package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.Document;

@Repository
public interface DocumentRepository extends JpaRepository<Document, Long> {

    Optional<Document> findByUniverseIdAndName(Long universeId, String name);

    List<Document> findByUniverseId(Long universeId);

    @Query("SELECT d.name FROM Document d WHERE d.universeId = :universeId")
    List<String> findNamesByUniverseId(@Param("universeId") Long universeId);

    @Query("SELECT d FROM Document d WHERE d.universeId = :universeId AND d.sourceRef LIKE :pattern")
    List<Document> findByUniverseIdAndSourceRefLike(@Param("universeId") Long universeId,
                                                    @Param("pattern") String pattern);

    List<Document> findByUniverseIdAndRetiredAtIsNull(Long universeId);

    long countByUniverseIdAndRetiredAtIsNull(Long universeId);

    // 행 전체를 저장하지 않는다 — 고객 DB 를 읽는 동안 정합이 은퇴시킨 문서를 읽기 전 상태로 되돌리게 된다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Document d SET d.rawHash = :rawHash WHERE d.documentId = :documentId")
    int recordRawHash(@Param("documentId") Long documentId, @Param("rawHash") String rawHash);
}
