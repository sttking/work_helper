package com.daquv.quvi.service.universe;


import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>사람을 세우는 일은 두 단계로 위임된다.</b> master 는 어느 범위로든
 * 세우고, 그 외의 운영자는 자기가 선 범위로만 세운다. 범위를 만들고 없애는 일은 여기서 갈리지
 * 않는다 — 그것은 여전히 master 하나다.
 *
 * <p>함께 잠그는 것: <b>호출자의 범위는 요청이 아니라 신원에서 푼다.</b> 요청이 실어 온 값을
 * 호출자 범위로 읽으면 게이트가 검사할 값을 피검사자에게서 받는 것이 되어, 남의 범위 id 를 실어
 * 보내는 것만으로 통과한다.
 *
 * <p>또 하나: <b>자기 자신을 남의 범위로 옮기는 것은 System Admin 만 한다.</b> Access Admin 의 전 범위
 * 배정은 남을 세우는 일이라, 자기를 세우면 역할을 주는 사람이 그 범위의 고객 데이터로 일하게 된다.
 *
 * <p>그리고: <b>전 범위를 보지 않는 운영자는 지금 남의 범위에 선 사람을 자기 범위로 데려오지 못한다.</b>
 * 그 사람의 범위는 그 범위의 운영자가 정한다.
 *
 * <p>그리고: <b>Universe Admin 이 아닌 역할은 그 범위에 서 있어도 세우지 못한다.</b> 역할은 HTTP 매처만이 아니라
 * 서비스에서도 잰다 — agent 확인 카드는 매처 없이 같은 서비스를 부른다.
 *
 * Rule: AR-I1, AR-I5, DB-A6, UNI-C3, UNI-I1
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UniverseAssignerGateTest {

    private static final Long OWN = 3L;
    private static final Long SOMEONE_ELSE = 9L;

    @Mock private SettingService settingService;
    @InjectMocks private UniverseScopeGuard scopeGuard;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void standing(User user, Set<QuviRole> roles, Long universeId) {
        UserFixtures.setAuthentication(user, roles);
        when(settingService.universeIdOf(user.getUserId())).thenReturn(universeId);
    }

    @Test
    void masterStandsPeopleInAnyScope() {
        standing(UserFixtures.createUser("m"), UserFixtures.DEPLOYMENT_ADMIN_ROLES, OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(SOMEONE_ELSE)).doesNotThrowAnyException();
    }

    @Test
    void anOperatorStandsPeopleInTheirOwnScope() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(OWN)).doesNotThrowAnyException();
    }

    @Test
    void anOperatorCannotStandPeopleInSomeoneElsesScope() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, OWN);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(SOMEONE_ELSE))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aSemanticLayerEditorStandingInTheScopeStandsNobody() {
        standing(UserFixtures.createUser("ed"), Set.of(QuviRole.SL_EDITOR), OWN);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(OWN)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> scopeGuard.requireAssigner(OWN, "someone")).isInstanceOf(BusinessException.class);
    }

    /**
     * 아직 아무 범위에도 서지 못한 운영자는 아무도 세우지 못한다 — 세울 자리가 없다. 여기서 통과
     * 시키면 "범위가 없다" 가 "전부 통과" 로 읽힌다.
     */
    @Test
    void anOperatorWithNoScopeStandsNobody() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, null);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(OWN))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anAccessAdminStandsOthersInAnyScope() {
        standing(UserFixtures.createUser("aa"), Set.of(QuviRole.ACCESS_ADMIN), OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(SOMEONE_ELSE, "someone"))
                .doesNotThrowAnyException();
    }

    @Test
    void anAccessAdminCannotMoveItselfIntoAnotherScope() {
        standing(UserFixtures.createUser("aa"), Set.of(QuviRole.ACCESS_ADMIN), OWN);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(SOMEONE_ELSE, "aa"))
                .isInstanceOf(BusinessException.class);
    }

    /** 자기 계정 시트를 저장하면 지금 선 범위가 그대로 실려 온다 — 제자리 배정까지 막으면 그 저장이 403 이 된다. */
    @Test
    void anAccessAdminMayKeepItselfWhereItStands() {
        standing(UserFixtures.createUser("aa"), Set.of(QuviRole.ACCESS_ADMIN), OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(OWN, "aa")).doesNotThrowAnyException();
    }

    @Test
    void aSystemAdminMovesItselfIntoAnyScope() {
        standing(UserFixtures.createUser("sa"), Set.of(QuviRole.SYSTEM_ADMIN), OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(SOMEONE_ELSE, "sa")).doesNotThrowAnyException();
    }

    @Test
    void anOperatorCannotPullSomeoneOutOfAnotherScope() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, OWN);
        when(settingService.assignedUniverseIdOf("other")).thenReturn(SOMEONE_ELSE);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(OWN, "other"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anOperatorStandsPlacelessOrOwnScopePeopleInTheirScope() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, OWN);
        when(settingService.assignedUniverseIdOf("placeless")).thenReturn(null);
        when(settingService.assignedUniverseIdOf("mine")).thenReturn(OWN);

        assertThatCode(() -> scopeGuard.requireAssigner(OWN, "placeless")).doesNotThrowAnyException();
        assertThatCode(() -> scopeGuard.requireAssigner(OWN, "mine")).doesNotThrowAnyException();
    }

    @Test
    void anAccessAdminMovesPeopleOutOfAnotherScope() {
        standing(UserFixtures.createUser("aa"), Set.of(QuviRole.ACCESS_ADMIN), OWN);
        when(settingService.assignedUniverseIdOf("other")).thenReturn(SOMEONE_ELSE);

        assertThatCode(() -> scopeGuard.requireAssigner(OWN, "other")).doesNotThrowAnyException();
    }

    /** 대상을 안 보낸 것과 남의 것을 보낸 것은 다른 답이다 — 뭉개면 화면 버그가 권한 문제가 된다. */
    @Test
    void aMissingTargetIsARequestErrorNotADenial() {
        standing(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES, OWN);

        assertThatThrownBy(() -> scopeGuard.requireAssigner(null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("universeId");
    }
}
