package com.daquv.quvi.repository;

import com.daquv.quvi.entity.McpEventSubscriptionRow;
import com.daquv.quvi.entity.McpEventSubscriptionRowId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface McpEventSubscriptionRowRepository
        extends Repository<McpEventSubscriptionRow, McpEventSubscriptionRowId> {

    Optional<McpEventSubscriptionRow> findByUniverseIdAndSubscriptionId(Long universeId, String subscriptionId);

    List<McpEventSubscriptionRow> findByUniverseIdOrderBySubscriptionIdAsc(Long universeId);

    List<McpEventSubscriptionRow> findByUniverseIdAndSubscriptionIdIn(Long universeId, Collection<String> subscriptionIds);

    long countByUniverseId(Long universeId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE McpEventSubscriptionRow r SET r.expiresAt = :expiresAt, r.lastSeenAt = :lastSeenAt, "
            + "r.lastCheckAt = :lastCheckAt WHERE r.universeId = :universeId AND r.subscriptionId = :subscriptionId")
    int update(@Param("universeId") Long universeId, @Param("subscriptionId") String subscriptionId,
               @Param("expiresAt") LocalDateTime expiresAt, @Param("lastSeenAt") LocalDateTime lastSeenAt,
               @Param("lastCheckAt") LocalDateTime lastCheckAt);

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO McpEventSubscriptionRow (universeId, subscriptionId, expiresAt, lastSeenAt, lastCheckAt) "
            + "VALUES (:universeId, :subscriptionId, :expiresAt, :lastSeenAt, :lastCheckAt)")
    int insert(@Param("universeId") Long universeId, @Param("subscriptionId") String subscriptionId,
               @Param("expiresAt") LocalDateTime expiresAt, @Param("lastSeenAt") LocalDateTime lastSeenAt,
               @Param("lastCheckAt") LocalDateTime lastCheckAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM McpEventSubscriptionRow r WHERE r.universeId = :universeId "
            + "AND r.subscriptionId = :subscriptionId")
    int delete(@Param("universeId") Long universeId, @Param("subscriptionId") String subscriptionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM McpEventSubscriptionRow r WHERE r.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
