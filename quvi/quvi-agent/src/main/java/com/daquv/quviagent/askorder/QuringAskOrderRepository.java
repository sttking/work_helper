package com.daquv.quviagent.askorder;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskOrderRepository extends Repository<QuringAskOrder, Long> {

    @Query("select o from QuringAskOrder o order by o.name")
    List<QuringAskOrder> findAllByName();

    Optional<QuringAskOrder> findById(Long orderId);

    QuringAskOrder saveAndFlush(QuringAskOrder order);

    /** 읽은 번호가 그대로인 줄만 하나 올린다 — 0 이면 그 사이 누가 바꿨거나 지웠다. 끝날 때까지 줄을 잡아 단계도 한 사람만 고친다. */
    @Modifying(clearAutomatically = true)
    @Query("update QuringAskOrder o set o.revision = o.revision + 1 where o.orderId = :orderId and o.revision = :read")
    int claim(@Param("orderId") Long orderId, @Param("read") long read);

    /** 트랜잭션이 끝날 때까지 줄을 잡는다 — 열린 수를 세고 새로 묻는 일이 한 번에 하나만 돈다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update QuringAskOrder o set o.revision = o.revision where o.orderId = :orderId")
    int hold(@Param("orderId") Long orderId);

    @Modifying
    @Query("delete from QuringAskOrder o where o.orderId = :orderId and o.revision = :read")
    int delete(@Param("orderId") Long orderId, @Param("read") long read);
}
