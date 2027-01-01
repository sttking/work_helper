package com.daquv.quvi.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.InstanceMessage;

public interface InstanceMessageRepository extends JpaRepository<InstanceMessage, String> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO InstanceMessage (messageId, instanceId, bootId, kind, createdAt, payload, payloadInTextStore) "
         + "VALUES (:messageId, :instanceId, :bootId, :kind, current_timestamp, :payload, :payloadInTextStore)")
    int insert(@Param("messageId") String messageId, @Param("instanceId") String instanceId,
               @Param("bootId") String bootId, @Param("kind") String kind, @Param("payload") String payload,
               @Param("payloadInTextStore") Boolean payloadInTextStore);

    List<InstanceMessage> findByInstanceIdAndBootIdOrderByMessageIdAsc(String instanceId, String bootId);

    /** 꺼내기 — 1 을 받은 쪽만 그 우편을 처리한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM InstanceMessage m WHERE m.messageId = :messageId")
    int deleteOne(@Param("messageId") String messageId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM InstanceMessage m WHERE m.instanceId = :instanceId AND m.bootId = :bootId")
    int deleteAddressedTo(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 등록된 process 앞이 아닌 우편 — 받는 쪽이 지워진 뒤에 들어온 것까지. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM InstanceMessage m WHERE NOT EXISTS (SELECT 1 FROM RegisteredInstance r "
         + "WHERE r.instanceId = m.instanceId AND r.bootId = m.bootId)")
    int deleteUnaddressed();

    /**
     * 등록된 boot 의 것이 아닌 긴 본문 — text_store 에서 받는 process 의 boot id 가 entity_id 다. text_store 는 JPA 연관이
     * 없어 표 이름으로 묶는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND NOT EXISTS ("
                 + "SELECT 1 FROM quvi_instance r WHERE r.boot_id = quvi_text_store.entity_id)",
           nativeQuery = true)
    int deleteUnregisteredBodies(@Param("entityType") String entityType);
}
