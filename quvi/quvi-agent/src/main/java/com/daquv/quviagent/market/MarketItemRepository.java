package com.daquv.quviagent.market;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface MarketItemRepository extends Repository<MarketItem, Long> {

    MarketItem saveAndFlush(MarketItem item);

    Optional<MarketItem> findById(Long itemId);

    /** 그 항목의 쓰기를 이 트랜잭션이 끝날 때까지 줄 세운다 — 배포의 다른 서버에서 온 쓰기도 기다린다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM MarketItem i WHERE i.itemId = :id")
    Optional<MarketItem> lockById(@Param("id") Long itemId);

    List<MarketItem> findByTakenDownAtIsNullOrderByCreatedAtAscItemIdAsc();

    Optional<MarketItem> findByKindAndNameKey(MarketKind kind, String nameKey);

    List<MarketItem> findByMaintainer(String maintainer);

    // 줄이 아니라 id 만 — 줄을 먼저 읽으면 뒤이은 lockById 가 영속성 컨텍스트의 옛 값을 돌려준다.
    @Query("SELECT i.itemId FROM MarketItem i WHERE i.offeredTo = :user ORDER BY i.itemId")
    List<Long> idsOfferedTo(@Param("user") String userId);
}
