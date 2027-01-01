package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringPersonCallRepository extends Repository<QuringPersonCall, String> {

    QuringPersonCall save(QuringPersonCall call);

    @Query("SELECT c.callStatus FROM QuringPersonCall c WHERE c.callId = :id")
    Optional<String> statusOf(@Param("id") String callId);

    @Query("SELECT c FROM QuringPersonCall c WHERE c.userId = :person AND c.callStatus IN ('open', 'off')"
            + " AND c.createdAt > :since ORDER BY c.createdAt, c.callId")
    List<QuringPersonCall> open(@Param("person") String person, @Param("since") LocalDateTime since);

    /** 맺는다 — 여러 화면 가운데 이 문장이 1 을 받은 화면만 맺은 것이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringPersonCall c SET c.callStatus = :status, c.settledAt = :now WHERE c.callId = :id"
            + " AND c.userId = :person AND c.callStatus IN ('open', 'off') AND c.createdAt > :since")
    int settle(@Param("id") String callId, @Param("person") String person, @Param("status") String status,
               @Param("now") LocalDateTime now, @Param("since") LocalDateTime since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringPersonCall c SET c.callStatus = 'off' WHERE c.callId = :id AND c.userId = :person"
            + " AND c.callStatus = 'open'")
    int cannotRing(@Param("id") String callId, @Param("person") String person);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPersonCall c WHERE c.callId = :id")
    int remove(@Param("id") String callId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPersonCall c WHERE c.userId = :person AND c.createdAt < :before")
    int removeBefore(@Param("person") String person, @Param("before") LocalDateTime before);
}
