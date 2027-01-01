package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.document.DocumentRefreshRunner;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — Universe 가 정해지지 않은 사람의 요청은 어느 화면의 창구로 들어와도 같은 400 과 같은 문구로
 * 거절된다. 창구마다 따로 쓴 거절이 status(404 대 400)와 문구에서 서로 갈라졌던 것을 다시 갈라지지 않게 잡는다.
 */
class NoUniverseRefusalIsTheSameEverywhereTest {

    private SettingService settingService;

    @BeforeEach
    void setUp() {
        User user = UserFixtures.createUser("user1");
        UserRepository users = mock(UserRepository.class);
        when(users.findLive("user1")).thenReturn(Optional.of(user));
        settingService = new SettingService(users, mock(UniverseConfigService.class), mock(VersionSettingService.class));
        UserFixtures.setAuthentication(user, Set.of(QuviRole.SYSTEM_ADMIN));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void documentScreenRefusesWithTheSharedRefusal() {
        DocumentController controller = new DocumentController(mock(DocumentQueryService.class),
                mock(DocumentEntryService.class), mock(UniverseSourceViewService.class), settingService,
                mock(DocumentRefreshRunner.class), mock(UniverseScopeGuard.class));

        assertSharedRefusal(controller::sources);
    }

    @Test
    void prospectorScreenRefusesWithTheSharedRefusal() {
        ProspectorController controller = new ProspectorController(mock(ProspectorSettingsService.class),
                mock(ProspectorReadsService.class), settingService);

        assertSharedRefusal(() -> controller.reads(null, 7, null, 0, 50));
        assertSharedRefusal(controller::settings);
    }

    @Test
    void maskingExceptionScreenRefusesWithTheSharedRefusal() {
        MaskingExceptionController controller =
                new MaskingExceptionController(mock(MaskingExceptionService.class), settingService);

        assertSharedRefusal(controller::get);
    }

    private void assertSharedRefusal(ThrowingCallable call) {
        BusinessException expected = refusalOfTheService();
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage", "message")
                .containsExactly(ExceptionMessage.INVALID_INPUT, expected.getMessage());
    }

    private BusinessException refusalOfTheService() {
        try {
            settingService.requireUniverseIdOf("user1");
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("Universe 가 없는 사람인데 거절되지 않았다");
    }
}
