package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 소유자 안에서 이름은 판정이 찾는 방식(앞뒤 공백·대소문자를 무시)으로 하나다. 대소문자만 다른 이름은
 * DB collation 과 무관하게 등록이 거절된다 — 받으면 판정은 늘 첫 것만 찾아 둘째는 목록에만 있고 불리지 않는다.
 * Rule: ACC-A6
 */
class CustomContextTitleIsOneValueTest {

    private static final Long VERSION = 7L;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aNameDifferingOnlyByCaseIsRefused() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        AgentCustomContextRepository repository = mock(AgentCustomContextRepository.class);
        when(repository.findByVersionIdAndOwnerTypeAndOwnerKey(VERSION, AgentCustomContextOwnerType.UNIVERSE,
                AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)).thenReturn(List.of(AgentCustomContext.builder()
                .id(1L).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL).title("Stock Lookup").build()));
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(VERSION);
        AgentCustomContextService service = new AgentCustomContextService(repository, mock(TextStoreService.class),
                mock(SettingService.class), versionResolver,
                mock(VersionWriteGuard.class), mock(CustomContextScopes.class),
                mock(SemanticNamespace.class), mock(ObjectProvider.class));

        assertThatThrownBy(() -> service.create(AgentCustomContextKind.SKILL, " stock lookup ", "재고를 묻는 질문이면", "마감 이후 값만 신뢰한다.", 0,
                VERSION, null, Set.of(NodeType.SQL_AGENT)))
                .hasMessageContaining("같은 이름이 이미 있습니다");
    }
}
