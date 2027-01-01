package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 일괄 승격·거절·비활성은 요청이 실어 온 id 중 호출자 Universe 의 라벨만 바꾼다.
 * 남의 Universe 의 id 는 없는 id 처럼 건너뛰고, 그쪽에는 이력도 남지 않는다.
 *
 * Rule: CL-I10
 */
class ColumnLabelBulkScopeTest extends BaseIntegrationTest {

    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private ColumnLabelHistoryRepository historyRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long mine;
    private Long theirs;

    @BeforeEach
    void setUp() {
        mine = universeRepository.save(Universe.builder().name("cl-bulk-mine").build()).getUniverseId();
        theirs = universeRepository.save(Universe.builder().name("cl-bulk-theirs").build()).getUniverseId();
        User operator = userRepository.save(UserFixtures.createUser("cl-bulk-operator"));
        UserFixtures.grant(userRoleRepository, operator.getUserId(), UserFixtures.OPERATOR_ROLES);
        operator.assignUniverse(mine);
        userRepository.save(operator);
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void bulkApproveTouchesOnlyTheCallersUniverse() {
        Long own = label(mine, PromptStatus.PENDING);
        Long foreign = label(theirs, PromptStatus.PENDING);

        assertThat(managementService.bulkApprove(List.of(own, foreign))).isEqualTo(1);

        assertThat(status(own)).isEqualTo(PromptStatus.ACTIVE);
        assertThat(status(foreign)).isEqualTo(PromptStatus.PENDING);
        assertThat(historyRepository.findByUniverseId(theirs)).isEmpty();
    }

    @Test
    void bulkRejectAndDeactivateSkipAnotherUniversesRows() {
        Long foreign = label(theirs, PromptStatus.ACTIVE);

        assertThat(managementService.bulkReject(List.of(foreign))).isZero();
        assertThat(managementService.bulkDeactivate(List.of(foreign))).isZero();

        assertThat(status(foreign)).isEqualTo(PromptStatus.ACTIVE);
        assertThat(historyRepository.findByUniverseId(theirs)).isEmpty();
    }

    private Long label(Long universeId, PromptStatus status) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName("amt_" + universeId + "_" + status).label("금액").displayType("integer")
                .universeId(universeId).status(status).build()).getId();
    }

    private PromptStatus status(Long id) {
        return columnLabelRepository.findById(id).orElseThrow().getStatus();
    }
}
