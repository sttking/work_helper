package com.daquv.quviagent.toolscreen;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringToolScreenRepository extends Repository<QuringToolScreen, String> {

    QuringToolScreen saveAndFlush(QuringToolScreen screen);

    Optional<QuringToolScreen> findByServerNameAndToolName(String serverName, String toolName);

    List<QuringToolScreen> findAllByOrderByServerNameAscToolNameAsc();

    List<QuringToolScreen> findByDrawnVersionNoIsNotNull();

    List<QuringToolScreen> findByServerName(String serverName);

    long countByServerNameAndDrawnVersionNoIsNotNull(String serverName);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringToolScreen s SET s.versionNo = :version, s.drawnVersionNo = :drawn, s.failedAt = NULL"
            + " WHERE s.screenId = :id")
    int move(@Param("id") String screenId, @Param("version") Long versionNo, @Param("drawn") Long drawnVersionNo);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringToolScreen s SET s.drawnVersionNo = NULL, s.versionNo = :version, s.failedAt = NULL"
            + " WHERE s.screenId = :id")
    int takeDown(@Param("id") String screenId, @Param("version") Long versionNo);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringToolScreen s SET s.failedAt = :at WHERE s.serverName = :server AND s.toolName = :tool"
            + " AND s.drawnVersionNo = :version")
    int failed(@Param("server") String serverName, @Param("tool") String toolName, @Param("version") Long versionNo,
               @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringToolScreen s WHERE s.serverName = :server")
    int deleteByServer(@Param("server") String serverName);
}
