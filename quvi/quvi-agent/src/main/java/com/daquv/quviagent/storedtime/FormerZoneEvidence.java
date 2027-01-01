package com.daquv.quviagent.storedtime;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.daquv.quviagent.support.QuviDataWallClock;

/**
 * 표시를 모르던 버전이 어느 시간대에서 돌았는지, DB 에 남은 것으로 본다. 로그인 한 번은 두 자리에 적힌다 — 로그인 세션의 연 때는 늘
 * quvi-data 의 벽시계이고, 같은 때의 감사 줄은 그 버전의 JVM 시간대를 탔다. 두 글자의 차가 그 시간대의 UTC 차를 드러낸다.
 */
final class FormerZoneEvidence {

    private static final int LOGINS = 20;
    private static final Duration SAME_MOMENT = Duration.ofSeconds(30);
    private static final int QUARTER_HOUR = 15 * 60;

    private record Login(String userId, LocalDateTime openedAt) {
    }

    /**
     * @param agreeing 그 시간대와 맞는 로그인의 수
     * @param other    맞지 않는 로그인이 가리키는 UTC 차. 없으면 null
     */
    record Verdict(int agreeing, ZoneOffset other) {
    }

    private FormerZoneEvidence() {
    }

    /**
     * {@code zone} 이 최근 로그인들과 어긋나면 그것들이 가리키는 UTC 차. 맞는 로그인이 하나라도 있거나 짝지을 것이 없으면 빈 값이다 —
     * 증거가 없는 것은 어긋난 것이 아니다.
     */
    static Optional<ZoneOffset> against(Connection conn, ZoneId zone) throws SQLException {
        Verdict verdict = verdict(conn, zone, LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE).plusDays(1));
        return verdict.agreeing() > 0 ? Optional.empty() : Optional.ofNullable(verdict.other());
    }

    /**
     * @param before quvi-data 의 벽시계 — 이보다 먼저 연 로그인만 본다
     */
    static Verdict verdict(Connection conn, ZoneId zone, LocalDateTime before) throws SQLException {
        int agreeing = 0;
        ZoneOffset other = null;
        for (Login login : recentLogins(conn, before)) {
            LocalDateTime utc = login.openedAt().atZone(QuviDataWallClock.QUVI_DATA_ZONE)
                    .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            boolean agrees = false;
            ZoneOffset pointed = null;
            for (LocalDateTime logged : loggedLogins(conn, login.userId(), utc)) {
                long shift = Duration.between(logged, utc).toSeconds();
                long offset = Math.round((double) shift / QUARTER_HOUR) * QUARTER_HOUR;
                if (Math.abs(shift - offset) > SAME_MOMENT.toSeconds()) {
                    continue;
                }
                agrees |= offset == zone.getRules().getOffset(utc).getTotalSeconds();
                pointed = pointed == null ? ZoneOffset.ofTotalSeconds((int) offset) : pointed;
            }
            if (agrees) {
                agreeing++;
            } else if (other == null) {
                other = pointed;
            }
        }
        return new Verdict(agreeing, other);
    }

    private static List<Login> recentLogins(Connection conn, LocalDateTime before) throws SQLException {
        List<Login> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT user_id, opened_at FROM quvi_login_session WHERE opened_at < ? ORDER BY opened_at DESC")) {
            ps.setMaxRows(LOGINS);
            ps.setObject(1, before);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Login(rs.getString(1), rs.getObject(2, LocalDateTime.class)));
                }
            }
        }
        return out;
    }

    // 세상의 UTC 차는 -12시간부터 +14시간까지다.
    private static List<LocalDateTime> loggedLogins(Connection conn, String userId, LocalDateTime utc) throws SQLException {
        List<LocalDateTime> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT logged_at FROM quring_audit_log"
                + " WHERE actor = ? AND verb = 'LOGIN' AND logged_at BETWEEN ? AND ?")) {
            ps.setString(1, userId);
            ps.setObject(2, utc.minusHours(14).minus(SAME_MOMENT));
            ps.setObject(3, utc.plusHours(12).plus(SAME_MOMENT));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getObject(1, LocalDateTime.class));
                }
            }
        }
        return out;
    }
}
