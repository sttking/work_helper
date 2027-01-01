package com.daquv.quviagent.askorder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 상태를 옮기는 문장은 모두 열려 있을 것을 조건으로 건다 — 여러 인스턴스 가운데 1 을 받은 쪽만 옮긴다. */
interface QuringAskRepository extends Repository<QuringAsk, Long> {

    Optional<QuringAsk> findById(Long askId);

    QuringAsk saveAndFlush(QuringAsk ask);

    @Query("select a from QuringAsk a where a.openKey = :openKey and a.status in ('open', 'deciding')")
    Optional<QuringAsk> findOpen(@Param("openKey") String openKey);

    @Query("select a.askId from QuringAsk a where a.status = 'open' and a.nextAt <= :now order by a.nextAt, a.askId")
    List<Long> due(@Param("now") LocalDateTime now, Pageable page);

    /** 다음 단계로 넘길 차례를 가져간다. 트랜잭션이 끝날 때까지 줄을 잡아 답과 겹치지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.nextAt = null where a.askId = :askId and a.status = 'open' and a.nextAt <= :now")
    int claimDue(@Param("askId") Long askId, @Param("now") LocalDateTime now);

    /** 열려 있으면 트랜잭션이 끝날 때까지 줄을 잡는다 — 같은 Ask 를 넘기는 일과 닫는 일이 차례로 돈다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.status = 'open' where a.askId = :askId and a.status = 'open'")
    int hold(@Param("askId") Long askId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.status = :status, a.answeredBy = :by, a.closedAt = :now, a.nextAt = null,"
            + " a.openKey = :closedKey where a.askId = :askId and a.status = 'open'")
    int close(@Param("askId") Long askId, @Param("status") String status, @Param("by") String by,
              @Param("closedKey") String closedKey, @Param("now") LocalDateTime now);

    /** 누른 결정을 서버에 보낼 자리를 잡는다 — 보내는 동안 다른 답도 넘김도 없다. 넘길 때는 그대로 둬, 다시 열리면 그때 넘긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.status = 'deciding', a.decidingBy = :by, a.decidingAt = :now"
            + " where a.askId = :askId and a.status = 'open'")
    int decide(@Param("askId") Long askId, @Param("by") String by, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.status = 'open', a.decidingBy = null, a.decidingAt = null"
            + " where a.askId = :askId and a.status = 'deciding' and a.decidingBy = :by")
    int reopen(@Param("askId") Long askId, @Param("by") String by);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAsk a set a.status = :status, a.answeredBy = :by, a.closedAt = :now, a.nextAt = null,"
            + " a.openKey = :closedKey where a.askId = :askId and a.status = 'deciding' and a.decidingBy = :by")
    int closeDeciding(@Param("askId") Long askId, @Param("status") String status, @Param("by") String by,
                      @Param("closedKey") String closedKey, @Param("now") LocalDateTime now);

    @Query("select a from QuringAsk a where a.status = 'deciding' and a.decidingAt <= :before order by a.decidingAt")
    List<QuringAsk> cutOff(@Param("before") LocalDateTime before, Pageable page);

    @Query("select a.askId from QuringAsk a where a.sessionId = :sessionId and a.askerId = :asker"
            + " and a.status = 'open' order by a.createdAt, a.askId")
    List<Long> openIn(@Param("sessionId") String sessionId, @Param("asker") String asker);

    /** 아직 다음 사람에게 넘어갈 수 있는 것만 센다 — 모두에게 묻고 답이 없는 것은 끝나지 않아도 자리를 차지하지 않는다. */
    @Query("select count(a) from QuringAsk a where a.orderId = :orderId and a.status in ('open', 'deciding')"
            + " and a.unansweredAt is null")
    long underWay(@Param("orderId") Long orderId);

    @Query("select a.askId from QuringAsk a where a.orderId = :orderId and a.status = 'open'")
    List<Long> openOf(@Param("orderId") Long orderId);
}
