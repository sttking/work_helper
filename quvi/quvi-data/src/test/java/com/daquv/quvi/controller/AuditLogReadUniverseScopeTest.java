package com.daquv.quvi.controller;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.audit.AuditLogRowDto;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Universe Admin 은 행위자나 대상이 자기 Universe 의 사람인 Audit Log 줄만 읽는다. 공통 입구가 남긴
 *          사람에 대한 조작(역할 부여·삭제 등)도 그 사람이 대상이라 범위에 든다. 다른 Universe 사람의 로그인·조작과 등록되지
 *          않은 행위자의 줄은 보이지 않고, 갈래별 건수도 같은 범위로 센다. 자기 Universe 를 모르는 Universe Admin 은 아무것도
 *          못 본다. Auditor·System Admin·Access Admin 은 배포 전체를 읽는다. 줄과 건수를 따로 읽어도 같은 범위이고, 따로 읽은
 *          줄 수가 함께 읽은 줄 수와 같다.
 *
 * Rule: AU-C4
 */
class AuditLogReadUniverseScopeTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 Universe — 행은 시험 transaction 과 함께 걷힌다.
    private static final long MINE = 987_650_001L;
    private static final long THEIRS = 987_650_002L;

    private static final String ADMIN = "aus-admin";
    private static final String COLLEAGUE = "aus-colleague";
    private static final String STRANGER = "aus-stranger";
    private static final String LOST_ADMIN = "aus-lost-admin";

    @Autowired private AuditLogController controller;
    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditTargetNamer targetNamer;

    private String actionPrefix;

    @BeforeEach
    void twoUniverses() {
        userRepository.save(userIn(ADMIN, MINE));
        userRepository.save(userIn(COLLEAGUE, MINE));
        userRepository.save(userIn(STRANGER, THEIRS));
        userRepository.save(userIn(LOST_ADMIN, null));
        actionPrefix = "aus-" + System.nanoTime() + ".";
        line(COLLEAGUE, "colleague-wrote", true);
        line(STRANGER, "stranger-wrote", true);
        line(STRANGER, "stranger-blocked", false);
        line("access-admin-elsewhere", COLLEAGUE, true);
        line("access-admin-elsewhere", entranceTargetOf("/users/" + COLLEAGUE + "/roles"), true);
        line("access-admin-elsewhere", entranceTargetOf("/users/" + STRANGER + "/delete"), true);
        line("prospector", "unregistered-actor", true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aUniverseAdminReadsOnlyLinesOfItsOwnUniversePeople() {
        actAs(ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        Map<String, Object> body = read();

        assertThat(targets(body)).containsExactlyInAnyOrder("colleague-wrote", COLLEAGUE, COLLEAGUE);
        assertThat(body.get("totalElements")).isEqualTo(3L);
        assertThat(body.get("blockedCount")).isEqualTo(0L);
    }

    @Test
    void aUniverseAdminWithNoUniverseReadsNothing() {
        actAs(LOST_ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        assertThat(targets(read())).isEmpty();
    }

    @Test
    void deploymentWideReadersAndTheAuditorReadEveryLine() {
        for (Set<QuviRole> roles : List.of(Set.of(QuviRole.AUDITOR), Set.of(QuviRole.SYSTEM_ADMIN),
                Set.of(QuviRole.ACCESS_ADMIN), Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.AUDITOR))) {
            actAs(ADMIN, roles);

            assertThat(targets(read())).as("%s", roles).hasSize(7);
        }
    }

    @Test
    void readingLinesAndCountsApartKeepsTheSameRangeAndTotal() {
        actAs(ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        Map<String, Object> rows = read("rows");
        Map<String, Object> counts = read("counts");

        assertThat(targets(rows)).containsExactlyInAnyOrder("colleague-wrote", COLLEAGUE, COLLEAGUE);
        assertThat(rows).doesNotContainKeys("totalElements", "actionKindCounts");
        assertThat(counts).doesNotContainKey("rows");
        assertThat(counts.get("totalElements")).isEqualTo(3L);
        assertThat(counts.get("totalPages")).isEqualTo(1);
        assertThat(counts.get("blockedCount")).isEqualTo(0L);
    }

    private Map<String, Object> read() {
        return read(null);
    }

    private Map<String, Object> read(String part) {
        return controller.read(null, null, null, null, null, null, actionPrefix, null, null, null, null, null, 0, 50, part).getBody().getData();
    }

    @SuppressWarnings("unchecked")
    private static List<String> targets(Map<String, Object> body) {
        return ((List<AuditLogRowDto>) body.get("rows")).stream().map(AuditLogRowDto::target).toList();
    }

    // 공통 입구가 사람에 대한 조작에 다는 대상 — 입구는 context-path 를 뗀 경로로 이름을 찾는다.
    private String entranceTargetOf(String path) {
        return targetNamer.nameOf(path, null).orElse("/v3" + path);
    }

    private void line(String actor, String target, boolean allowed) {
        auditLogRepository.save(AuditLog.builder()
                .actor(actor).action(actionPrefix + "write").target(target).allowed(allowed).build());
    }

    private void actAs(String userId, Set<QuviRole> roles) {
        UserFixtures.setAuthentication(userRepository.findLive(userId).orElseThrow(), roles);
    }

    private static User userIn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userPwd("").userNm(userId).build();
        user.assignUniverse(universeId);
        return user;
    }
}
