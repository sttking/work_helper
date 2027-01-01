package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 이미 받은 앱 호출의 확인 표 하나 — 기본 키가 "한 번만" 을 가른다. */
@Entity
@Table(name = "quring_app_confirmation_use")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppConfirmationUse extends InsertedRow<String> {

    @Id
    @Column(name = "confirmation_id", length = 64, nullable = false)
    private String confirmationId;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    QuringAppConfirmationUse(String confirmationId, LocalDateTime expiresAt) {
        this.confirmationId = confirmationId;
        this.expiresAt = expiresAt;
    }

    @Override
    public String getId() {
        return confirmationId;
    }
}
