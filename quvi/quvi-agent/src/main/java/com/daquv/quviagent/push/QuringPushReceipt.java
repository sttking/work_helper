package com.daquv.quviagent.push;

import com.daquv.quviagent.storedvalue.StoredCodes;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 휴대폰 하나가 알림 하나를 받았다는 답 — 그 휴대폰에 다시 보내지 않는다. */
@Entity
@Table(name = "quring_push_receipt")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
class QuringPushReceipt implements Persistable<String> {

    /** 알림과 휴대폰의 SHA-256. */
    @Id
    @Column(name = "receipt_id", length = 64, nullable = false)
    private String receiptId;

    @Column(name = "notice_id", length = 64, nullable = false)
    private String noticeId;

    @Column(name = "device_id", length = 64, nullable = false)
    private String deviceId;

    @Column(name = "receipt_status", length = 16, nullable = false)
    @StoredCodes(value = {"shown", "front", "off"},
            unread = "시험 화면에 그대로 보인다")
    private String receiptStatus;

    @Column(name = "received_at", nullable = false)
    private long receivedAt;

    @Override
    public String getId() {
        return receiptId;
    }

    @Override
    public boolean isNew() {
        return true;
    }
}
