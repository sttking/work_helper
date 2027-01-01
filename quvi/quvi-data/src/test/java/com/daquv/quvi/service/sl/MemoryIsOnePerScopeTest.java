package com.daquv.quvi.service.sl;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>한 범위에서 켜진 memory 는 agent 마다 하나다. skill 은 여럿이 켜진다.</b>
 * memory 를 켜는 것은 고르기라서 같은 범위의 겹치는 memory 가 꺼지고, 겹치지 않는 것과 다른 범위의
 * 것과 skill 은 건드리지 않는다.
 *
 * <p>배타가 <b>켤 때만</b> 강제된다는 것도 함께 잠근다 — 읽는 쪽에서 하나로 자르면 여럿을 켜 둔
 * 배포의 지시가 업그레이드 직후 조용히 빠진다.
 *
 * Rule: ACC-I7c, TUI-C14
 */
class MemoryIsOnePerScopeTest extends BaseSlIntegrationTest {

    private static final String UNIVERSE = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private AgentCustomContextService service;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private CustomContextScopes scopes;

    private Long branch;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1)).version(61).branchName("memory-branch")
                .status(LayerVersionStatus.ACTIVE).build()).getVersionId();
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void selectingAMemory_turnsOffTheOneThatWasOn() {
        AgentCustomContext current = universeItem("기본", AgentCustomContextKind.MEMORY, true, null);
        AgentCustomContext next = universeItem("분석 모드", AgentCustomContextKind.MEMORY, false, null);

        List<String> deselected = service.setActive(next.getId(), true);

        assertThat(deselected).containsExactly("기본");
        assertThat(isOn(current)).isFalse();
        assertThat(isOn(next)).isTrue();
    }

    /** 질의용 하나와 운영자 bot 용 하나는 경쟁하지 않는다. */
    @Test
    void memoriesForDifferentAgents_doNotCompete() {
        AgentCustomContext forQueries = universeItem("질의 원칙", AgentCustomContextKind.MEMORY, true, "NL2SQL");
        AgentCustomContext forBot = universeItem("편집 원칙", AgentCustomContextKind.MEMORY, false, "BOT");

        List<String> deselected = service.setActive(forBot.getId(), true);

        assertThat(deselected).isEmpty();
        assertThat(isOn(forQueries)).isTrue();
        assertThat(isOn(forBot)).isTrue();
    }

    @Test
    void skills_stayOnTogether_andAreNotTouchedByAMemorySelection() {
        AgentCustomContext skillA = universeItem("재고 절차", AgentCustomContextKind.SKILL, true, null);
        AgentCustomContext skillB = universeItem("마감 절차", AgentCustomContextKind.SKILL, false, null);
        AgentCustomContext memory = universeItem("기본", AgentCustomContextKind.MEMORY, false, null);

        assertThat(service.setActive(skillB.getId(), true)).isEmpty();
        service.setActive(memory.getId(), true);

        assertThat(isOn(skillA)).isTrue();
        assertThat(isOn(skillB)).isTrue();
    }

    /** 범위는 소유가 가른다 — universe 에서 하나를 골라도 그 사용자가 고른 것은 그대로다. */
    @Test
    void theOtherScope_isNotTouched() {
        AgentCustomContext mine = repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey("kim")
                .kind(AgentCustomContextKind.MEMORY).title("내 표기")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        AgentCustomContext shared = universeItem("기본", AgentCustomContextKind.MEMORY, false, null);

        service.setActive(shared.getId(), true);

        assertThat(isOn(mine)).isTrue();
    }

    /**
     * universe 쪽은 넓혀도 아무것도 끄지 않는다 — agentTypes 는 Universe 에 하나인데 켜짐은 version 마다
     * 달라서, 여기서 끄면 보고 있던 version 에서만 꺼진다.
     */
    @Test
    void wideningAUniverseMemory_turnsNothingOff() {
        AgentCustomContext forQueries = universeItem("질의 원칙", AgentCustomContextKind.MEMORY, true, "NL2SQL");
        AgentCustomContext forBot = universeItem("편집 원칙", AgentCustomContextKind.MEMORY, true, "BOT");

        Set<AgentType> both = Set.of(AgentType.BOT, AgentType.NL2SQL);
        service.updateScope(forBot.getId(), both, CustomContextNodes.consuming(both));

        assertThat(isOn(forQueries)).isTrue();
    }

    /**
     * 이 규칙 이전에 여럿을 켜 둔 범위는 누군가 memory 를 켜기 전까지 그대로다 — 끄는 동작은 다른
     * 것을 건드리지 않는다.
     */
    @Test
    void turningOneOff_doesNotTidyTheRest() {
        AgentCustomContext a = universeItem("옛 지시 1", AgentCustomContextKind.MEMORY, true, null);
        AgentCustomContext b = universeItem("옛 지시 2", AgentCustomContextKind.MEMORY, true, null);
        AgentCustomContext c = universeItem("옛 지시 3", AgentCustomContextKind.MEMORY, true, null);

        assertThat(service.setActive(c.getId(), false)).isEmpty();

        assertThat(isOn(a)).isTrue();
        assertThat(isOn(b)).isTrue();
    }

    private AgentCustomContext universeItem(String title, AgentCustomContextKind kind, boolean on,
                                            String agentTypes) {
        AgentCustomContext saved = repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(branch).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(UNIVERSE)
                .kind(kind).title(title).priority(0)
                .status(on ? AgentCustomContextStatus.ACTIVE : AgentCustomContextStatus.DEACTIVE)
                .build());
        // 실릴 자리는 언제나 적는다 — 등록이 그렇게 하고, 옛 빈 값은 기동이 채운다. agentTypes 가 없으면 기본 agent.
        scopes.set(saved, CustomContextScope.of(CustomContextAgentTypes.parse(agentTypes)).filled());
        return saved;
    }

    private boolean isOn(AgentCustomContext item) {
        return repository.findById(item.getId()).orElseThrow().isActive();
    }
}
