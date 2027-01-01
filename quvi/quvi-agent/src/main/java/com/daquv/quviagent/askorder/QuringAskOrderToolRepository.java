package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskOrderToolRepository extends Repository<QuringAskOrderTool, QuringAskOrderTool.Key> {

    @Query("select x from QuringAskOrderTool x where x.orderId = :orderId order by x.toolNo")
    List<QuringAskOrderTool> findByOrderId(@Param("orderId") Long orderId);

    QuringAskOrderTool save(QuringAskOrderTool row);

    @Modifying
    @Query("delete from QuringAskOrderTool x where x.orderId = :orderId")
    int deleteByOrderId(@Param("orderId") Long orderId);
}
