package com.daquv.quviagent.apps;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppMarkRepository extends Repository<QuringAppMark, QuringAppMarkId> {

    QuringAppMark saveAndFlush(QuringAppMark mark);

    List<QuringAppMark> findByUserId(String userId);

    @Query("SELECT m FROM QuringAppMark m WHERE m.userId = :user AND m.appId = :app")
    Optional<QuringAppMark> findOne(@Param("user") String userId, @Param("app") String appId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.pinned = 1, m.pinnedAt = :at WHERE m.userId = :user"
            + " AND m.appId = :app AND m.pinned = 0")
    int pin(@Param("user") String userId, @Param("app") String appId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.pinned = 0, m.pinnedAt = NULL, m.pinOrder = NULL"
            + " WHERE m.userId = :user AND m.appId = :app")
    int unpin(@Param("user") String userId, @Param("app") String appId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.pinOrder = :place WHERE m.userId = :user AND m.appId = :app AND m.pinned = 1")
    int order(@Param("user") String userId, @Param("app") String appId, @Param("place") int place);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.lastOpenedAt = :at WHERE m.userId = :user AND m.appId = :app")
    int opened(@Param("user") String userId, @Param("app") String appId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.hiddenAt = :at WHERE m.userId = :user AND m.appId = :app")
    int hide(@Param("user") String userId, @Param("app") String appId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppMark m SET m.hiddenAt = NULL WHERE m.userId = :user AND m.appId = :app")
    int unhide(@Param("user") String userId, @Param("app") String appId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringAppMark m WHERE m.userId = :user AND m.appId = :app"
            + " AND m.pinned = 0 AND m.lastOpenedAt IS NULL AND m.hiddenAt IS NULL")
    int deleteEmpty(@Param("user") String userId, @Param("app") String appId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringAppMark m WHERE m.userId = :user")
    int deleteByUser(@Param("user") String userId);
}
