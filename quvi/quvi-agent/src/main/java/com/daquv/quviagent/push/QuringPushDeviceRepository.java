package com.daquv.quviagent.push;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringPushDeviceRepository extends Repository<QuringPushDevice, String> {

    Optional<QuringPushDevice> findById(String deviceId);

    QuringPushDevice save(QuringPushDevice device);

    // web_quvi 에서 바꾼 비밀번호는 quring 에 알려지지 않는다 — 계정 줄의 값이 등록할 때와 다르면 그 등록은 끝난 것이다.
    String SAME_PASSWORD = " AND NOT EXISTS (SELECT 1 FROM QuringUser u WHERE u.userId = d.userId AND u.passwordChangedAt IS NOT NULL"
            + " AND (d.passwordChangedAt IS NULL OR d.passwordChangedAt <> u.passwordChangedAt))";

    @Query("SELECT u.passwordChangedAt FROM QuringUser u WHERE u.userId = :person")
    Optional<LocalDateTime> passwordChangedAt(@Param("person") String person);

    // 밀려난 로그인은 quvi-data 도 끝내므로 끝나는 순간에 지우는 것만으로는 모자라다. 쉬다 끝난(timeout) 로그인은 사람이 로그아웃한 것이
    // 아니라서 남는다.
    @Query("SELECT d FROM QuringPushDevice d WHERE d.userId = :person AND d.seenAt > :since AND NOT EXISTS ("
            + "SELECT 1 FROM QuringLoginSession l WHERE l.loginSessionId = d.loginSessionId AND l.endedAt IS NOT NULL"
            + " AND l.ending <> 'timeout')" + SAME_PASSWORD + " ORDER BY d.createdAt, d.deviceId")
    List<QuringPushDevice> reachable(@Param("person") String person, @Param("since") LocalDateTime since);

    @Query("SELECT d FROM QuringPushDevice d WHERE d.deviceId IN :ids AND d.seenAt > :since AND NOT EXISTS ("
            + "SELECT 1 FROM QuringLoginSession l WHERE l.loginSessionId = d.loginSessionId AND l.endedAt IS NOT NULL"
            + " AND l.ending <> 'timeout')" + SAME_PASSWORD)
    List<QuringPushDevice> stillOf(@Param("ids") Collection<String> ids, @Param("since") LocalDateTime since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringPushDevice d SET d.linkedAt = :at WHERE d.deviceId = :id")
    int linked(@Param("id") String deviceId, @Param("at") LocalDateTime at);

    @Query("SELECT DISTINCT d.userId FROM QuringPushDevice d WHERE d.noticeStatus = 'on' AND d.seenAt > :since")
    List<String> people(@Param("since") LocalDateTime since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushDevice d WHERE d.deviceId = :id")
    int remove(@Param("id") String deviceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushDevice d WHERE d.loginSessionId = :id")
    int removeOfLogin(@Param("id") String loginSessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushDevice d WHERE d.userId = :person")
    int removeOfPerson(@Param("person") String person);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushDevice d WHERE d.seenAt < :before")
    int removeUnseenSince(@Param("before") LocalDateTime before);
}
