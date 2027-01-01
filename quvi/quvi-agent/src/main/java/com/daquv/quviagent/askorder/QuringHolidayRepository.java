package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringHolidayRepository extends Repository<QuringHoliday, String> {

    @Query("select h from QuringHoliday h order by h.day")
    List<QuringHoliday> findAllByDay();

    QuringHoliday saveAndFlush(QuringHoliday row);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from QuringHoliday h where h.day = :day")
    int deleteByDay(@Param("day") String day);
}
