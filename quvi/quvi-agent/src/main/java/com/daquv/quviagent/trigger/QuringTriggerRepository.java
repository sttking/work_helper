package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringTriggerRepository extends Repository<QuringTrigger, Long> {

    QuringTrigger save(QuringTrigger trigger);

    QuringTrigger saveAndFlush(QuringTrigger trigger);

    Optional<QuringTrigger> findById(Long triggerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM QuringTrigger t WHERE t.triggerId = :id")
    Optional<QuringTrigger> lock(@Param("id") Long triggerId);

    Optional<QuringTrigger> findByLegacyId(String legacyId);

    Optional<QuringTrigger> findByTriggerIdAndOwnerId(Long triggerId, String ownerId);

    List<QuringTrigger> findByOwnerIdOrderByCreatedAtAscTriggerIdAsc(String ownerId);

    long countByOwnerId(String ownerId);

    List<QuringTrigger> findByEnabledAndSourceKindInOrderByTriggerIdAsc(Boolean enabled,
                                                                        List<TriggerSourceKind> kinds);

    void delete(QuringTrigger trigger);

    // 엔진이 옮기는 칸은 그 칸만 쓴다 — 줄째 저장하면 그 사이 주인이 고친 것(끄기·이름)을 덮는다.

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.cursorAt = :cursorAt WHERE t.triggerId = :id")
    int moveCursor(@Param("id") Long triggerId, @Param("cursorAt") LocalDateTime cursorAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.nextFireAt = :nextFireAt WHERE t.triggerId = :id")
    int moveNextFire(@Param("id") Long triggerId, @Param("nextFireAt") LocalDateTime nextFireAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.cursorValue = :cursor WHERE t.triggerId = :id")
    int moveCursorValue(@Param("id") Long triggerId, @Param("cursor") String cursor);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.lastReadAt = :now, t.nextFireAt = :next, t.readError = NULL,"
            + " t.readErrorAt = NULL, t.readFailureCount = 0 WHERE t.triggerId = :id")
    int readDone(@Param("id") Long triggerId, @Param("now") LocalDateTime now, @Param("next") LocalDateTime next);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.lastReadAt = :now, t.nextFireAt = :next, t.readError = :reason,"
            + " t.readErrorAt = :now, t.readFailureCount = COALESCE(t.readFailureCount, 0) + 1 WHERE t.triggerId = :id")
    int readFailed(@Param("id") Long triggerId, @Param("reason") String reason, @Param("now") LocalDateTime now,
                   @Param("next") LocalDateTime next);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.enabled = :off, t.disabledReason = :reason, t.updatedAt = :now"
            + " WHERE t.triggerId = :id AND t.enabled = :on")
    int switchOff(@Param("id") Long triggerId, @Param("reason") String reason, @Param("now") LocalDateTime now,
                  @Param("on") Boolean on, @Param("off") Boolean off);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.failureCount = t.failureCount + 1 WHERE t.triggerId = :id")
    int countFailure(@Param("id") Long triggerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.failureCount = 0, t.readFailureCount = 0 WHERE t.triggerId = :id"
            + " AND (t.failureCount <> 0 OR t.readFailureCount <> 0)")
    int clearFailures(@Param("id") Long triggerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringTrigger t SET t.enabled = :off, t.disabledReason = :reason, t.updatedAt = :now"
            + " WHERE t.triggerId = :id AND t.enabled = :on AND t.failureCount + COALESCE(t.readFailureCount, 0) >= :limit")
    int switchOffAfter(@Param("id") Long triggerId, @Param("limit") int limit, @Param("reason") String reason,
                       @Param("now") LocalDateTime now, @Param("on") Boolean on, @Param("off") Boolean off);
}
