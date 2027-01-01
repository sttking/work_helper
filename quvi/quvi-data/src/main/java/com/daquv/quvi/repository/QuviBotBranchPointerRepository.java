package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.entity.QuviBotBranchPointerId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface QuviBotBranchPointerRepository extends Repository<QuviBotBranchPointer, QuviBotBranchPointerId> {

    Optional<QuviBotBranchPointer> findByUserIdAndUniverseId(String userId, Long universeId);

    List<QuviBotBranchPointer> findByUserId(String userId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuviBotBranchPointer p SET p.versionId = :versionId, p.touchedAt = :touchedAt"
            + " WHERE p.userId = :userId AND p.universeId = :universeId")
    int point(@Param("userId") String userId, @Param("universeId") Long universeId,
              @Param("versionId") Long versionId, @Param("touchedAt") LocalDateTime touchedAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuviBotBranchPointer (userId, universeId, versionId, touchedAt)"
            + " VALUES (:userId, :universeId, :versionId, :touchedAt)")
    int insert(@Param("userId") String userId, @Param("universeId") Long universeId,
               @Param("versionId") Long versionId, @Param("touchedAt") LocalDateTime touchedAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuviBotBranchPointer p WHERE p.userId = :userId AND p.universeId = :universeId")
    int clear(@Param("userId") String userId, @Param("universeId") Long universeId);

    long countByUniverseId(Long universeId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuviBotBranchPointer p WHERE p.universeId = :universeId")
    int clearUniverse(@Param("universeId") Long universeId);
}
