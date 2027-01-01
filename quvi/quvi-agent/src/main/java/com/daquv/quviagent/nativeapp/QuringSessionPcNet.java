package com.daquv.quviagent.nativeapp;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** PC 경유 네트워크를 켠 대화. 끈 대화는 줄이 없다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_session_pc_net")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSessionPcNet {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "turned_on_at", nullable = false)
    private LocalDateTime turnedOnAt;

    QuringSessionPcNet(String sessionId, LocalDateTime turnedOnAt) {
        this.sessionId = sessionId;
        this.turnedOnAt = turnedOnAt;
    }
}
