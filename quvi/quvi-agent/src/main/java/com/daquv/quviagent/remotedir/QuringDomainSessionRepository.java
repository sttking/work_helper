package com.daquv.quviagent.remotedir;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringDomainSessionRepository extends JpaRepository<QuringDomainSession, String> {

    @Query("select s.sessionId from QuringDomainSession s where s.startedAt < :before")
    List<String> startedBefore(@Param("before") LocalDateTime before);
}
