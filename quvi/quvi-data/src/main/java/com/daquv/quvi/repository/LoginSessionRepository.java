package com.daquv.quvi.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.LoginSession;

public interface LoginSessionRepository extends JpaRepository<LoginSession, String> {

    List<LoginSession> findByUserIdOrderByOpenedAtAscLoginSessionIdAsc(String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM LoginSession s WHERE s.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM LoginSession s WHERE s.touchedAt < :cutoff")
    int deleteTouchedBefore(@Param("cutoff") LocalDateTime cutoff);
}
