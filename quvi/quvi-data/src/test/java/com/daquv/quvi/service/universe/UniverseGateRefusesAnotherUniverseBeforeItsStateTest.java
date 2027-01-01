package com.daquv.quvi.service.universe;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 남의 Universe 를 지목한 요청은 그 Universe 가 해체 중이어도 남의 것으로 거절된다.
 * 해체 중이라는 거절(400)은 호출자가 선 Universe 에만 나온다 — 남의 Universe 에 그 답을 주면 그 Universe 의
 * 상태가 새고, "안 보냈다" 에 쓰는 400 이 "남의 것을 보냈다" 에 쓰인다.
 *
 * Rule: AR-I17
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UniverseGateRefusesAnotherUniverseBeforeItsStateTest {

    private static final Long OWN = 3L;
    private static final Long SOMEONE_ELSE = 9L;

    @Mock private SettingService settingService;
    @Mock private UniverseRepository universeRepository;
    @InjectMocks private UniverseScopeGuard scopeGuard;

    @BeforeEach
    void setUp() {
        User caller = UserFixtures.createUser("sa");
        UserFixtures.setAuthentication(caller, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(settingService.universeIdOf(caller.getUserId())).thenReturn(OWN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void dissolving(Long universeId) {
        Universe universe = Universe.builder().name("u" + universeId).build();
        universe.markDeleting();
        when(universeRepository.findById(universeId)).thenReturn(Optional.of(universe));
    }

    @Test
    void anotherUniverseBeingDissolvedIsRefusedAsSomeoneElses() {
        dissolving(SOMEONE_ELSE);

        assertThatThrownBy(() -> scopeGuard.requireUniverse(SOMEONE_ELSE))
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage").isEqualTo(ExceptionMessage.NOT_AUTHORIZED);
    }

    @Test
    void theCallersOwnUniverseBeingDissolvedIsRefusedAsDissolving() {
        dissolving(OWN);

        assertThatThrownBy(() -> scopeGuard.requireUniverse(OWN))
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage").isEqualTo(ExceptionMessage.INVALID_INPUT);
    }
}
