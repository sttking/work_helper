package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomContextChangeRepository extends Repository<QuringCustomContextChange, Long> {

    QuringCustomContextChange saveAndFlush(QuringCustomContextChange change);

    Optional<QuringCustomContextChange> findById(Long changeId);

    List<QuringCustomContextChange> findByStateOrderByRequestedAtAscChangeIdAsc(QuringCustomContextChange.State state);

    /** PENDING 인 줄만 결정한다 — 둘이 함께 눌러도 하나만 1 줄을 얻는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringCustomContextChange c SET c.state = :state, c.decidedBy = :by, c.decidedAt = :at "
            + "WHERE c.changeId = :id AND c.state = :from")
    int decide(@Param("id") Long id, @Param("from") QuringCustomContextChange.State from,
               @Param("state") QuringCustomContextChange.State state, @Param("by") String by,
               @Param("at") LocalDateTime at);

    /** 승인된 등록이 세운 항목을 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringCustomContextChange c SET c.itemId = :itemId WHERE c.changeId = :id")
    int placeItem(@Param("id") Long id, @Param("itemId") Long itemId);
}
