package com.daquv.quvi.service.agentcustomcontext;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>운영자 화면에서 만든 universe 소유 custom context는 꺼진 채로 태어난다.</b> 켜는 것은
 * Branch 에서 하는 별개 행위다.
 *
 * <p><b>agent 가 만든 universe 소유는 켜진 채로 태어난다</b> — 꺼진 것은 그 agent 의 목록에 없어 만든 뒤 보지도
 * 고치지도 못하고 branch 테스트에도 실리지 않는다. 대신 memory 는 같은 agent 에 이미 켜진 memory 가 있으면 만들지
 * 않는다 — 켜는 순간 그쪽이 꺼지는데, 그 결정을 agent 가 내리지 않게 한다.
 *
 * <p>함정: 활성 상태는 builder 가 아니라 엔티티 필드 초기값(ACTIVE)에서 나오던 값이라, 등록 경로가
 * status 를 넘기지 않으면 이 invariant 가 조용히 뒤집힌다.
 *
 * Rule: ACC-C1, ACC-C4, ACC-C9, ACC-I7
 */
class AgentCustomContextBirthStatusTest {

    private static final Long VERSION = 7L;
    private static final Long UNIVERSE = 1L;

    private AgentCustomContext saved;
    private AgentCustomContextService service;
    private AgentCustomContextRepository repository;
    private CustomContextScopes scopes;

