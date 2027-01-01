package com.daquv.quviagent.market;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface MarketProposalRepository extends Repository<MarketProposal, Long> {

    MarketProposal saveAndFlush(MarketProposal proposal);

    Optional<MarketProposal> findByItemIdAndNumber(Long itemId, Integer number);

    List<MarketProposal> findByItemIdOrderByNumberDesc(Long itemId);

    List<MarketProposal> findByState(MarketProposal.State state);

    @Query("SELECT MAX(p.number) FROM MarketProposal p WHERE p.itemId = :item")
    Integer lastNumber(@Param("item") Long itemId);
}
