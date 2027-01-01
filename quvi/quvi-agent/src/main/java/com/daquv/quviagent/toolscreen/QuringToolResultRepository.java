package com.daquv.quviagent.toolscreen;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringToolResultRepository extends Repository<QuringToolResult, String> {

    QuringToolResult saveAndFlush(QuringToolResult result);

    List<QuringToolResult> findByWorkflowIdAndCallIdOrderByCreatedAtDesc(String workflowId, String callId);

    List<QuringToolResult> findBySessionIdAndUserId(String sessionId, String userId);

    @Query("SELECT COUNT(m) FROM QuringSessionMember m WHERE m.sessionId = :session AND m.memberId = :person"
            + " AND m.leftAt IS NULL")
    long present(@Param("session") String sessionId, @Param("person") String person);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringToolResult r WHERE r.resultId = :id")
    int deleteOne(@Param("id") String resultId);
}
