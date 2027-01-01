package com.daquv.quviagent.credential;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 풀의 계정 한 줄 — 어느 오케스트레이터의 풀인지는 orchestrator 가 말한다(표 이름은 Claude 만 들던 때의 것이다). 시각은 UTC 벽시계다. 토큰은 봉인된 봉투로만 든다. */
@Entity
@Table(name = "quring_claude_account")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringClaudeAccount {

    @Id
    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "orchestrator", length = 16, nullable = false)
    private String orchestrator;

    @Column(name = "config_dir", length = 512, nullable = false)
    private String configDir;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "token_sealed", length = 2048)
    private String tokenSealed;

    @Column(name = "paused_at")
    private LocalDateTime pausedAt;

    @Column(name = "limited_until")
    private LocalDateTime limitedUntil;

    // 오케스트레이터가 마지막으로 알려 온 사용 창(Codex) — Claude 의 것은 읽어서 메모리에 둔다.
    @Column(name = "primary_percent")
    private Integer primaryPercent;

    @Column(name = "primary_reset_at")
    private LocalDateTime primaryResetAt;

    @Column(name = "primary_minutes")
    private Integer primaryMinutes;

    @Column(name = "primary_read_at")
    private LocalDateTime primaryReadAt;

    @Column(name = "secondary_percent")
    private Integer secondaryPercent;

    @Column(name = "secondary_reset_at")
    private LocalDateTime secondaryResetAt;

    @Column(name = "secondary_minutes")
    private Integer secondaryMinutes;

    @Column(name = "secondary_read_at")
    private LocalDateTime secondaryReadAt;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    QuringClaudeAccount(String name, String orchestrator, String configDir, String tokenSealed, String createdBy,
                        LocalDateTime createdAt) {
        this.name = name;
        this.orchestrator = orchestrator;
        this.configDir = configDir;
        this.tokenSealed = tokenSealed;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }
}
