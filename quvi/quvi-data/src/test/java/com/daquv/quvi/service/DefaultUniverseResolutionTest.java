package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 범위를 배정받지 못한 사용자는 배포가 정한 기본 범위에 선다. 기본 범위조차
 * 없는 배포에서만 그 사용자가 좌표 없이 남고, 그것은 실패가 아니라 옛 동작 그대로다.
 *
 * <p>계정이 아예 없는 행위자도 같은 자리에 선다 — quvi-data 에 사람 행을 두지 않는 위임 채널(고객 수백만)이
 * 그렇게 돈다.
 *
 * Rule: UNI-C8, UNI-I11
 */
@ExtendWith(MockitoExtension.class)
class DefaultUniverseResolutionTest {

    private static final String USER = "u1";

    @Mock private UserRepository quviUserRepository;
    @Mock private UniverseService universeService;
    @Mock private UniverseConfigService universeConfigService;

    @InjectMocks private SettingService settingService;

    private void withDefaultUniverse(Long id) {
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", id);
    }

    private void userAssignedTo(Long universeId) {
        User u = User.builder().userId(USER).userNm(USER).build();
        u.assignUniverse(universeId);
        when(quviUserRepository.findLive(USER)).thenReturn(Optional.of(u));
    }

    @Test
    void userWithoutAssignment_standsInTheDeploymentDefault() {
        withDefaultUniverse(7L);
        userAssignedTo(null);

        assertThat(settingService.universeIdOf(USER)).isEqualTo(7L);
    }

    @Test
    void actorWithNoAccountAtAll_standsInTheDeploymentDefault() {
        withDefaultUniverse(7L);
        when(quviUserRepository.findLive(USER)).thenReturn(Optional.empty());

        assertThat(settingService.universeIdOf(USER)).isEqualTo(7L);
    }

    @Test
    void assignedRange_winsOverTheDefault() {
        withDefaultUniverse(7L);
        userAssignedTo(42L);

        assertThat(settingService.universeIdOf(USER)).isEqualTo(42L);
    }

    @Test
    void withoutDefault_unassignedUserHasNoCoordinate() {
        withDefaultUniverse(null);
        userAssignedTo(null);

        assertThat(settingService.universeIdOf(USER)).isNull();
    }
}
