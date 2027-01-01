package com.daquv.quviagent.push;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringPushReceiptRepository extends Repository<QuringPushReceipt, String> {

    boolean existsById(String receiptId);

    QuringPushReceipt save(QuringPushReceipt receipt);

    @Query("SELECT r.noticeId FROM QuringPushReceipt r WHERE r.deviceId = :device")
    List<String> noticesOf(@Param("device") String deviceId);

    @Query("SELECT r FROM QuringPushReceipt r WHERE r.noticeId = :notice")
    List<QuringPushReceipt> ofNotice(@Param("notice") String noticeId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringPushReceipt r WHERE r.receivedAt < :before")
    int removeBefore(@Param("before") long before);
}
