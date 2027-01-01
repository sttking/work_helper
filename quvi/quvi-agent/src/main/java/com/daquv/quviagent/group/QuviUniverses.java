package com.daquv.quviagent.group;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 첫 기동이 quvi-data 의 Universe 를 읽는 자리 — 한 번, Universe 의 id·이름·Assignment Condition 과, 옮기지 않는 옛 설정이 있던
 * Universe 의 개수만 읽는다(PID-A1). quring 은 quvi-data 의 Universe 표를 쓰지 않는다.
 *
 * <p>트랩: 여기 말고 quvi-data 의 Universe 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가 허락한 파일만 읽는다.
 * 해체 중(DELETING)인 Universe 는 빼고 읽는다: 사라지는 Universe 에 사람을 모으지 않는다.
 */
@Component
class QuviUniverses {

    /** @param assignmentCondition 없으면 null */
    record Universe(Long id, String name, String assignmentCondition) {
    }

    private static final String READ = "SELECT u.universe_id, u.name, c.assignment_condition FROM quvi_universe u"
            + " LEFT JOIN quvi_universe_config c ON c.universe_id = u.universe_id"
            + " WHERE u.status IS NULL OR u.status <> 'DELETING' ORDER BY u.universe_id";

    /** 값이 아니라 개수만 — 로그에 이름·id·값이 나가지 않게 읽는 자리에서부터 개수로 줄인다. */
    record Unmoved(int prospectorOn, int triggerLimitsSet) {
        boolean any() {
            return prospectorOn > 0 || triggerLimitsSet > 0;
        }
    }

    // 켬이 null 이면 꺼짐이고 한도 칸이 null 이면 걸지 않는다 — 비어 있지 않은 것이 곧 옛 설정을 둔 Universe 다.
    private static final String COUNT_UNMOVED = "SELECT"
            + " COUNT(CASE WHEN c.prospector_enabled >= 1 THEN 1 END),"
            + " COUNT(CASE WHEN c.trigger_min_cron_interval_minutes IS NOT NULL"
            + " OR c.trigger_api_min_interval_seconds IS NOT NULL OR c.trigger_api_max_per_hour IS NOT NULL THEN 1 END)"
            + " FROM quvi_universe u JOIN quvi_universe_config c ON c.universe_id = u.universe_id"
            + " WHERE u.status IS NULL OR u.status <> 'DELETING'";

    private final JdbcTemplate jdbc;

    QuviUniverses(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Universe> read() {
        return new ArrayList<>(jdbc.query(READ, (rs, i) -> new Universe(rs.getLong(1), rs.getString(2),
                rs.getString(3))));
    }

    Unmoved countUnmoved() {
        return jdbc.queryForObject(COUNT_UNMOVED, (rs, i) -> new Unmoved(rs.getInt(1), rs.getInt(2)));
    }
}
