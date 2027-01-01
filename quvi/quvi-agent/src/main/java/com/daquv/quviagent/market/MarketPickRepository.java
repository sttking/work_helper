package com.daquv.quviagent.market;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface MarketPickRepository extends Repository<MarketPick, Long> {

    MarketPick saveAndFlush(MarketPick pick);

    void delete(MarketPick pick);

    Optional<MarketPick> findByItemIdAndUserId(Long itemId, String userId);

    List<MarketPick> findByUserIdOrderByPickedAtAscPickIdAsc(String userId);

    List<MarketPick> findByUserIdAndKindOrderByPickedAtAscPickIdAsc(String userId, MarketKind kind);

    List<MarketPick> findByItemId(Long itemId);

    boolean existsByKindAndAliasKey(MarketKind kind, String aliasKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM MarketPick p WHERE p.itemId = :item")
    int deleteByItem(@Param("item") Long itemId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM MarketPick p WHERE p.userId = :user")
    int deleteByUser(@Param("user") String userId);
}
