package com.daquv.quviagent.apps;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppStarRepository extends Repository<QuringAppStar, QuringAppStarId> {

    QuringAppStar saveAndFlush(QuringAppStar star);

    Optional<QuringAppStar> findByUserId(String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringAppStar s SET s.appId = :app, s.starredAt = :at WHERE s.userId = :user")
    int move(@Param("user") String userId, @Param("app") String appId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringAppStar s WHERE s.userId = :user")
    int deleteByUser(@Param("user") String userId);
}
