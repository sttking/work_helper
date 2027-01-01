package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.skill.SkillCatalog;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.TextStoreService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — custom context가 프롬프트에 실릴 조건과, 실리지 <b>않을</b> 조건.
 *
 * <p>이 domain 의 실패는 조용하다 — 실려야 할 게 안 실려도, 안 실려야 할 게 실려도 예외가 나지 않고
 * 답의 모양만 달라진다. 아래 주장들이 그래서 실행 가능한 형태로 잠겨 있어야 한다.
 *
 * <ul>
 *   <li><b>개인 컨텍스트 토글이 꺼지면 user 소유는 실리지 않는다.</b> 기본이 꺼짐이며, 이미 배포된
 *       환경의 답이 업그레이드만으로 달라지면 안 된다.</li>
 *   <li><b>universe 소유는 그 토글을 보지 않는다.</b> 하나의 토글이 두 결정을 겸하면, 개인 컨텍스트를
 *       관리하지 않는 배포가 자기 운영 지시까지 못 쓰게 된다.</li>
 *   <li><b>평가 실행은 운영과 같은 컨텍스트를 받는다.</b> 실행의 종류로 선별이 갈리면 채점되는 것이
 *       운영에서 실제로 실리는 것과 달라져, 스위트가 그 차이를 영영 못 잡는다.</li>
 *   <li><b>소유자는 {@code actingUserId} 로 판정한다 — 폴백 없다.</b> {@code userId} 는 설정을 푸는
 *       신원이지 인증된 호출자가 아니라, 그것으로 찾으면 남이 등록한 개인 항목이 내 질의에 실린다.</li>
 *   <li><b>Branch 스코프에서는 그 Branch 의 상태가 이긴다 — 그리고 그 결정이 운영 행으로 넘어가지
 *       않는다.</b> 켜고 끄는 것이 곧 회귀 측정이라 main 상태로 미리 걸러내면 Branch 에서 그 측정을
 *       할 수 없다. skill 은 <b>적용 조건</b>도 Branch 값으로 판정된다.</li>
 *   <li><b>두 소유는 한 자리에 실려도 한 블록에 섞이지 않는다.</b> 한 목록으로 합쳐 정렬하면 나열
 *       순서가 곧 우선순위가 되어 개인 선호가 배포 지시를 이기거나 그 반대가 된다 — 둘은 경쟁하는
 *       지시가 아니라 다른 층의 지시다.</li>
 *   <li><b>kind 는 소유와 직교한다 — universe skill 도 발동 판정을 거쳐 실린다.</b> 운영자가 skill 을
 *       고른 것은 조건부 로드를 선택한 것이고, 안 걸릴 때 안 실리는 것은 결함이 아니라 정의다.</li>
 *   <li><b>이름은 프롬프트에 실리지 않는다.</b> 화면과 발동 판정의 라벨이지 모델에게 주는 지시가
 *       아니다.</li>
 *   <li><b>적용될 것이 없으면 빈 문자열이다 — 빈 블록도 남기지 않는다.</b> 이게 성립해야 "커스텀
 *       컨텍스트를 안 쓰는 사용자에겐 프롬프트가 그대로"가 검증 가능한 명제가 된다.</li>
 *   <li><b>항목은 자기가 지목한 agent 의 실행에만 실리고, 지목이 없으면 NL2SQL 이다.</b> node 축은
 *       고르는 사람이 틀리는 축이라 두지 않지만, agent 축은 등록하는 사람이 아는 사실이다.</li>
 *   <li><b>node 를 가리지 않는다.</b> 어느 node 에 실을지 고르는 축이 없으므로, node 프롬프트에 주입
 *       자리가 있으면 같은 블록이 실린다.</li>
 *   <li><b>어떤 실패도 질의를 막지 않는다.</b> 답변 프롬프트 빌더는 예외를 삼키고 치환하지 않은 원본
 *       템플릿을 돌려주므로, 여기서 예외가 새면 프롬프트 전체가 날것으로 LLM 에 실린다.</li>
 * </ul>
 *
 * Rule: ACC-A2, ACC-A6, ACC-C14, ACC-I3, ACC-I3-S, ACC-I5e, ACC-I7b, ACC-I8, ACC-I11, ACC-I11-S, ACC-I12, ACC-I14, ACC-I15, ACC-I16, ACC-I19
 */
