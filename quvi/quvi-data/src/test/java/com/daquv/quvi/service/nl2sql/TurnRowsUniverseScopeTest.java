package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — turn 의 결과 행(page·내려받기)은 그 turn 의 실행 개요와 같은 범위 판정으로 열린다. Universe
 * Admin 은 그 turn 이 답한 Universe 에 서 있을 때만 남의 행을 읽고, 다른 Universe 의 Universe Admin 에게는 행 경로도
 * 닫혀 있다. System Admin 은 실행 개요처럼 어느 Universe 에 서 있든 행을 읽는다. 물은 사람도 결과 기록에 적힌 사람이
 * 아니라 turn 의 물은 사람이다 — 행도 Trace 와 같은 한 판정에 묻는다.
 *
 * Rule: AR-I1, TR-I7, TR-I22
 */
class TurnRowsUniverseScopeTest extends BaseIntegrationTest {

    private static final String WORKFLOW = "wf-rows-scope";
    private static final String OWNER = "u-rows-scope-owner";
    private static final List<ColumnHeader> N_COLS = List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private Nl2sqlResultRowsService rows;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long answered;
    private Long other;

    @BeforeEach
    void seed() {
        answered = universeRepository.save(Universe.builder().name("rows-scope-answered").build()).getUniverseId();
        other = universeRepository.save(Universe.builder().name("rows-scope-other").build()).getUniverseId();
        workflowRepository.save(Workflow.builder()
                .workflowId(WORKFLOW).userId(OWNER).universeId(answered)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storeTwoRows(WORKFLOW, OWNER);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 다른_Universe_의_admin_에게는_행도_내려받기도_닫혀_있다() {
        actAsAdminOf(other, "u-rows-scope-other-admin");

        assertThatThrownBy(() -> rows.page(WORKFLOW, 0, 0, 10)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        assertThatThrownBy(() -> rows.allRows(WORKFLOW, 0)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    @Test
    void 그_turn_이_답한_Universe_의_admin_은_행을_읽는다() {
        actAsAdminOf(answered, "u-rows-scope-admin");

        assertThat(rows.page(WORKFLOW, 0, 0, 10).getRows()).hasSize(2);
    }

    @Test
    void master_는_다른_Universe_에_서_있어도_행을_읽는다() {
        User master = UserFixtures.createUser("u-rows-scope-master");
        master.assignUniverse(other);
        master = userRepository.save(master);
        UserFixtures.grant(userRoleRepository, master.getUserId(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);

        assertThat(rows.page(WORKFLOW, 0, 0, 10).getRows()).hasSize(2);
    }

    @Test
    void 행을_누구에게_열지는_결과_기록이_아니라_turn_이_정한다() {
        String recordedAs = "wf-rows-scope-recorded-as";
        workflowRepository.save(Workflow.builder()
                .workflowId(recordedAs).userId(OWNER).universeId(answered)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storeTwoRows(recordedAs, "u-rows-scope-recorder");
        String turnGone = "wf-rows-scope-turn-gone";
        storeTwoRows(turnGone, OWNER);
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));

        assertThat(rows.page(recordedAs, 0, 0, 10).getRows()).hasSize(2);
        assertThatThrownBy(() -> rows.page(turnGone, 0, 0, 10)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));

        UserFixtures.setAuthentication(UserFixtures.createUser("u-rows-scope-recorder"));
        assertThatThrownBy(() -> rows.page(recordedAs, 0, 0, 10)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    private void storeTwoRows(String workflowId, String userId) {
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(),
                new SqlResult(N_COLS, List.<Object[]>of(new Object[]{1}, new Object[]{2})));
        item.setExecIndex(0);
        storage.saveItem(workflowId, userId, item);
        storage.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
    }

    private void actAsAdminOf(Long universeId, String userId) {
        User admin = UserFixtures.createUser(userId);
        admin.assignUniverse(universeId);
        UserFixtures.setAuthentication(userRepository.save(admin), UserFixtures.OPERATOR_ROLES);
        UserFixtures.grant(userRoleRepository, userId, UserFixtures.OPERATOR_ROLES);
    }
}
