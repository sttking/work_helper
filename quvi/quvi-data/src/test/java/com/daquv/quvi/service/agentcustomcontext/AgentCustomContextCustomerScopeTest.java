package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — customer 는 universe 소유를 <b>읽되 못 고친다.</b> 읽기를 열려고 등급 검사를 내리면 쓰기까지 같이 열리기
 * 쉬워 읽기 허용과 쓰기 거부를 한 클래스에 둔다.
 *
 * Rule: ACC-A5
 */
class AgentCustomContextCustomerScopeTest {

    private static final Long VERSION = 7L;
    private static final Set<NodeType> NODES = Set.of(NodeType.SQL_AGENT);

    private AgentCustomContextRepository repository;
    private AgentCustomContextService service;

    @BeforeEach
    void setUp() {
        repository = mock(AgentCustomContextRepository.class);
        SettingService settingService = mock(SettingService.class);
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().agentContextEnabled(true).build());
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(VERSION);
        when(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(any(), any()))
                .thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenAnswer(inv -> {
            AgentCustomContext given = inv.getArgument(0);
            given.setBody("본문");
            return AgentCustomContext.builder()
                    .id(1L).ownerType(given.getOwnerType()).ownerKey(given.getOwnerKey())
                    .kind(given.getKind()).title(given.getTitle()).build();
        });

        service = new AgentCustomContextService(repository, mock(TextStoreService.class),
                settingService, versionResolver,
                mock(VersionWriteGuard.class), mock(CustomContextScopes.class),
                mock(SemanticNamespace.class), mock(ObjectProvider.class));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void customer_는_universe_소유를_읽는다() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());

        assertThatCode(() -> service.list(VERSION))
                .as("자기 질의에 실리는 텍스트라 전체가 보여야 한다")
                .doesNotThrowAnyException();
    }

    @Test
    void customer_는_universe_소유를_못_고친다() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());

        assertThatThrownBy(() -> service.create(AgentCustomContextKind.MEMORY, "배포 지시", null, "본문", 0, VERSION, null, NODES))
                .as("보이는 것이 곧 고칠 수 있는 것은 아니다 — 그것은 배포의 동작이다")
                .isInstanceOf(RuntimeException.class);
    }
}
