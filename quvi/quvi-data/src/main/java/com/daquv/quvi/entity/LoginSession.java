package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * web UI 로그인 세션 하나 — 계정이 지금 몇 개를 쥐었는지 인스턴스를 가로질러 세는 기록. session 자체는 web_quvi 의 것이고 여기는 그
 * 그림자다: web_quvi 가 열 때 적고 끝날 때 지운다.
 *
 * <p>invariant: {@code endedAt} 이 찬 행은 더 세지 않는다 — web_quvi 가 끝을 알려 올 때까지 남는 것은 그 browser 의 다음 요청에
 * "밀려났다" 고 답해야 해서다.
 */
@Entity
@Table(name = "quvi_login_session")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoginSession {

    @Id
    @Column(name = "login_session_id", length = 36, nullable = false)
    private String loginSessionId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "opened_at", nullable = false)
    private LocalDateTime openedAt;

    /** 마지막으로 쓰인 것을 본 시각 — 매 요청이 아니라 {@code LoginSessionService} 의 간격마다 옮긴다. */
    @Column(name = "touched_at", nullable = false)
    private LocalDateTime touchedAt;

    /** 열 때 받은 유휴 시간. 이 시간 동안 쓰이지 않았으면 web_quvi 에서도 이미 끝났다. */
    @Column(name = "idle_seconds", nullable = false)
    private Integer idleSeconds;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "ending", length = 30)
    private String ending;
}
