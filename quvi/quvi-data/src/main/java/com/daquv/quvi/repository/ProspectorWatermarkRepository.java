package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ProspectorWatermark;
import com.daquv.quvi.entity.ProspectorWatermarkId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ProspectorWatermarkRepository extends Repository<ProspectorWatermark, ProspectorWatermarkId> {

    Optional<ProspectorWatermark> findByUniverseIdAndUserId(Long universeId, String userId);

    List<ProspectorWatermark> findByUserId(String userId);

    long countByUniverseId(Long universeId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ProspectorWatermark w SET w.readAt = :readAt"
            + " WHERE w.universeId = :universeId AND w.userId = :userId")
    int move(@Param("universeId") Long universeId, @Param("userId") String userId,
             @Param("readAt") LocalDateTime readAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO ProspectorWatermark (universeId, userId, readAt) VALUES (:universeId, :userId, :readAt)")
    int insert(@Param("universeId") Long universeId, @Param("userId") String userId,
               @Param("readAt") LocalDateTime readAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ProspectorWatermark w WHERE w.universeId = :universeId AND w.userId = :userId")
    int clear(@Param("universeId") Long universeId, @Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ProspectorWatermark w WHERE w.universeId = :universeId")
    int clearUniverse(@Param("universeId") Long universeId);
}
