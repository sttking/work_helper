package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringLoginSessionRepository extends Repository<QuringLoginSession, String> {

    Optional<QuringLoginSession> findById(String id);

    List<QuringLoginSession> findByUserIdOrderByOpenedAtAscLoginSessionIdAsc(String userId);

    QuringLoginSession save(QuringLoginSession session);

    @Modifying
    @Query("delete from QuringLoginSession s where s.loginSessionId = :id")
    int deleteById(@Param("id") String id);

    @Modifying
    @Query("delete from QuringLoginSession s where s.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

    /** 아직 끝나지 않았는데 {@code before} 전부터 쓰이지 않은 세션 — 쉬는 한도는 줄마다 달라 끝났는지는 부르는 쪽이 본다. */
    @Query("select s from QuringLoginSession s where s.endedAt is null and s.touchedAt < :before"
            + " order by s.touchedAt, s.loginSessionId")
    List<QuringLoginSession> findOpenTouchedBefore(@Param("before") LocalDateTime before, Pageable page);

    /** 아직 끝나지 않았을 때만 끝낸다 — 1 을 돌려받은 쪽 하나만 그 끝을 감사에 남긴다. */
    @Modifying
    @Query("update QuringLoginSession s set s.endedAt = :now, s.ending = :ending"
            + " where s.loginSessionId = :id and s.endedAt is null")
    int endIfOpen(@Param("id") String id, @Param("ending") String ending, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from QuringLoginSession s where s.touchedAt < :before")
    int deleteTouchedBefore(@Param("before") LocalDateTime before);
}
