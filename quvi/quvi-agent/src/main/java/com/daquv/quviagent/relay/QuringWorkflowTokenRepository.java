package com.daquv.quviagent.relay;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringWorkflowTokenRepository extends Repository<QuringWorkflowToken, String> {

    QuringWorkflowToken save(QuringWorkflowToken token);

    Optional<QuringWorkflowToken> findById(String tokenHash);

    @Query("SELECT t FROM QuringWorkflowToken t WHERE t.sessionId = :sessionId AND t.ownerInstance = :instanceId"
            + " AND t.ownerBootId = :bootId AND t.expiresAt > :now")
    List<QuringWorkflowToken> heldBy(@Param("sessionId") String sessionId, @Param("instanceId") String instanceId,
                                     @Param("bootId") String bootId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE QuringWorkflowToken t SET t.ownerInstance = :instanceId, t.ownerBootId = :bootId"
            + " WHERE t.tokenHash = :hash AND t.ownerInstance = :fromInstance AND t.ownerBootId = :fromBoot")
    int moveTo(@Param("hash") String tokenHash, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
               @Param("fromInstance") String fromInstance, @Param("fromBoot") String fromBoot);

    @Modifying
    @Query("DELETE FROM QuringWorkflowToken t WHERE t.workflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);

    @Modifying
    @Query("DELETE FROM QuringWorkflowToken t WHERE t.expiresAt <= :now")
    int deleteExpiredAt(@Param("now") LocalDateTime now);
}
