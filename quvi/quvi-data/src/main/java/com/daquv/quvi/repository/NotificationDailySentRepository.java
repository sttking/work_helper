package com.daquv.quvi.repository;

import com.daquv.quvi.entity.NotificationDailySent;
import com.daquv.quvi.entity.NotificationDailySentId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

public interface NotificationDailySentRepository extends Repository<NotificationDailySent, NotificationDailySentId> {

    /** 그날의 수가 {@code limit} 아래면 하나 올린다 — 올렸으면 1, 행이 없거나 닿았으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDailySent d SET d.sentCount = d.sentCount + 1 WHERE d.universeId = :universeId"
            + " AND d.recipientId = :recipientId AND d.sentDay = :day AND d.sentCount < :limit")
    int claim(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
              @Param("day") LocalDate day, @Param("limit") int limit);

    /** 상한 없이 {@code n} 을 더한다 — 행이 있으면 1, 없으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDailySent d SET d.sentCount = d.sentCount + :n WHERE d.universeId = :universeId"
            + " AND d.recipientId = :recipientId AND d.sentDay = :day")
    int add(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
            @Param("day") LocalDate day, @Param("n") int n);

    /** 그날의 첫 행 — 이미 행이 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO NotificationDailySent (universeId, recipientId, sentDay, sentCount)"
            + " VALUES (:universeId, :recipientId, :day, :n)")
    int insert(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
               @Param("day") LocalDate day, @Param("n") int n);

    boolean existsByUniverseIdAndRecipientIdAndSentDay(Long universeId, String recipientId, LocalDate sentDay);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDailySent d SET d.sentCount = d.sentCount - 1 WHERE d.universeId = :universeId"
            + " AND d.recipientId = :recipientId AND d.sentDay = :day AND d.sentCount > 0")
    int release(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
                @Param("day") LocalDate day);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationDailySent d WHERE d.universeId = :universeId AND d.sentDay < :day")
    int deleteBefore(@Param("universeId") Long universeId, @Param("day") LocalDate day);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationDailySent d WHERE d.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
