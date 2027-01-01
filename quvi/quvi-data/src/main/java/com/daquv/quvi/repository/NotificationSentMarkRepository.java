package com.daquv.quvi.repository;

import com.daquv.quvi.entity.NotificationSentMark;
import com.daquv.quvi.entity.NotificationSentMarkId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

public interface NotificationSentMarkRepository extends Repository<NotificationSentMark, NotificationSentMarkId> {

    @Query("SELECT m.sentAt FROM NotificationSentMark m WHERE m.universeId = :universeId"
            + " AND m.recipientId = :recipientId AND m.fingerprint = :fingerprint")
    Optional<LocalDateTime> findSentAt(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
                                       @Param("fingerprint") String fingerprint);

    /** 같은 받는 곳·지문의 행이 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO NotificationSentMark (universeId, recipientId, fingerprint, sentAt)"
            + " VALUES (:universeId, :recipientId, :fingerprint, :sentAt)")
    int insert(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
               @Param("fingerprint") String fingerprint, @Param("sentAt") LocalDateTime sentAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationSentMark m WHERE m.universeId = :universeId AND m.sentAt <= :cutoff")
    int deleteSentUpTo(@Param("universeId") Long universeId, @Param("cutoff") LocalDateTime cutoff);

    /** {@code sentAt} 이후에 다시 선 같은 지문의 행은 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationSentMark m WHERE m.universeId = :universeId AND m.recipientId = :recipientId"
            + " AND m.fingerprint = :fingerprint AND m.sentAt <= :sentAt")
    int deleteIfSentBy(@Param("universeId") Long universeId, @Param("recipientId") String recipientId,
                       @Param("fingerprint") String fingerprint, @Param("sentAt") LocalDateTime sentAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM NotificationSentMark m WHERE m.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
