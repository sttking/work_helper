package com.daquv.quviagent.account;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import com.daquv.quviagent.support.InsertedRow;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 브라우저 로그인 하나 — quvi-data 의 줄이라 web_quvi 의 로그인과 한 계정의 동시 수를 함께 센다. {@code touchedAt} 이 {@code idleSeconds}
 * 보다 오래됐거나 {@code endedAt} 이 차면 끝난 세션이다. {@code ending} 가운데 quvi-data 가 읽는 것은 {@link #PUSHED_OUT} 하나다.
 *
 * <p>불변식: quring 이 연 줄의 id 는 UUID 8판이고 web_quvi 의 것은 4판이다({@link #openedByQuring}) — 표에 누가 열었는지 적을 칸이
 * 없다.
 */
@Entity
@Table(name = "quvi_login_session")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringLoginSession extends InsertedRow<String> {

    static final String PUSHED_OUT = "pushed_out";
    static final String TIMEOUT = "timeout";
    // 같은 브라우저의 새 로그인이 갈아 끼웠다 — 같은 사람이면 로그아웃이 아니다.
    static final String REPLACED = "replaced";
    static final String USER = "user";
    // 쓰인 시각은 두 문 모두 1분에 한 번만 옮긴다 — 그만큼 늦게 적힌 줄을 끝난 것으로 치지 않게 quvi-data 와 같은 여유를 둔다.
    static final Duration GRACE = Duration.ofMinutes(2);

    @Id
    @Column(name = "login_session_id", length = 36, nullable = false)
    private String loginSessionId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "opened_at", nullable = false)
    private LocalDateTime openedAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "touched_at", nullable = false)
    private LocalDateTime touchedAt;

    @Column(name = "idle_seconds", nullable = false)
    private Integer idleSeconds;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "ending", length = 30)
    private String ending;

    QuringLoginSession(String loginSessionId, String userId, LocalDateTime now, int idleSeconds) {
        this.loginSessionId = loginSessionId;
        this.userId = userId;
        this.openedAt = now;
        this.touchedAt = now;
        this.idleSeconds = idleSeconds;
    }

    // web_quvi 의 id 는 quvi-data 가 UUID.randomUUID()(4판)로 짓는다 — 8판(RFC 9562 의 자유판)은 quring 만 낸다.
    static String newId() {
        UUID random = UUID.randomUUID();
        long versionEight = (random.getMostSignificantBits() & ~0xF000L) | 0x8000L;
        return new UUID(versionEight, random.getLeastSignificantBits()).toString();
    }

    boolean openedByQuring() {
        return loginSessionId.length() == 36 && loginSessionId.charAt(14) == '8';
    }

    boolean liveAt(LocalDateTime now) {
        return endedAt == null && touchedAt.plusSeconds(idleSeconds).isAfter(now);
    }

    /** 끝난 표시는 없지만 쉬는 한도를 넘겼다 — 아직 아무도 그 끝을 남기지 않은 세션. */
    boolean timedOutAt(LocalDateTime now) {
        return endedAt == null && !liveAt(now);
    }

    /** 동시 수에 드는가 — quvi-data 가 세는 것과 같다. 다른 문이 연 세션은 이 여유가 지나야 끝났다고 본다. */
    boolean countsAt(LocalDateTime now) {
        return endedAt == null && !touchedAt.plusSeconds(idleSeconds).plus(GRACE).isBefore(now);
    }

    void touch(LocalDateTime now) {
        this.touchedAt = now;
    }

    @Override
    public String getId() {
        return loginSessionId;
    }
}
