package com.daquv.quviagent.market;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

interface MarketRevisionRepository extends Repository<MarketRevision, Long> {

    MarketRevision saveAndFlush(MarketRevision revision);

    Optional<MarketRevision> findByItemIdAndRevision(Long itemId, Integer revision);

    List<MarketRevision> findByItemIdOrderByRevisionDesc(Long itemId);

    List<MarketRevision> findByItemIdIn(Collection<Long> itemIds);
}
