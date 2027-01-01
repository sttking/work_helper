package com.daquv.quviagent.trigger;

import java.util.List;

import org.springframework.data.repository.Repository;

interface QuringTriggerMoveRepository extends Repository<QuringTriggerMove, Long> {

    QuringTriggerMove saveAndFlush(QuringTriggerMove move);

    boolean existsByLegacyId(String legacyId);

    List<QuringTriggerMove> findByOwnerIdOrderByMovedAtAscMoveIdAsc(String ownerId);
}
