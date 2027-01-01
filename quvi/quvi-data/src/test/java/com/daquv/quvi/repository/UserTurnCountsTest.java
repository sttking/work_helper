package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;

/**
 * Purpose: boundary — 비정상 조회 대시보드의 질의 수는 DB 의 묶음 조회가 센다. 사용자 거름과 사람의 질의 유형만 드는 거름이 조회 안에서 걸리고,
 * 시별 묶음의 년·월·일·시는 서버 시간대와 무관하게 KST 다 — 대시보드의 시간대 표는 이 값을 옮기지 않고 그대로 칸에 넣는다.
 */
class UserTurnCountsTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_072L;
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 10, 1, 0, 0);
    private static final LocalDateTime UNTIL = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @Autowired private WorkflowRepository workflows;

    private int seq;

    private void save(String user, String type, LocalDateTime at) {
        workflows.saveAndFlush(Workflow.builder().workflowId("utc-" + (seq++)).universeId(UNIVERSE).userId(user)
                .workflowType(type).workflowStart(at).workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void countsPerUserAndPerHourInTheDatabaseWithTheFiltersInTheQuery() {
        LocalDateTime tenOclock = LocalDateTime.of(2026, 10, 20, 10, 5);
        save("kim", null, tenOclock);
        save("kim", WorkflowType.NL2SQL, tenOclock.plusMinutes(30));
        LocalDateTime lastMinute = LocalDateTime.of(2026, 10, 31, 23, 59);
        save("kim", WorkflowType.NL2SQL, lastMinute);
        save("lee", WorkflowType.NL2SQL, tenOclock);
        save("lee", WorkflowType.QUVI_BOT, tenOclock);
        save("kim", WorkflowType.NL2SQL, UNTIL);
        save(null, WorkflowType.NL2SQL, tenOclock);

        Map<String, Long> perUser = workflows.countUserTurnsByUser(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, null).stream()
                .collect(Collectors.toMap(r -> (String) r[0], r -> ((Number) r[1]).longValue()));
        assertThat(perUser).containsOnly(Map.entry("kim", 3L), Map.entry("lee", 1L));
        assertThat(workflows.countUserTurnsByUser(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, "lee"))
                .extracting(r -> r[0]).containsExactly("lee");

        Map<LocalDateTime, Long> perHour = workflows.countUserTurnsByHour(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, "kim").stream()
                .collect(Collectors.toMap(r -> LocalDateTime.of(num(r[0]), num(r[1]), num(r[2]), num(r[3]), 0),
                        r -> ((Number) r[4]).longValue()));
        assertThat(perHour).containsOnly(Map.entry(kstHourOf(tenOclock), 2L), Map.entry(kstHourOf(lastMinute), 1L));
    }

    private static int num(Object n) {
        return ((Number) n).intValue();
    }

    private static LocalDateTime kstHourOf(LocalDateTime serverClock) {
        return serverClock.atZone(ZoneId.systemDefault()).withZoneSameInstant(KST).toLocalDateTime()
                .truncatedTo(ChronoUnit.HOURS);
    }
}
