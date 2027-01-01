package com.daquv.quviagent.sandbox;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 대화가 고른 프로필. 고르지 않은 대화는 줄이 없다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_sandbox_profile_choice")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSandboxProfileChoice {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "profile_id", length = 36, nullable = false)
    private String profileId;

    @Column(name = "chosen_at", nullable = false)
    private LocalDateTime chosenAt;

    QuringSandboxProfileChoice(String sessionId, String profileId, LocalDateTime chosenAt) {
        this.sessionId = sessionId;
        this.profileId = profileId;
        this.chosenAt = chosenAt;
    }
}
