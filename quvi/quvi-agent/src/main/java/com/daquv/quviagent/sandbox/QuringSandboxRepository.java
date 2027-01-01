package com.daquv.quviagent.sandbox;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface QuringSandboxRepository extends JpaRepository<QuringSandbox, String> {

    @Query("SELECT s FROM QuringSandbox s WHERE s.state = 'RUNNING' AND s.lastUsedAt < :before "
            + "AND (:instanceId IS NULL OR s.instanceId = :instanceId)")
    List<QuringSandbox> idle(@Param("before") LocalDateTime before, @Param("instanceId") String instanceId);

    @Query("SELECT s FROM QuringSandbox s WHERE s.state = 'STOPPED' AND s.stoppedAt < :before "
            + "AND (:instanceId IS NULL OR s.instanceId = :instanceId)")
    List<QuringSandbox> stoppedBefore(@Param("before") LocalDateTime before, @Param("instanceId") String instanceId);

    @Query("SELECT s FROM QuringSandbox s WHERE s.state = 'DISCARDING' "
            + "AND (:instanceId IS NULL OR s.instanceId = :instanceId)")
    List<QuringSandbox> discarding(@Param("instanceId") String instanceId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSandbox s SET s.lastUsedAt = :now WHERE s.sessionId = :id AND s.state = 'RUNNING' "
            + "AND (:instanceId IS NULL OR s.instanceId = :instanceId)")
    int use(@Param("id") String sessionId, @Param("instanceId") String instanceId, @Param("now") LocalDateTime now);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSandbox s SET s.state = 'STOPPED', s.stoppedAt = :now WHERE s.sessionId = :id "
            + "AND s.state = 'RUNNING' AND s.lastUsedAt < :before")
    int stopIdle(@Param("id") String sessionId, @Param("before") LocalDateTime before, @Param("now") LocalDateTime now);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSandbox s SET s.containerName = :name, s.image = :image, s.lastUsedAt = :now, "
            + "s.stoppedAt = NULL, s.state = CASE WHEN s.state IN ('RUNNING', 'STOPPED') THEN 'RUNNING' ELSE s.state END "
            + "WHERE s.sessionId = :id")
    int running(@Param("id") String sessionId, @Param("name") String containerName, @Param("image") String image,
                @Param("now") LocalDateTime now);

    @Query("SELECT count(w) FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowStatus = 'running' "
            + "AND (:instanceId IS NULL OR w.ownerInstance <> :instanceId) AND EXISTS (SELECT 1 FROM QuringInstance i "
            + "WHERE i.instanceId = w.ownerInstance AND i.bootId = w.ownerBootId "
            + "AND i.seenAt >= current_timestamp - (:staleSeconds) second)")
    long turnsElsewhere(@Param("id") String sessionId, @Param("instanceId") String instanceId,
                        @Param("staleSeconds") long staleSeconds);
}
