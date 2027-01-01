package com.daquv.quvi.repository;

import com.daquv.quvi.entity.NotificationHeldCount;
import com.daquv.quvi.entity.NotificationHeldCountId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface NotificationHeldCountRepository extends Repository<NotificationHeldCount, NotificationHeldCountId> {

    /** 행이 있으면 1, 없으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationHeldCount h SET h.heldCount = h.heldCount + :n WHERE h.universeId = :universeId"
            + " AND h.recipientId = :recipientId AND h.reason = :reason")
    int add(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
            @Param("reason") String reason, @Param("n") int n);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO NotificationHeldCount (universeId, recipientId, reason, heldCount)"
            + " VALUES (:universeId, :recipientId, :reason, :n)")
    int insert(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
               @Param("reason") String reason, @Param("n") int n);

    List<NotificationHeldCount> findByUniverseIdAndRecipientId(Long universeId, String recipientId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationHeldCount h WHERE h.universeId = :universeId AND h.recipientId = :recipientId")
    int deleteByRecipient(@Param("universeId") Long universeId, @Param("recipientId") String recipientId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationHeldCount h WHERE h.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
