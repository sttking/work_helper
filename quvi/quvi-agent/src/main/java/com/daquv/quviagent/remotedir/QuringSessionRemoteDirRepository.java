package com.daquv.quviagent.remotedir;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface QuringSessionRemoteDirRepository extends JpaRepository<QuringSessionRemoteDir, QuringSessionRemoteDir.Key> {

    List<QuringSessionRemoteDir> findBySessionIdOrderByAttachedAtAscAliasAsc(String sessionId);

    void deleteBySessionId(String sessionId);

    /** {@code [host, dir, conversations, latest attachedAt]} over the person's own conversations that are not deleted. */
    @Query("SELECT r.host, r.dir, COUNT(r), MAX(r.attachedAt) FROM QuringSessionRemoteDir r, QuringSession s"
            + " WHERE s.sessionId = r.sessionId AND s.userId = :owner AND s.deletedAt IS NULL GROUP BY r.host, r.dir")
    List<Object[]> usesBy(@Param("owner") String owner);
}
