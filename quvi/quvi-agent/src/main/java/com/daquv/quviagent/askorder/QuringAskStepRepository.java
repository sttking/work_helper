package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAskStepRepository extends Repository<QuringAskStep, QuringAskStep.Key> {

    QuringAskStep save(QuringAskStep step);

    @Query("select s from QuringAskStep s where s.askId = :askId order by s.stepNo")
    List<QuringAskStep> findByAskId(@Param("askId") Long askId);
}
