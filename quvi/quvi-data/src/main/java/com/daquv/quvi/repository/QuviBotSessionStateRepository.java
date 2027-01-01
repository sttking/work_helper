package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QuviBotSessionState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface QuviBotSessionStateRepository extends JpaRepository<QuviBotSessionState, String> {

    List<QuviBotSessionState> findBySessionIdIn(Collection<String> sessionIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuviBotSessionState s WHERE s.sessionId IN :sessionIds")
    int deleteBySessionIds(@Param("sessionIds") Collection<String> sessionIds);
}
