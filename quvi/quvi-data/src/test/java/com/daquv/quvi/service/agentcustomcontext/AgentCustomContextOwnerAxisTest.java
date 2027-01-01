package com.daquv.quvi.service.agentcustomcontext;

import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.entity.NodeType;
import java.util.Set;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — universe 소유의 등록은 개인 컨텍스트 토글을 보지 않고 memory 와 skill 어느 쪽으로도 된다. 막으면 개인
 * 컨텍스트를 안 쓰는 배포가 자기 운영 지시까지 못 쓴다.
 *
 * Rule: ACC-C1, ACC-I3, ACC-I3-S, ACC-I10, ACC-I20
 */
class AgentCustomContextOwnerAxisTest {

    private static final Long VERSION = 7L;
    // 실릴 node 는 필수다 — 이 테스트의 관심은 소유 축이라 skill 도 당길 수 있는 node 하나로 고정한다.
    private static final Set<NodeType> NODES = Set.of(NodeType.SQL_AGENT);

    private AgentCustomContextRepository repository;
    private SettingService settingService;
    private AgentCustomContextService service;

    @BeforeEach
    void setUp() {
        repository = mock(AgentCustomContextRepository.class);
        settingService = mock(SettingService.class);
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(VERSION);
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

    private void toggle(boolean enabled) {
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().agentContextEnabled(enabled).build());
    }

    /** 배포의 동작을 개인 토글이 막지 않는다 — 막으면 개인 컨텍스트를 안 쓰는 배포가 함께 죽는다. */
    @Test
    void toggleOff_stillAcceptsUniverseOwnedRegistration() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        toggle(false);

        for (AgentCustomContextKind kind : AgentCustomContextKind.values()) {
            assertThatCode(() -> service.create(kind, "재고 조회 " + kind,
                    kind == AgentCustomContextKind.SKILL ? "재고를 묻는 질문이면" : null,
                    "마감 이후 값만 신뢰한다.", 0, VERSION, null, NODES))
                    .as("%s", kind)
                    .doesNotThrowAnyException();
        }
    }

    /**
     * 제품 skill 과 이름이 같은 custom skill 은 실리지 않는다 — 받아 두면 켜진 채 조용히 안 실리고 안 실림 판정에도 서지 않으니,
     * rename 과 같이 등록도 거부한다. memory 는 {@code Skill} 의 인자가 아니라 겹쳐도 실린다.
     */
    @Test
    void aSkillNamedLikeAProductSkill_isRefusedAtRegistration() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        toggle(true);
        String product = ProductSkills.all(SeedPromptLanguage.KOREAN).get(0).name();

        assertThatThrownBy(() -> service.create(AgentCustomContextKind.SKILL, " " + product + " ", "적용 조건", "본문", 0,
                VERSION, null, NODES))
                .hasMessageContaining("제품 skill 과 같은 이름");
        assertThatCode(() -> service.create(AgentCustomContextKind.MEMORY, product, null, "본문", 0, VERSION, null, NODES))
                .doesNotThrowAnyException();
    }
}
