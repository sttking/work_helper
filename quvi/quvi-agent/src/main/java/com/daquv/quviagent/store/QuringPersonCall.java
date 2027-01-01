package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 에이전트가 사람을 부른 것 하나 — 말은 대화에 있고 여기에는 울렸는지만 있다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_person_call")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
class QuringPersonCall {

    @Id
    @Column(name = "call_id", length = 64, nullable = false)
    private String callId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "call_status", length = 16, nullable = false)
    @StoredCodes(value = {"open", "off", "watching", "rang", "quiet"},
            unread = "울리지 않은 부름으로 읽는다")
    private String callStatus;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "settled_at")
    private LocalDateTime settledAt;
}
