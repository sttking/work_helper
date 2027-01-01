package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;


import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 설치 흐름의 역할 없는 universe 쓰기 진입은 호출자 Universe 의 version 에만 쓴다.
 *
 * Rule: AR-I17, ACC-I20
 */
class AgentCustomContextOtherUniverseTest {

    private static final Long MY_UNIVERSE = 1L;
    private static final Long OTHER_UNIVERSE = 2L;

    private AgentCustomContextRepository repository;
    private SettingService settingService;
    private ContextVersionResolver versionResolver;
    private AgentCustomContextService service;
    private String me;

    @BeforeEach
    void setUp() {
        repository = mock(AgentCustomContextRepository.class);
        settingService = mock(SettingService.class);
        versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(7L);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().agentContextEnabled(true).build());
        service = new AgentCustomContextService(repository, mock(TextStoreService.class),
                settingService, versionResolver,
                mock(VersionWriteGuard.class), mock(CustomContextScopes.class),
                mock(SemanticNamespace.class), mock(ObjectProvider.class));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        me = UserFixtures.createAdminUser().getUserId();
        when(settingService.universeIdOf(me)).thenReturn(MY_UNIVERSE);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void trustedUniverseWriteIntoAnotherUniversesVersionIsRefused() {
        when(versionResolver.universeOf(70L)).thenReturn(OTHER_UNIVERSE);

        assertThatThrownBy(() -> service.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, "이 데이터는 무엇인가", "설명", 70L))
                .isInstanceOf(BusinessException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void trustedUniverseWriteIntoOwnUniversesVersionIsAllowed() {
        when(versionResolver.universeOf(70L)).thenReturn(MY_UNIVERSE);

        assertThatCode(() -> service.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, "이 데이터는 무엇인가", "설명", 70L)).doesNotThrowAnyException();
    }

    @Test
    void trustedUniverseWriteWithoutAUniverseIsRefused() {
        when(settingService.universeIdOf(me)).thenReturn(null);
        when(versionResolver.universeOf(70L)).thenReturn(MY_UNIVERSE);

        assertThatThrownBy(() -> service.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, "이 데이터는 무엇인가", "설명", 70L))
                .isInstanceOf(BusinessException.class);
    }
}