class AgentCustomContextResolverTest {

    private static final Long MAIN_VERSION = 1L;
    private static final Long BRANCH_VERSION = 7L;

    private AgentCustomContextRepository repository;
    private TextStoreService textStoreService;
    private ContextVersionResolver versionResolver;
    private AgentCustomContextResolver resolver;
    private final Map<Long, String> declaredTypes = new HashMap<>();
    private final Map<Long, String> declaredNodes = new HashMap<>();
    private final Map<String, String> storedBodies = new HashMap<>();
    private String everyBody;

    @BeforeEach
    void setUp() {
        repository = mock(AgentCustomContextRepository.class);
        textStoreService = mock(TextStoreService.class);
        versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenAnswer(inv -> {
            Long given = inv.getArgument(0);
            return given != null ? given : MAIN_VERSION;
        });
        CustomContextScopes scopes = mock(CustomContextScopes.class);
        when(scopes.byId(any())).thenAnswer(inv -> {
            Map<Long, CustomContextScope> out = new HashMap<>();
            for (AgentCustomContext item : inv.<List<AgentCustomContext>>getArgument(0)) {
                out.put(item.getId(), new CustomContextScope(
                        CustomContextAgentTypes.parse(declaredTypes.get(item.getId())),
                        CustomContextNodes.parse(declaredNodes.get(item.getId()))));
            }
            return out;
        });
        when(textStoreService.readBatch(eq(TextStoreEntityType.AGENT_CUSTOM_CONTEXT), any(), anyString()))
                .thenAnswer(inv -> {
                    Map<String, String> out = new HashMap<>();
                    for (String id : inv.<List<String>>getArgument(1)) {
                        String body = storedBodies.getOrDefault(id, everyBody);
                        if (body != null) {
                            out.put(id, body);
                        }
                    }
                    return out;
                });
        resolver = new AgentCustomContextResolver(repository, textStoreService,
                versionResolver, scopes, new SeedPromptLanguage("ko"));
    }

    private AgentState state(String workflowType) {
        AgentState state = new AgentState();
        state.setInputQuestion("지점별 3월 출고 실적 보여줘");
        state.setWorkflowType(workflowType);
        return state;
    }

    private void bodyIs(String itemId, String body) {
        storedBodies.put(itemId, body);
    }

    private void everyBodyIs(String body) {
        everyBody = body;
    }

    private AgentCustomContext otherMemory(String title) {
        return memory(1L, title);
    }

    private AgentCustomContext universeMemory(String title) {
        return memory(2L, title);
    }

