package com.daquv.quviagent.coordination;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedtime.DatabaseClock;
import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JavaType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 한 프로세스 앞 신호 한 줄. 받는 쪽이 꺼낼 때 지운다. */
@Entity
@Table(name = "quring_instance_message")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringInstanceMessage {

    @Id
    @Column(name = "message_id", length = 64, nullable = false)
    private String messageId;

    @Column(name = "instance_id", length = 64, nullable = false)
    private String instanceId;

    @Column(name = "boot_id", length = 64, nullable = false)
    private String bootId;

    @Column(name = "kind", length = 32, nullable = false)
    @StoredCodes(value = {},
            unread = "보내는 쪽이 정한다 — 받는 쪽은 모르는 종류를 버린다")
    private String kind;

    @Column(name = "payload", length = 512)
    private String payload;

    @Column(name = "created_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime createdAt;

    // 짧은 값만 싣는다 — quvi_instance_message 와 같은 열이라 있고 늘 0(거짓)이다.
    @Column(name = "payload_in_text_store", nullable = false)
    private int payloadInTextStore;
}
