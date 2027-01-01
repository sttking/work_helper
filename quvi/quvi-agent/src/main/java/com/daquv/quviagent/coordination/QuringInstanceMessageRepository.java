package com.daquv.quviagent.coordination;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringInstanceMessageRepository extends Repository<QuringInstanceMessage, String> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuringInstanceMessage (messageId, instanceId, bootId, kind, payload, payloadInTextStore, createdAt) "
            + "VALUES (:id, :instanceId, :bootId, :kind, :payload, 0, current_timestamp)")
    int insert(@Param("id") String id, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
               @Param("kind") String kind, @Param("payload") String payload);

    @Query("SELECT m FROM QuringInstanceMessage m WHERE m.instanceId = :instanceId AND m.bootId = :bootId "
            + "ORDER BY m.createdAt, m.messageId")
    List<QuringInstanceMessage> findFor(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 1 이면 이 호출이 꺼냈다 — 같은 신호를 두 번 꺼내는 일은 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringInstanceMessage m WHERE m.messageId = :id")
    int deleteById(@Param("id") String id);

    /** 받을 프로세스가 살아 있지 않은 신호 전부 — 범위 하나로 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringInstanceMessage m WHERE NOT EXISTS (SELECT 1 FROM QuringInstance i "
            + "WHERE i.instanceId = m.instanceId AND i.bootId = m.bootId "
            + "AND i.seenAt >= current_timestamp - (:staleSeconds) second)")
    int deleteForDeparted(@Param("staleSeconds") long staleSeconds);
}