    @BeforeEach
    void setUp() {
        repository = mock(AgentCustomContextRepository.class);
        scopes = mock(CustomContextScopes.class);
        SettingService settingService = mock(SettingService.class);
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().agentContextEnabled(true).build());
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(VERSION);
        when(versionResolver.universeOf(VERSION)).thenReturn(UNIVERSE);
        when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> {
            saved = inv.getArgument(0);
            return saved;
        });
        service = new AgentCustomContextService(repository, mock(TextStoreService.class),
                settingService, versionResolver,
                mock(VersionWriteGuard.class), scopes, mock(SemanticNamespace.class), mock(ObjectProvider.class));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void universeOwned_isBornOff() {
        service.create(AgentCustomContextKind.SKILL, "재고 조회 절차", "재고를 묻는 질문이면",
                "마감 이후 값만 신뢰한다.", 0, VERSION, null, EnumSet.of(NodeType.SQL_AGENT));

        assertThat(saved.isActive())
                .as("등록 한 번으로 운영의 답이 바뀌면 안 된다")
                .isFalse();
    }

    /** 설치 흐름의 domain 설명 memory 도 예외가 아니다 — 같은 자리에 같은 규칙으로 앉는다. */
    @Test
    void trustedUniverseEntry_isBornOff() {
        service.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, "이 데이터는 무엇인가", "반도체 후공정 회사다.", VERSION);

        assertThat(saved.isActive()).isFalse();
    }

    /**
     * memory 는 node 마다 하나라, node 가 겹치지 않으면 같은 agent 에 하나 더 켜진 채 만든다 — schemaLinking 용과 sqlAgent
     * 용이 따로 선다. 겹치면 위처럼 거부된다.
     */
    @Test
    void agentMemory_forANodeTheActiveMemoryDoesNotCover_isCreated() {
        AgentCustomContext existing = AgentCustomContext.builder().id(1L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).versionId(VERSION)
                .kind(AgentCustomContextKind.MEMORY).title("SQL 규칙")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        when(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(VERSION, AgentCustomContextOwnerType.UNIVERSE))
                .thenReturn(List.of(existing));
        when(scopes.byId(any())).thenReturn(Map.of(1L, new CustomContextScope(EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT))));

        service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "테이블 고르기",
                null, "질문에 직접 필요한 테이블만 고른다.", VERSION, null, EnumSet.of(NodeType.SCHEMA_LINKING), "kim");

        assertThat(saved.getTitle()).isEqualTo("테이블 고르기");
        assertThat(saved.getNodes()).containsExactly(NodeType.SCHEMA_LINKING);
        assertThat(existing.isActive()).isTrue();
    }

    @Test
    void aNodeOutsideTheChosenAgent_isRefused() {
        assertThatThrownBy(() -> service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "답은 짧게",
                null, "답은 짧게.", VERSION, EnumSet.of(AgentType.BOT), EnumSet.of(NodeType.SQL_AGENT), "kim"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SQL_AGENT");
        assertThat(saved).isNull();
    }

    /** 당길 수 있는 node 가 없는 skill 은 목록에 서지 못해 영영 불려 오지 않는다 — 그 침묵을 등록에서 막는다. */
    @Test
    void aSkillWhoseNodesCannotPull_isRefused() {
        assertThatThrownBy(() -> service.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "테이블 고르기",
                "테이블을 고를 때", "직접 필요한 테이블만.", VERSION, null, EnumSet.of(NodeType.SCHEMA_LINKING), "kim"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("memory");
        assertThat(saved).isNull();
    }

    @Test
    void agentUniverseEntry_isBornOn() {
        service.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "두 물음",
                "질문이 두 가지를 물을 때", "물음마다 결과에 칸을 낸다.", VERSION, null,
                EnumSet.of(NodeType.SQL_AGENT), "kim");

        assertThat(saved.isActive())
                .as("꺼진 채 태어나면 만든 agent 가 보지도 고치지도 못한다")
                .isTrue();
        assertThat(saved.getCreatedBy()).isEqualTo("kim");
    }

    @Test
    void agentMemory_overlappingAnActiveMemory_isRefusedAndNothingIsTurnedOff() {
        AgentCustomContext existing = AgentCustomContext.builder().id(1L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).versionId(VERSION)
                .kind(AgentCustomContextKind.MEMORY).title("기본")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        when(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(VERSION, AgentCustomContextOwnerType.UNIVERSE))
                .thenReturn(List.of(existing));
        when(scopes.byId(any())).thenReturn(Map.of(1L, CustomContextScope.of(EnumSet.of(AgentType.NL2SQL)).filled()));

        assertThatThrownBy(() -> service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "두 물음",
                null, "물음마다 결과에 칸을 낸다.", VERSION, null, EnumSet.of(NodeType.SQL_AGENT), "kim"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("기본")
                .hasMessageContaining("Memory 는 Node 마다 하나만");
        assertThat(saved).as("아무것도 저장되지 않는다").isNull();
        assertThat(existing.isActive()).isTrue();
    }

    @Test
    void agentMemory_forAnotherAgent_isCreated() {
        AgentCustomContext existing = AgentCustomContext.builder().id(1L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).versionId(VERSION)
                .kind(AgentCustomContextKind.MEMORY).title("기본")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        when(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(VERSION, AgentCustomContextOwnerType.UNIVERSE))
                .thenReturn(List.of(existing));
        when(scopes.byId(any())).thenReturn(Map.of(1L, CustomContextScope.of(EnumSet.of(AgentType.NL2SQL)).filled()));

        service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "운영자 bot 지시",
                null, "답은 짧게.", VERSION, EnumSet.of(AgentType.BOT), EnumSet.of(NodeType.QUVI_BOT), "kim");

        assertThat(saved.isActive()).isTrue();
        assertThat(existing.isActive()).isTrue();
    }

    /**
     * 빈 node 는 "그 agent 의 node 전부" 가 아니라 거부다 — 등록도 수정도. 기본값이 전부면 한 단계를 위한 지시가 다른
     * 단계의 규칙이 되는 함정이 고르지 않은 사람에게 그대로 열린다.
     */
    @Test
    void noNodes_isRefused_onCreateAndOnScopeEdit() {
        assertThatThrownBy(() -> service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "답은 짧게",
                null, "답은 짧게.", VERSION, null, EnumSet.noneOf(NodeType.class), "kim"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("node");
        assertThatThrownBy(() -> service.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "답은 짧게",
                null, "답은 짧게.", VERSION, null, null, "kim"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("node");
        assertThat(saved).isNull();

        AgentCustomContext existing = AgentCustomContext.builder().id(1L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).versionId(VERSION)
                .kind(AgentCustomContextKind.MEMORY).title("기본")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        when(repository.findById(1L)).thenReturn(java.util.Optional.of(existing));
        when(scopes.of(existing)).thenReturn(new CustomContextScope(EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT)));

        assertThatThrownBy(() -> service.updateScope(1L, null, EnumSet.noneOf(NodeType.class)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("node");
    }

    /** 설치 흐름은 node 를 묻지 않는다 — 빈 값 대신 질의 agent 의 받는 node 전부를 값으로 적는다. */
    @Test
    void trustedUniverseEntry_writesEveryConsumingNodeInstead_ofAnEmptyValue() {
        service.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, "이 데이터는 무엇인가", "반도체 후공정 회사다.", VERSION);

        assertThat(saved.getNodes())
                .isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(CustomContextNodes.consuming(AgentType.NL2SQL));
    }
}
