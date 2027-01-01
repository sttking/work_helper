package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringTriggerFireRepository extends Repository<QuringTriggerFire, Long> {

    QuringTriggerFire save(QuringTriggerFire fire);

    QuringTriggerFire saveAndFlush(QuringTriggerFire fire);

    Optional<QuringTriggerFire> findById(Long fireId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM QuringTriggerFire f WHERE f.fireId = :id")
    Optional<QuringTriggerFire> lock(@Param("id") Long fireId);

    boolean existsByTriggerIdAndEventKey(Long triggerId, String eventKey);

    boolean existsByTriggerIdAndStatusAndEndedAtGreaterThanEqual(Long triggerId, FireStatus status,
                                                                 LocalDateTime since);

    List<QuringTriggerFire> findByStatus(FireStatus status);

    Optional<QuringTriggerFire> findByTriggerIdAndEventKey(Long triggerId, String eventKey);

    List<QuringTriggerFire> findByTriggerIdAndStatus(Long triggerId, FireStatus status);

    List<QuringTriggerFire> findByTriggerIdAndTargetKeyAndStatus(Long triggerId, String targetKey, FireStatus status);

    @Query("SELECT f FROM QuringTriggerFire f WHERE f.triggerId = :id AND f.targetKey = :target AND f.status = :queued"
            + " ORDER BY f.queueNo, f.fireId")
    List<QuringTriggerFire> queued(@Param("id") Long triggerId, @Param("target") String targetKey,
                                   @Param("queued") FireStatus queued, Pageable page);

    /** {@code [트리거, 대상 열쇠]} */
    @Query("SELECT f.triggerId, f.targetKey FROM QuringTriggerFire f WHERE f.status = :queued"
            + " AND f.targetKey IS NOT NULL GROUP BY f.triggerId, f.targetKey ORDER BY MIN(f.queueNo)")
    List<Object[]> queues(@Param("queued") FireStatus queued);

    List<QuringTriggerFire> findByStatusAndTargetKeyIsNullAndRetryAtLessThanEqualOrderByQueueNoAsc(FireStatus status,
                                                                                                  LocalDateTime now,
                                                                                                  Pageable page);

    @Query("SELECT f FROM QuringTriggerFire f WHERE f.triggerId IN :ids ORDER BY f.firedAt DESC, f.fireId DESC")
    List<QuringTriggerFire> latestOf(@Param("ids") Collection<Long> triggerIds, Pageable page);

    @Query("SELECT f FROM QuringTriggerFire f WHERE f.triggerId = :id ORDER BY f.firedAt DESC, f.fireId DESC")
    List<QuringTriggerFire> latest(@Param("id") Long triggerId, Pageable page);

    @Query("SELECT COUNT(f) FROM QuringTriggerFire f WHERE f.triggerId = :id AND f.firedAt > :since")
    long countSince(@Param("id") Long triggerId, @Param("since") LocalDateTime since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringTriggerFire f WHERE f.triggerId = :id")
    int deleteOf(@Param("id") Long triggerId);
}
