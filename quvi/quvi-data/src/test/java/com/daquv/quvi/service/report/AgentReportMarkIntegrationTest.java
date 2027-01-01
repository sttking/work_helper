package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;

/**
 * Purpose: invariant — 알림에 실을 수 있는 보고서는 보내는 사람의 것이고 그 Universe 의 것이며 에이전트가 저장한 것뿐이다. 에이전트가
 * 덮어쓸 앞 보고서는 같은 Trigger 가 마지막으로 저장한 것이다.
 *
 * Rule: CR-I30
 */
class AgentReportMarkIntegrationTest extends BaseIntegrationTest {

    private static final String OWNER = "agent-owner";
    private static final String FIRST = "agent-first";

    @Autowired private AgentReportService agentReports;
    @Autowired private ReportAgentMark agentMark;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @BeforeEach
    void standInUniverse() {
        stand(OWNER, 1L);
        stand(FIRST, 1L);
        stand("agent-outsider", 2L);
    }

    @Test
    void onlyAReportAnAgentSavedCanGoInANotification() {
        Long mine = report(OWNER, 1L);
        Long someoneElses = report(FIRST, 1L);
        Long otherUniverse = report(OWNER, 2L);
        agentMark.mark(someoneElses, null);
        agentMark.mark(otherUniverse, null);

        assertThatThrownBy(() -> agentReports.requireShareable(OWNER, 1L, mine)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> agentReports.requireShareable(OWNER, 1L, someoneElses)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> agentReports.requireShareable(OWNER, 1L, otherUniverse)).isInstanceOf(BusinessException.class);

        agentMark.mark(mine, null);
        assertThat(agentReports.requireShareable(OWNER, 1L, mine).url()).endsWith("/report/" + mine);
    }

    @Test
    void aTriggersPreviousReportIsTheLatestOneItSaved_andNoOtherTriggersNorAPersons() {
        Long first = report(OWNER, 1L);
        Long latest = report(OWNER, 1L);
        Long otherTrigger = report(OWNER, 1L);
        Long byAPerson = report(OWNER, 1L);
        agentMark.mark(first, "trigger-a");
        agentMark.mark(latest, "trigger-a");
        agentMark.mark(otherTrigger, "trigger-b");

        assertThat(agentMark.latestOf("trigger-a")).isEqualTo(latest);
        assertThat(agentMark.latestOf("trigger-b")).isEqualTo(otherTrigger);
        assertThat(agentMark.latestOf("trigger-none")).isNull();
        assertThat(agentMark.latestOf(null)).isNull();
        assertThat(agentMark.isMarked(byAPerson)).isFalse();
    }

    private void stand(String userId, Long universeId) {
        User user = userRepository.findLive(userId).orElseGet(() -> {
            User created = userRepository.saveAndFlush(User.builder().userId(userId).userPwd("pw").userNm(userId).build());
            UserFixtures.grant(userRoleRepository, userId, Set.<QuviRole>of());
            return created;
        });
        user.assignUniverse(universeId);
        userRepository.saveAndFlush(user);
    }

    private Long report(String owner, Long universeId) {
        return reportRepository.save(Report.builder().userId(owner).universeId(universeId).title("r").build()).getReportId();
    }
}
