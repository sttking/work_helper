package com.daquv.quvi.repository;

import com.daquv.quvi.entity.AnswerBranchPointer;
import com.daquv.quvi.entity.AnswerBranchPointerId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface AnswerBranchPointerRepository extends Repository<AnswerBranchPointer, AnswerBranchPointerId> {

    Optional<AnswerBranchPointer> findByUniverseIdAndUserId(Long universeId, String userId);

    List<AnswerBranchPointer> findByUserId(String userId);

    long countByUniverseId(Long universeId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE AnswerBranchPointer p SET p.versionId = :versionId"
            + " WHERE p.universeId = :universeId AND p.userId = :userId")
    int point(@Param("universeId") Long universeId, @Param("userId") String userId,
              @Param("versionId") Long versionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO AnswerBranchPointer (universeId, userId, versionId) VALUES (:universeId, :userId, :versionId)")
    int insert(@Param("universeId") Long universeId, @Param("userId") String userId,
               @Param("versionId") Long versionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AnswerBranchPointer p WHERE p.universeId = :universeId AND p.userId = :userId")
    int clear(@Param("universeId") Long universeId, @Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AnswerBranchPointer p WHERE p.universeId = :universeId")
    int clearUniverse(@Param("universeId") Long universeId);
}
