package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskOrderStepRepository extends Repository<QuringAskOrderStep, QuringAskOrderStep.Key> {

    @Query("select x from QuringAskOrderStep x where x.orderId = :orderId order by x.stepNo")
    List<QuringAskOrderStep> findByOrderId(@Param("orderId") Long orderId);

    QuringAskOrderStep save(QuringAskOrderStep row);

    @Modifying
    @Query("delete from QuringAskOrderStep x where x.orderId = :orderId")
    int deleteByOrderId(@Param("orderId") Long orderId);
}
