package com.daquv.quviagent.coordination;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringActiveInstanceRepository extends Repository<QuringActiveInstance, String> {

    @Query("SELECT a.instanceId FROM QuringActiveInstance a WHERE a.slot = :slot")
    Optional<String> holder(@Param("slot") String slot);

    /** 0 이면 줄이 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringActiveInstance a SET a.instanceId = :instanceId, a.changedAt = current_timestamp "
            + "WHERE a.slot = :slot")
    int hand(@Param("slot") String slot, @Param("instanceId") String instanceId);

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuringActiveInstance (slot, instanceId, changedAt) VALUES (:slot, :instanceId, current_timestamp)")
    int insert(@Param("slot") String slot, @Param("instanceId") String instanceId);
}