    private static AgentCustomContext memory(Long id, String title) {
        return AgentCustomContext.builder()
                .id(id)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY)
                .title(title)
                .status(AgentCustomContextStatus.ACTIVE)
                .priority(0)
                .build();
    }

    /** 어느 version 으로 들어오느냐가 곧 어떤 항목이 실리느냐다. */
    private void itemsAt(Long versionId, AgentCustomContext... items) {
        when(repository.findByVersionIdAndOwnerTypeAndOwnerKey(eq(versionId), eq(AgentCustomContextOwnerType.UNIVERSE),
                eq(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)))
                .thenReturn(new ArrayList<>(List.of(items)));
    }

    private void itemsAre(AgentCustomContext... items) {
        itemsAt(MAIN_VERSION, items);
    }

    /**
     * 프롬프트 빌더가 node 를 모르는 자리(대응 node 없는 prompt)에 싣는 값 — node 를 가리지 않은 것. 해석기가
     * state 에 싣는 것은 재료이고, 블록으로 굳히는 것은 빌더의 일이다.
     */
    private static String injected(AgentDomainState state) {
        return AgentCustomContextResolver.withLoadedSkills(state.getCustomMemories(), null,
                state.getSkills(), state.getLoadedSkills());
    }

    /** 항목의 agentTypes 를 세운다 — 안 세우면 적힌 것이 없고, 그것은 NL2SQL 이다. */
    private void agentTypesAre(Map<Long, String> byItemId) {
        declaredTypes.putAll(byItemId);
    }

    /**
     * <b>항목은 자기가 지목한 agent 의 실행에만 실린다.</b> 질의용으로 쓴 지시가 운영자 bot 에 실리는
     * 것은 "무관한 지시" 가 아니라 다른 일에 대한 지시다 — 모델이 걸러낼 것이라 기대할 수 없다.
     */
    @Test
    void anItemIsInjectedOnlyIntoTheAgentsItNames() {
        itemsAre(otherMemory("숫자 표기"), universeMemory("편집 원칙"));
        agentTypesAre(Map.of(1L, "NL2SQL", 2L, "BOT"));
        bodyIs("1", "정수로 표기한다.");
        bodyIs("2", "설명은 한 문장으로 쓴다.");

        AgentState query = state("NL2SQL");
        resolver.resolveInto(query, query.getVersionId(), AgentType.NL2SQL);
        AgentState bot = state("NL2SQL");
        resolver.resolveInto(bot, bot.getVersionId(), AgentType.BOT);

        assertThat(injected(query)).contains("정수로 표기한다.").doesNotContain("한 문장으로");
        assertThat(injected(bot)).contains("한 문장으로 쓴다.").doesNotContain("정수로");
    }

    /**
     * <b>빈 칸은 NL2SQL 이다 — universal 이 아니다.</b> 이 축이 생기기 전에 등록된 항목은 전부 값이
     * 없고 전부 질의용으로 쓰였다. universal 로 읽으면 다른 agent 가 format field 를 선언하는 순간
     * 그것들이 전부 거기로 들어간다.
     */
    @Test
    void anItemWithNoAgentTypes_belongsToNl2sqlOnly() {
        itemsAre(otherMemory("숫자 표기"));
        everyBodyIs("정수로 표기한다.");

        AgentState query = state("NL2SQL");
        resolver.resolveInto(query, query.getVersionId(), AgentType.NL2SQL);
        assertThat(injected(query)).contains("정수로 표기한다.");

        for (AgentType other : List.of(AgentType.BOT, AgentType.ORCHESTRATOR)) {
            AgentState state = state("NL2SQL");
            resolver.resolveInto(state, state.getVersionId(), other);
            assertThat(injected(state)).as("%s 의 실행", other).isEmpty();
        }
    }

    /** skill 후보에도 같은 거름이 걸린다 — 카탈로그에 남의 agent 용 skill 이 서면 모델이 그것을 당긴다. */
    @Test
    void skillCandidates_areFilteredByTheSameAxis() {
        AgentCustomContext skill = AgentCustomContext.builder()
                .id(3L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL)
                .title("리포트 목차 규칙").description("리포트를 만들 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        itemsAre(skill);
        agentTypesAre(Map.of(3L, "ORCHESTRATOR"));
        everyBodyIs("목차는 세 단으로 둔다.");

        AgentState query = state("NL2SQL");
        resolver.resolveInto(query, query.getVersionId(), AgentType.NL2SQL);
        AgentState report = state("NL2SQL");
        resolver.resolveInto(report, report.getVersionId(), AgentType.ORCHESTRATOR);

        assertThat(customOnly(query)).isEmpty();
        assertThat(customOnly(report)).containsExactly("리포트 목차 규칙");
    }

    /**
     * Branch 스코프의 실행에는 그 Branch 의 universe 항목이 실린다 — main 의 활성 상태가 그것을 막지
     * 않는다. 막으면 Branch 에서 켜고 평가를 돌려보는 일이 불가능해지고, 그 실패는 조용하다:
     * 답은 나오는데 운영과 같은 절차로 만들어진 답이라 무엇이 달랐는지 짚을 단서가 없다.
     *
     * <p>Branch 의 결정이 운영 행으로 넘어가지 않는 것은 이제 구조가 보장한다 — Branch 의 항목은 같은
     * 행의 오버레이가 아니라 <b>그 version 의 다른 행</b>이다.
     */
    @Test
    void branchScope_appliesTheBranchStateNotMain() {
        AgentCustomContext offOnMain = universeMemory("분석 모드");
        offOnMain.deactivate();
        itemsAt(MAIN_VERSION, offOnMain);
        itemsAt(BRANCH_VERSION, universeMemory("분석 모드"));
        everyBodyIs("Branch 에서 실험 중인 절차");
        AgentState state = state("NL2SQL");
        state.setVersionId(BRANCH_VERSION);

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state))
                .contains("Branch 에서 실험 중인 절차");
        assertThat(offOnMain.isActive()).isFalse();
    }

    /** 반대 방향도 성립해야 되돌리기의 단위가 "이것이 실렸는가"가 된다. */
    @Test
    void branchScope_canTurnOffAnItemThatIsOnInMain() {
        AgentCustomContext offOnBranch = universeMemory("분석 모드");
        offOnBranch.deactivate();
        itemsAt(MAIN_VERSION, universeMemory("분석 모드"));
        itemsAt(BRANCH_VERSION, offOnBranch);
        AgentState state = state("NL2SQL");
        state.setVersionId(BRANCH_VERSION);

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEmpty();
    }

    /**
     * <b>평가는 운영과 같은 컨텍스트를 받는다.</b> 한때 평가 실행에서만 개인 항목을 통째로 뺐다 — 잘라내면 운영에서 실제로 실리는 것이 한 번도 채점되지 않는다.
     */
    @Test
    void evaluationRun_getsTheSameContextAsProduction() {
        itemsAre(otherMemory("숫자 표기"));
        everyBodyIs("모든 수치는 정수로 표기해줘.");

        AgentState production = state("NL2SQL");
        resolver.resolveInto(production, production.getVersionId(), AgentType.NL2SQL);
        AgentState evaluation = state("TEST");
        resolver.resolveInto(evaluation, evaluation.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(evaluation))
                .isEqualTo(injected(production))
                .contains("모든 수치는 정수로 표기해줘.");
    }

    /** 한 블록 안은 우선순위 순, 같으면 등록 순이다 — 사용자가 결과를 보고 순서를 짐작할 수 있다. */
    @Test
    void itemsStandByPriorityThenByRegistration() {
        itemsAre(item(5L, AgentCustomContextKind.MEMORY, "나중 원칙", 1),
                item(6L, AgentCustomContextKind.MEMORY, "먼저 원칙", 0),
                item(7L, AgentCustomContextKind.MEMORY, "다음 원칙", 0),
                item(8L, AgentCustomContextKind.SKILL, "나중 절차", 1),
                item(9L, AgentCustomContextKind.SKILL, "먼저 절차", 0),
                item(10L, AgentCustomContextKind.SKILL, "다음 절차", 0));
        for (long id = 5L; id <= 10L; id++) {
            declaredNodes.put(id, "SQL_AGENT");
            bodyIs(String.valueOf(id), "본문 " + id);
        }
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(AgentCustomContextResolver.memoryBlock(state.getCustomMemories(), NodeType.SQL_AGENT))
                .isEqualTo("# Organization memory\n본문 6\n\n---\n\n본문 7\n\n---\n\n본문 5");
        assertThat(customOnly(state)).containsExactly("먼저 절차", "다음 절차", "나중 절차");
    }

    private static AgentCustomContext item(Long id, AgentCustomContextKind kind, String title,
                                                           int priority) {
        return AgentCustomContext.builder()
                .id(id)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(kind)
                .title(title).description(title + " 때")
                .status(AgentCustomContextStatus.ACTIVE)
                .priority(priority)
                .build();
    }

    /**
     * <b>넷째 칸이 실제로 열려 있다.</b> universe skill — domain 공통이지만 항상 실릴 필요는 없는
     * 지시 — 은 등록되고, 카탈로그에 서고, 모델이 로드해야 실린다. 한때 이 조합은 등록 자체가
     * 막혀 있었다(전략은 memory 로만).
     */
    @Test
    void universeSkill_standsInTheCatalog_andLandsOnlyAfterItIsLoaded() {
        AgentCustomContext skill = AgentCustomContext.builder()
                .id(3L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL)
                .title("재고 조회 절차").description("재고를 묻는 질문이면")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        itemsAre(skill);
        everyBodyIs("재고 테이블은 마감 이후 값만 신뢰한다.");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state))
                .as("로드 전에는 본문이 프롬프트에 없다 — 그것이 memory 와 갈리는 자리다")
                .isEmpty();
        assertThat(customOnly(state))
                .containsExactly("재고 조회 절차");

        state.loadSkillIfAbsent("재고 조회 절차");
        assertThat(AgentCustomContextResolver.withLoadedSkills(
                state.getCustomMemories(), null, state.getSkills(),
                state.getLoadedSkills()))
                .contains("# Loaded skill: 재고 조회 절차")
                .contains("마감 이후 값만 신뢰한다");
    }

    /** 안 부르면 안 실린다 — universe 라고 fail-open 으로 뒤집히지 않는다. */
    @Test
    void universeSkill_thatIsNeverLoaded_isNotInjected() {
        AgentCustomContext skill = AgentCustomContext.builder()
                .id(3L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL)
                .title("재고 조회 절차").description("재고를 묻는 질문이면")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        itemsAre(skill);
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEmpty();
    }

    /**
     * <b>이름은 프롬프트에 실리지 않는다.</b> 화면·발동 판정의 라벨이지 모델에게 주는 지시가
     * 아니며, 실으면 모델이 그것을 지시로 읽을 여지가 생긴다.
     *
     * <p>이 주장은 조용히 깨진다 — 주입 블록에 이름을 되살려도 예외가 나지 않고 답의 모양만
     * 달라진다. 그래서 실행 가능한 형태로 잠근다.
     */
    @Test
    void itemName_isNotInjectedIntoThePrompt() {
        itemsAre(otherMemory("숫자 표기"), universeMemory("분석 모드"));
        everyBodyIs("본문");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state))
                .contains("본문")
                .doesNotContain("숫자 표기")
                .doesNotContain("분석 모드");
    }

    /**
     * 시스템은 블록에 <b>산문을 붙이지 않는다</b> — 실리는 것은 등록된 본문과 경계 태그뿐이다.
     * 무엇을 지시할 수 있는지, 두 층 중 어느 쪽이 우선인지 같은 말은 그렇게 말하고 싶은 배포가
     * 자기 custom context에 쓴다. 시스템이 대신 선언하면 배포마다 다를 수 있는 정책이 코드에 박힌다.
     */
    @Test
    void systemAddsNoProseAroundTheAuthoredBody() {
        itemsAre(universeMemory("분석 모드"));
        everyBodyIs("본문");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state))
                .isEqualTo("# Organization memory\n본문");
    }

    /**
     * skill 목록도 머리와 이름·적용 조건 줄뿐이다 — 언제 당기라는 지시는 system 이 목록에 붙이지 않는다. 붙이면 한 언어로 박힌
     * 문장이 다른 판의 standard prompt 안에도 실린다.
     */
    @Test
    void skillList_holdsOnlyHeadingsAndLines() {
        assertThat(SkillCatalog.block(List.of(
                new SkillCatalog.Line("재고 조회 절차", "재고를 묻는 질문이면", "Organization skills"),
                new SkillCatalog.Line("합계행", "표를 요청하면", "User skills"))))
                .isEqualTo("# Available skills\n"
                        + "## Organization skills\n- 재고 조회 절차: 재고를 묻는 질문이면\n"
                        + "## User skills\n- 합계행: 표를 요청하면\n");
    }

    /**
     * 블록 머리는 모델이 아는 말이고, 본문은 저작자가 쓴 md 그대로 실린다 — 들여쓰거나 태그로 감싸지 않는다.
     * 같은 범위에 켜진 memory 가 여럿이면 구분선 하나로 갈린다.
     */
    @Test
    void sameScopeMemories_areSeparatedByARule_andBodiesStayVerbatim() {
        List<CustomMemory> memories = List.of(
                new CustomMemory("a", "## 표기\n- 정수로", null),
                new CustomMemory("b", "합계 행을 붙인다.", null));

        assertThat(AgentCustomContextResolver.memoryBlock(memories, null)).isEqualTo(
                "# Organization memory\n## 표기\n- 정수로\n\n---\n\n합계 행을 붙인다.");
    }

    @Test
    void noItems_leavesTheInjectionSiteEmpty_withoutAnEmptyBlock() {
        when(repository.findByVersionIdAndOwnerTypeAndOwnerKey(any(), eq(AgentCustomContextOwnerType.UNIVERSE),
                eq(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)))
                .thenReturn(List.of());
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEmpty();
    }

    @Test
    void lookupFailure_doesNotBreakTheQuery() {
        when(repository.findByVersionIdAndOwnerTypeAndOwnerKey(any(), eq(AgentCustomContextOwnerType.UNIVERSE),
                eq(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)))
                .thenThrow(new IllegalStateException("db down"));
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEmpty();
    }

    /**
     * node 를 가리지 않고 한 블록으로 실린다 — 표 구성 요구든 표기 요구든 같은 블록에 들어간다.
     * 어느 node 에 실을지를 고르는 축이 없으므로 이 블록은 어느 단계에서도 같은 내용이다.
     */
    @Test
    void applicableItems_landInOneBlock_regardlessOfWhatTheyAskFor() {
        when(repository.findByVersionIdAndOwnerTypeAndOwnerKey(any(), eq(AgentCustomContextOwnerType.UNIVERSE),
                eq(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)))
                .thenReturn(List.of(otherMemory("열 순서")));
        everyBodyIs("중량 컬럼을 금액 컬럼보다 앞에 배치해줘.");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state))
                .contains("# Organization memory")
                .contains("중량 컬럼");
    }

    /** 본문을 못 읽은 항목은 제외하되 나머지는 그대로 실린다 — 한 건의 실패가 전체를 죽이지 않는다. */
    @Test
    void unreadableBody_dropsOnlyThatItem() {
        itemsAre(otherMemory("숫자 표기"), universeMemory("분석 모드"));
        bodyIs("2", "배포 본문");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEqualTo("# Organization memory\n배포 본문");
    }

    @Test
    void bodyReadFailure_doesNotBreakTheQuery() {
        itemsAre(otherMemory("숫자 표기"));
        when(textStoreService.readBatch(eq(TextStoreEntityType.AGENT_CUSTOM_CONTEXT), any(), anyString()))
                .thenThrow(new IllegalStateException("text_store down"));
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(injected(state)).isEmpty();
    }

    /**
     * property — 본문 읽기는 항목 수와 무관하게 text_store 한 번이다. 이 해석은 매 질의 턴의 첫 LLM 호출 앞에 있어,
     * 항목마다 읽으면 memory·skill 수만큼 직렬 왕복이 그 턴의 지연에 그대로 얹힌다.
     */
    @Test
    void bodiesOfAllItems_areReadInOneTextStoreCall() {
        AgentCustomContext skill = AgentCustomContext.builder()
                .id(3L).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL).title("재고 조회 절차").description("재고를 묻는 질문이면")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        itemsAre(otherMemory("숫자 표기"), universeMemory("분석 모드"), skill);
        everyBodyIs("본문");
        AgentState state = state("NL2SQL");

        resolver.resolveInto(state, state.getVersionId(), AgentType.NL2SQL);

        assertThat(state.getCustomMemories()).hasSize(2);
        assertThat(customOnly(state)).containsExactly("재고 조회 절차");
        verify(textStoreService, times(1)).readBatch(
                eq(TextStoreEntityType.AGENT_CUSTOM_CONTEXT), any(), anyString());
        verify(textStoreService, never()).read(any(), anyString(), anyString());
    }

    /** 운영자·개인이 쓴 skill 의 이름만 — 제품 skill 은 어느 agent 에나 서므로 이 시험이 보는 축이 아니다. */
    private static List<String> customOnly(AgentState state) {
        return state.getSkills().stream().filter(k -> !k.isProduct())
                .map(SkillCatalogs.Skill::name).toList();
    }
}
