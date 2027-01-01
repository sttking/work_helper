package com.daquv.quviagent.usage;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSessionModelUsageRepository extends Repository<QuringSessionModelUsage, QuringSessionModelUsageId> {

    QuringSessionModelUsage saveAndFlush(QuringSessionModelUsage row);

    List<QuringSessionModelUsage> findBySessionIdAndOrchestrator(String sessionId, String orchestrator);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringSessionModelUsage u WHERE u.sessionId = :session AND u.orchestrator = :orchestrator")
    int deleteOf(@Param("session") String sessionId, @Param("orchestrator") String orchestrator);
}
