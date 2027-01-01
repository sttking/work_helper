package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 turn 을 볼 수 있는 사람은 본인, 그리고 남의 turn 을 읽는 역할이 그 turn 이 답한 Universe 에 서 있을 때뿐이다.
 *          역할이 System Admin 이어도 다른 Universe 의 turn 은 닫혀 있고, 자기 Universe 를 모르는 운영자는 아무것도 못 본다.
 *          workflowId 로 묻는 자리에서 없는 turn 은 본인이라 적힌 사람에게도 열리지 않는다.
 *
 * Rule: TR-I22
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TurnAccessTest {

    private static final Long MINE = 5L;
    private static final Long OTHER = 6L;
    private static final Set<QuviRole> NO_ROLES = Set.of();
    private static final Set<QuviRole> SYSTEM_ADMIN = Set.of(QuviRole.SYSTEM_ADMIN);
    private static final Set<QuviRole> UNIVERSE_ADMIN = Set.of(QuviRole.UNIVERSE_ADMIN);

    @Mock private SettingService settingService;
    @Mock private TurnUniverseResolver turnUniverseResolver;
    @Mock private WorkflowRepository workflowRepository;

    private TurnAccess turnAccess;
    private Workflow someonesTurn;

    @BeforeEach
    void setUp() {
        turnAccess = new TurnAccess(settingService, turnUniverseResolver, workflowRepository);
        someonesTurn = Workflow.builder().workflowId("wf-1").userId("owner").build();
        when(turnUniverseResolver.universeOf(someonesTurn)).thenReturn(MINE);
        when(settingService.universeIdOf("viewer")).thenReturn(MINE);
    }

    @Test
    void theOwnerSeesTheirTurnWithoutAnyRole() {
        assertThat(turnAccess.canSee(someonesTurn, "owner", NO_ROLES)).isTrue();
    }

    @Test
    void anotherUserWithoutAReadingRoleDoesNot() {
        assertThat(turnAccess.canSee(someonesTurn, "viewer", NO_ROLES)).isFalse();
        assertThatThrownBy(() -> turnAccess.requireVisible(someonesTurn, "viewer", NO_ROLES))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anOperatorInTheTurnsUniverseSeesIt() {
        assertThat(turnAccess.canSee(someonesTurn, "viewer", UNIVERSE_ADMIN)).isTrue();
    }

    @Test
    void anOperatorStandingInAnotherUniverseDoesNot() {
        when(turnUniverseResolver.universeOf(someonesTurn)).thenReturn(OTHER);

        assertThat(turnAccess.canSee(someonesTurn, "viewer", UNIVERSE_ADMIN)).isFalse();
    }

    @Test
    void anOperatorWhoseUniverseIsUnknownSeesNothing() {
        when(settingService.universeIdOf("viewer")).thenReturn(null);

        assertThat(turnAccess.canSee(someonesTurn, "viewer", UNIVERSE_ADMIN)).isFalse();
    }

    @Test
    void aSystemAdminSeesTurnsOfEveryUniverseWhereverItStands() {
        when(turnUniverseResolver.universeOf(someonesTurn)).thenReturn(OTHER);
        assertThat(turnAccess.canSee(someonesTurn, "viewer", SYSTEM_ADMIN)).isTrue();

        when(settingService.universeIdOf("viewer")).thenReturn(null);
        assertThat(turnAccess.canSee(someonesTurn, "viewer", SYSTEM_ADMIN)).isTrue();
    }

    @Test
    void askedByWorkflowIdTheTurnDecidesAndAMissingTurnOpensToNoOne() {
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(someonesTurn));
        when(workflowRepository.findByWorkflowId("wf-gone")).thenReturn(Optional.empty());

        turnAccess.requireVisible("wf-1", "owner", NO_ROLES);
        assertThatThrownBy(() -> turnAccess.requireVisible("wf-1", "viewer", NO_ROLES))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> turnAccess.requireVisible("wf-gone", "owner", SYSTEM_ADMIN))
                .isInstanceOf(BusinessException.class);
    }
}
