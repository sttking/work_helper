package com.daquv.quvi.repository;

import com.daquv.quvi.entity.McpBranchPointer;
import com.daquv.quvi.entity.McpBranchPointerId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface McpBranchPointerRepository extends Repository<McpBranchPointer, McpBranchPointerId> {

    Optional<McpBranchPointer> findByUserIdAndUniverseId(String userId, Long universeId);

    List<McpBranchPointer> findByUserId(String userId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE McpBranchPointer p SET p.versionId = :versionId"
            + " WHERE p.userId = :userId AND p.universeId = :universeId")
    int point(@Param("userId") String userId, @Param("universeId") Long universeId,
              @Param("versionId") Long versionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO McpBranchPointer (userId, universeId, versionId) VALUES (:userId, :universeId, :versionId)")
    int insert(@Param("userId") String userId, @Param("universeId") Long universeId,
               @Param("versionId") Long versionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM McpBranchPointer p WHERE p.userId = :userId AND p.universeId = :universeId")
    int clear(@Param("userId") String userId, @Param("universeId") Long universeId);

    long countByUniverseId(Long universeId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM McpBranchPointer p WHERE p.universeId = :universeId")
    int clearUniverse(@Param("universeId") Long universeId);
}
