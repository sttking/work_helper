package com.daquv.quviagent.askorder;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskPersonRepository extends Repository<QuringAskPerson, QuringAskPerson.Key> {

    QuringAskPerson save(QuringAskPerson person);

    @Query("select p from QuringAskPerson p where p.askId = :askId order by p.stepNo, p.userId")
    List<QuringAskPerson> findByAskId(@Param("askId") Long askId);

    @Query("select count(p) from QuringAskPerson p, QuringAsk a where a.askId = p.askId and a.orderId = :orderId"
            + " and p.userId = :userId and p.askedAt > :since")
    long askedSince(@Param("orderId") Long orderId, @Param("userId") String userId, @Param("since") LocalDateTime since);

    /** 물은 사람만 넘길 수 있다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAskPerson p set p.status = 'passed' where p.askId = :askId and p.userId = :userId"
            + " and p.status = 'asked'")
    int pass(@Param("askId") Long askId, @Param("userId") String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAskPerson p set p.turnedAwayAt = :now where p.askId = :askId and p.userId = :userId"
            + " and p.status = 'asked' and p.turnedAwayAt is null")
    int turnAway(@Param("askId") Long askId, @Param("userId") String userId, @Param("now") LocalDateTime now);

    @Query("select p from QuringAskPerson p, QuringAsk a where a.askId = p.askId and a.status = 'open'"
            + " and p.status = 'asked' and p.cardSessionId is null order by p.askedAt, p.askId, p.userId")
    List<QuringAskPerson> withoutCard(Pageable page);

    /** 카드가 설 대화를 정한다 — 여러 인스턴스 가운데 1 을 받은 쪽의 것이 선다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAskPerson p set p.cardSessionId = :sessionId, p.cardAt = :at where p.askId = :askId"
            + " and p.userId = :userId and p.cardSessionId is null")
    int stand(@Param("askId") Long askId, @Param("userId") String userId, @Param("sessionId") String sessionId,
              @Param("at") LocalDateTime at);

    /** 자기가 누른 결정을 보내는 동안에는 그 카드가 그대로 서 있다. */
    @Query("select p from QuringAskPerson p, QuringAsk a where a.askId = p.askId"
            + " and (a.status = 'open' or a.status = 'deciding' and a.decidingBy = :userId)"
            + " and p.status = 'asked' and p.cardSessionId is not null and p.userId = :userId"
            + " order by p.cardAt, p.askId")
    List<QuringAskPerson> standing(@Param("userId") String userId);

    @Query("select p from QuringAskPerson p, QuringAsk a where a.askId = p.askId and a.status = 'answered'"
            + " and a.answeredBy = :userId and p.userId = :userId and p.cardSessionId is not null"
            + " order by a.closedAt desc, a.askId desc")
    List<QuringAskPerson> answered(@Param("userId") String userId, Pageable page);
}
