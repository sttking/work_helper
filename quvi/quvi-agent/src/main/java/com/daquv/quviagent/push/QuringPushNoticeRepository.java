package com.daquv.quviagent.push;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringPushNoticeRepository extends Repository<QuringPushNotice, String> {

    boolean existsById(String noticeId);

    QuringPushNotice save(QuringPushNotice notice);

    @Query("SELECT n FROM QuringPushNotice n WHERE n.userId IN :people AND n.expiresAt > :now AND n.noticeKind <> 'none'"
            + " ORDER BY n.noticedAt, n.noticeId")
    List<QuringPushNotice> pending(@Param("people") Collection<String> people, @Param("now") long now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushNotice n WHERE n.noticedAt < :before")
    int removeBefore(@Param("before") long before);
}
