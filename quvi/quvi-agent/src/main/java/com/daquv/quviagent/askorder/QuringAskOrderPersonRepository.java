package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskOrderPersonRepository extends Repository<QuringAskOrderPerson, QuringAskOrderPerson.Key> {

    @Query("select x from QuringAskOrderPerson x where x.orderId = :orderId order by x.stepNo, x.personNo")
    List<QuringAskOrderPerson> findByOrderId(@Param("orderId") Long orderId);

    QuringAskOrderPerson save(QuringAskOrderPerson row);

    @Modifying
    @Query("delete from QuringAskOrderPerson x where x.orderId = :orderId")
    int deleteByOrderId(@Param("orderId") Long orderId);
}
