package com.daquv.quviagent.trigger;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringTriggerTargetRepository extends Repository<QuringTriggerTarget, Long> {

    QuringTriggerTarget save(QuringTriggerTarget target);

    Optional<QuringTriggerTarget> findByTriggerIdAndTargetKey(Long triggerId, String targetKey);

    @Query("SELECT t FROM QuringTriggerTarget t WHERE t.triggerId = :id ORDER BY t.updatedAt DESC, t.targetId DESC")
    List<QuringTriggerTarget> latest(@Param("id") Long triggerId, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringTriggerTarget t WHERE t.triggerId = :id")
    int deleteOf(@Param("id") Long triggerId);
}
