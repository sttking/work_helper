package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.tool.ToolDeferral;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 배선을 고치는 자리에서 읽는 "이 node 가 받는 것" 은 실행이 받는 것과 같다. 두 화면(Agent 화면·
 * 콘솔 대화 화면)이 같은 읽기를 보므로, 그 읽기가 실행과 어긋나면 둘 다 거짓이 된다.
 *
 * <p>잠그는 주장 셋:
 * <ul>
 *   <li>읽기가 돌려주는 system prompt 본문은 실행 resolve 가 그 node 에 싣는 본문과 같다.</li>
 *   <li>draft 로 푼 결과는 저장되지 않는다 — 고르는 중에 보는 것이지 쓰는 것이 아니다.</li>
 *   <li>실행 resolve 가 거는 복구(시스템 관리 node 의 기본 도구 보충, 빈 배선의 치유)는 읽기에도 걸린다 — 저장하지 않고.</li>
 *   <li>행이 없는 필수 node 는 실행이 backfill 로 받는 기본 도구 그대로 읽힌다 — 필수 도구만 보이고 편집기가 나머지를
 *       "꺼짐" 으로 그리지 않는다.</li>
 *   <li>draft 의 Resident 목록은 실행의 도구 싣기와 같은 판정으로 적재를 정한다 — 빈 목록은 고정 Resident 만 남기고, null 은
 *       seed 기본값이다. 화면은 적재를 따로 풀지 않고 이 답을 그린다.</li>
 *   <li>agent 는 링크하지 않았어도 링크된 도구와 함께 서는 도구를 받는다 — 읽기도 그것을 배선이 아닌 "함께 섬" 으로 싣는다.
 *       빼면 두 화면이 agent 가 실제로 받는 도구를 빠뜨리고, "없다" 고 띄우지 않는 편집기와 어긋난다.</li>
 *   <li>해석되지 않는 도구 이름도 목록에 실린다 — 안 실으면 "안 보인다" 와 "없다" 가 갈리지 않는다.</li>
 *   <li>node 목록이 말하는 주입 자리는 node 카드가 말하는 것과 같다 — 본문에서 토큰을 지운 node 에 목록은 "자리 없음" 을 띄우고,
 *       겨눈 항목이 실리는 것처럼 세지 않는다.</li>
 *   <li>skill 은 {@code Skill} 이 link 된 node 에만 "실림" 이다 — 실행은 link 없는 node 에 skill 목록을 세우지 않는다. memory 는
 *       link 와 무관하게 실린다.</li>
 *   <li>그 node 의 agent 에 같은 이름의 제품 skill 이 있는 custom skill 은 "실림" 이 아니다 — 실행이 목록에서 뺀다.</li>
 *   <li>user 소유 항목은 user 소유를 싣는 실행이 도는 node(ORCHESTRATOR)에서만 "실림" 이다 — 다른 node 는 자리·{@code Skill} link·
 *       개인 context 설정이 다 있어도 싣지 않는다.</li>
 *   <li>custom context 항목마다 그 node 를 겨누는가가 실린다 — 콘솔 대화 화면의 New session 이 기본값과 선택지를 이것으로 거른다.
 *       없으면 다른 agent 의 memory 가 기본값으로 서서, skill 만 바꾼 선택이 branch 의 BOT memory 를 이 session 에서 뺀다.</li>
 * </ul>
 *
 * Rule: PL-I7d, ACC-I4, ACC-I19
 */
class NodeContextViewServiceTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeContextViewService nodeContextViewService;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private NodeEditorService nodeEditorService;
    @Autowired private PromptManagementService promptManagementService;
    @Autowired private AgentCustomContextRepository customContextRepository;
    @Autowired private CustomContextScopes customContextScopes;
    @Autowired private SeedPromptLanguage promptLanguage;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private VersionSettingService versionSettingService;

    private static final String PROBE_TOOL = "DraftResidentProbe";

    private Long universeId;

    @BeforeEach
    void aRangeWithWiring() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    /** 모든 node 에 대해 — 어느 node 가 테스트 fixture 에서 본문을 갖는지에 기대지 않는다. */
    @Test
    void whatTheEditorShowsIsWhatTheRunReceives() {
        List<AgentStepConfig> run = nodeConfigResolver.resolve(universeId);
        assertThat(run).isNotEmpty();

        for (AgentStepConfig step : run) {
            NodeContextView view = nodeContextViewService.view(universeId, null, step.getNodeType(), null, null);

            assertThat(view.systemPrompt().content()).as("%s system", step.getNodeType())
                    .isEqualTo(step.getSystemPromptContent());
            assertThat(view.userPrompt() == null ? null : view.userPrompt().content()).as("%s user", step.getNodeType())
                    .isEqualTo(view.userPrompt() == null ? null : step.getPromptContent());
            List<String> runTools = step.getToolDefinitions() == null ? List.of()
                    : step.getToolDefinitions().stream().map(t -> t.getName()).toList();
            // 함께 서는 도구는 resolve 가 아니라 agent 조립이 얹는다 — 따로 잠근다.
            assertThat(view.tools().entries().stream().filter(e -> !e.missing() && !e.standing())
                    .map(NodeContextView.ToolEntry::name).toList())
                    .as("%s tools", step.getNodeType()).isEqualTo(runTools);
            assertThat(view.responseFormat() == null ? null : view.responseFormat().name())
                    .as("%s format", step.getNodeType())
                    .isEqualTo(step.getResponseFormat() == null ? null : step.getResponseFormat().getName());
        }
    }

    /** 자리는 선언만이 아니라 실행이 받는 본문에 토큰이 있어야 선다 — 본문에서 자리를 지운 node 에 "실림" 을 띄우지 않는다. */
    @Test
    void theSlotIsTheTokenInTheBodyTheRunReceives() {
        for (AgentStepConfig step : nodeConfigResolver.resolve(universeId)) {
            NodeContextView view = nodeContextViewService.view(universeId, null, step.getNodeType(), null, null);
            String contextName = view.contextName();

            assertThat(view.customContext().slot()).as("%s slot", step.getNodeType())
                    .isEqualTo(NodeContextViewService.declaresSlot(contextName)
                            && AbstractPromptBuilder.carriesCustomContextSlot(
                                    step.getPromptContent(), step.getSystemPromptContent()));
        }
    }

    @Test
    void theNodeListJudgesTheSlotByTheBodyAsTheNodeCardDoes() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long branchId = versionService.createBranchForUniverse(universeId, "noslot", "noslot", "tester").getVersionId();
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "for queries", null,
                "정수로 답한다", branchId, Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT), "tester");
        NodeConfig sqlAgent = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        PromptCreateRequestDto withoutToken = new PromptCreateRequestDto();
        withoutToken.setPromptName(sqlAgent.getContextName());
        withoutToken.setDescription("without slot");
        withoutToken.setContent("정수로만 답한다");
        promptManagementService.createPrompt(withoutToken, branchId);
        sqlAgent.setSystemPromptDescription("without slot");
        sqlAgent.setUserPromptDescription("without slot");
        nodeConfigEditService.save(universeId, sqlAgent);

        NodeRowView.CustomContextLoad listed = rowOf(branchId, NodeType.SQL_AGENT).customContext();

        assertThat(NodeContextViewService.declaresSlot(sqlAgent.getContextName())).as("the type still declares it").isTrue();
        assertThat(listed.targeting()).isEqualTo(1);
        assertThat(listed.slot()).isFalse();
        for (NodeAgentGroup group : nodeEditorService.groups(universeId, branchId)) {
            for (NodeRowView row : group.nodes()) {
                if (row.customContext() == null) continue;
                NodeContextView card = nodeContextViewService.view(universeId, branchId, row.nodeType(), null, null);
                assertThat(row.customContext().slot()).as("%s slot", row.nodeType())
                        .isEqualTo(card.customContext().slot());
            }
        }
    }

    private NodeRowView rowOf(Long versionId, NodeType nodeType) {
        return nodeEditorService.groups(universeId, versionId).stream()
                .flatMap(g -> g.nodes().stream())
                .filter(r -> r.nodeType() == nodeType)
                .findFirst().orElseThrow();
    }

    @Test
    void aDraftIsResolvedButNeverSaved() {
        Long branchId = versionService.createBranchForUniverse(universeId, "draft", "draft", "tester").getVersionId();
        NodeConfig sqlAgent = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        sqlAgent.setToolNameList(List.of("RetiredToolName", "AnotherName"));
        nodeConfigEditService.save(universeId, sqlAgent);
        NodeConfig before = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();

        NodeContextView view = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, "", List.of(), null), null);

        assertThat(view.systemPrompt().description()).isNull();
        assertThat(view.systemPrompt().content()).isNull();
        assertThat(view.tools().entries()).isEmpty();
        NodeConfig after = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        assertThat(after.getToolNameList()).containsExactly("RetiredToolName", "AnotherName");
        assertThat(after.getSystemPromptDescription()).isEqualTo(before.getSystemPromptDescription());
    }

    @Test
    void aSystemManagedNodeIsShownWithTheDefaultToolsTheRunAdds_withoutSavingThem() {
        Long branchId = versionService.createBranchForUniverse(universeId, "repair", "repair", "tester").getVersionId();
        // seed 가 PROSPECTOR 기본으로 단 도구 하나를 이 version 에 세운다 — 실행 resolve 가 빠진 node 에 다시 붙이는 대상이다.
        String probe = "SuggestAddExpression";
        toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(probe).description(probe)
                .parameters("{\"type\":\"object\"}").status(PromptStatus.ACTIVE).build());
        NodeConfig prospector = nodeConfigEditService.configOf(universeId, branchId, NodeType.PROSPECTOR)
                .orElseThrow();
        List<String> defaults = List.of(probe);
        prospector.setToolNameList(List.of());
        nodeConfigEditService.save(universeId, prospector);

        NodeContextView view = nodeContextViewService.view(universeId, branchId, NodeType.PROSPECTOR,
                null, null);

        assertThat(view.tools().entries()).extracting(NodeContextView.ToolEntry::name)
                .as("실행은 빠진 기본 도구를 다시 붙여 받는다").containsAll(defaults);
        NodeConfig stored = nodeConfigEditService.configOf(universeId, branchId, NodeType.PROSPECTOR)
                .orElseThrow();
        assertThat(stored.getToolNameList()).as("읽기는 저장하지 않는다").isEmpty();
    }

    @Test
    void aRequiredNodeWithoutARowIsReadWithTheDefaultToolsTheRunBackfills() {
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "norow", "norow", "tester");
        Long branchId = branch.getVersionId();
        // SQL_AGENT 에 기본으로 붙지만 필수는 아닌 도구 — 필수 도구는 배선과 무관하게 실려 둘을 가르지 못한다.
        String defaultTool = ToolName.GET_TABLE_SCHEMA.wire();
        if (toolMainRepository.findByVersionIdAndToolNameAndStatus(branchId, defaultTool, PromptStatus.ACTIVE).isEmpty()) {
            toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(defaultTool).description(defaultTool)
                    .parameters("{\"type\":\"object\"}").status(PromptStatus.ACTIVE).build());
        }
        nodeConfigRepository.deleteByVersionIdAndNodeType(branchId, NodeType.SQL_AGENT);
        // PR 이 열린 version 에는 backfill 이 저장되지 않아 행이 없는 채로 남는다.
        branch.openPullRequest("norow", null, "tester", LocalDateTime.now());
        layerVersionRepository.save(branch);

        NodeContextView view = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT, null, null);
        AgentStepConfig run = nodeConfigResolver.resolve(universeId, branchId).stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT).findFirst().orElseThrow();

        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)).isEmpty();
        assertThat(run.getToolDefinitions()).extracting(t -> t.getName()).contains(defaultTool);
        assertThat(view.tools().entries().stream().filter(e -> !e.missing()).map(NodeContextView.ToolEntry::name).toList())
                .isEqualTo(run.getToolDefinitions().stream().map(t -> t.getName()).toList());
        assertThat(nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT).tools())
                .filteredOn(c -> c.name().equals(defaultTool))
                .singleElement().satisfies(c -> {
                    assertThat(c.on()).isTrue();
                    assertThat(c.tag()).isEmpty();
                });
    }

    @Test
    void aDraftResidentListDecidesLoadingTheWayTheRunDoes() {
        Long mainId = versionService.findMainVersionForUniverse(universeId).orElseThrow().getVersionId();
        for (String name : List.of(PROBE_TOOL, ToolName.SKILL.wire())) {
            if (toolMainRepository.findByVersionIdAndToolNameAndStatus(mainId, name, PromptStatus.ACTIVE).isEmpty()) {
                toolMainRepository.save(ToolMain.builder().versionId(mainId).toolName(name).description(name)
                        .parameters("{\"type\":\"object\"}").status(PromptStatus.ACTIVE).build());
            }
        }
        nodeConfigResolver.evictCache(universeId);
        List<String> wired = List.of(PROBE_TOOL, ToolName.SKILL.wire());

        assertThat(loading(wired, List.of())).containsExactly(entry(PROBE_TOOL, false), entry(ToolName.SKILL.wire(), true));
        assertThat(loading(wired, List.of(PROBE_TOOL))).containsExactly(entry(PROBE_TOOL, true), entry(ToolName.SKILL.wire(), true));
        assertThat(ToolDeferral.defaultResident(NodeType.SQL_AGENT)).doesNotContain(PROBE_TOOL);
        assertThat(loading(wired, null)).containsExactly(entry(PROBE_TOOL, false), entry(ToolName.SKILL.wire(), true));
    }

    private Map<String, Boolean> loading(List<String> wired, List<String> residentTools) {
        NodeOverride draft = new NodeOverride();
        draft.setResidentTools(residentTools);
        NodeContextView view = nodeContextViewService.view(universeId, null, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, wired, draft), null);
        Map<String, Boolean> loading = new LinkedHashMap<>();
        view.tools().entries().forEach(e -> {
            assertThat(e.missing()).as(e.name()).isFalse();
            loading.put(e.name(), e.resident());
        });
        return loading;
    }

    @Test
    void theAgentIsReadWithTheToolsThatStandWithALinkedOne() {
        Long branchId = versionService.createBranchForUniverse(universeId, "standing", "standing", "tester").getVersionId();
        String carrier = ToolName.EDIT_TRAINING.wire();
        String companion = ToolName.READ_TRAINING.wire();
        for (String name : List.of(carrier, companion, ToolName.CREATE_BRANCH.wire())) {
            if (toolMainRepository.findByVersionIdAndToolNameAndStatus(branchId, name, PromptStatus.ACTIVE).isEmpty()) {
                toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(name).description(name)
                        .parameters("{\"type\":\"object\"}").status(PromptStatus.ACTIVE).build());
            }
        }

        NodeContextView view = nodeContextViewService.view(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch(null, null, List.of(carrier), null), null);
        NodeContextView sqlAgent = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, List.of(carrier), null), null);

        assertThat(view.tools().entries())
                .extracting(NodeContextView.ToolEntry::name, NodeContextView.ToolEntry::missing,
                        NodeContextView.ToolEntry::standing)
                .contains(tuple(carrier, false, false), tuple(companion, false, true))
                .doesNotContain(tuple(companion, false, false));
        assertThat(view.tools().entries()).extracting(NodeContextView.ToolEntry::name)
                .as("함께 선 도구는 배선 뒤에 한 번만 선다").doesNotHaveDuplicates()
                .endsWith(view.tools().entries().stream().filter(NodeContextView.ToolEntry::standing)
                        .map(NodeContextView.ToolEntry::name).toArray(String[]::new));
        assertThat(sqlAgent.tools().entries()).noneMatch(NodeContextView.ToolEntry::standing);
    }

    @Test
    void aNameThatDoesNotResolveStillAppearsInTheList() {
        NodeContextView view = nodeContextViewService.view(universeId, null, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, List.of("RetiredToolName"), null), null);

        assertThat(view.tools().entries())
                .extracting(NodeContextView.ToolEntry::name, NodeContextView.ToolEntry::missing)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("RetiredToolName", true));
    }

    @Test
    void aSkillLoadsOnlyIntoANodeWithTheSkillToolLinked() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long branchId = versionService.createBranchForUniverse(universeId, "skilllink", "skilllink", "tester").getVersionId();
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "integers", null,
                "정수로 답한다", branchId, Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT), "tester");
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "monthly sales",
                "월별 매출을 볼 때", "본문", branchId, Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT), "tester");
        NodeConfig sqlAgent = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        PromptCreateRequestDto withToken = new PromptCreateRequestDto();
        withToken.setPromptName(sqlAgent.getContextName());
        withToken.setDescription("with slot");
        withToken.setContent("정수로만 답한다\n{custom_context}");
        promptManagementService.createPrompt(withToken, branchId);
        sqlAgent.setSystemPromptDescription("with slot");
        sqlAgent.setUserPromptDescription("with slot");
        nodeConfigEditService.save(universeId, sqlAgent);
        List<String> wired = sqlAgent.getToolNameList().stream().filter(n -> !ToolName.SKILL.matches(n)).toList();
        List<String> linked = new ArrayList<>(wired);
        linked.add(ToolName.SKILL.wire());

        NodeContextView.CustomContext without = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, wired, null), null).customContext();
        NodeContextView.CustomContext with = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, linked, null), null).customContext();

        assertThat(without.slot()).isTrue();
        assertThat(without.skillPull()).isFalse();
        assertThat(without.entries())
                .extracting(NodeContextView.CustomContextEntry::title, NodeContextView.CustomContextEntry::loads)
                .containsExactlyInAnyOrder(tuple("integers", true), tuple("monthly sales", false));
        assertThat(with.skillPull()).isTrue();
        assertThat(with.entries())
                .extracting(NodeContextView.CustomContextEntry::title, NodeContextView.CustomContextEntry::loads)
                .containsExactlyInAnyOrder(tuple("integers", true), tuple("monthly sales", true));
    }

    @Test
    void aSkillNamedLikeAProductSkillOfTheNodesAgentDoesNotLoad() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long branchId = versionService.createBranchForUniverse(universeId, "shadow", "shadow", "tester").getVersionId();
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "monthly sales",
                "월별 매출을 볼 때", "본문", branchId, Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT), "tester");
        AgentCustomContext stored = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL,
                "before upgrade", "분석할 때", "본문", branchId, Set.of(AgentType.NL2SQL),
                Set.of(NodeType.SQL_AGENT), "tester");
        // 등록·rename 은 제품 skill 의 이름을 거부한다 — 업그레이드가 새로 들인 제품 skill 과 겹친 저장분을 그 길 밖에서 만든다.
        String productSkill = ProductSkills.forAgent(AgentType.NL2SQL, promptLanguage.code()).get(0).name();
        customContextScopes.carry(stored, productSkill);
        stored.update(productSkill, stored.getDescription(), null);
        customContextRepository.saveAndFlush(stored);
        NodeConfig sqlAgent = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        PromptCreateRequestDto withToken = new PromptCreateRequestDto();
        withToken.setPromptName(sqlAgent.getContextName());
        withToken.setDescription("with slot");
        withToken.setContent("정수로만 답한다\n{custom_context}");
        promptManagementService.createPrompt(withToken, branchId);
        sqlAgent.setSystemPromptDescription("with slot");
        sqlAgent.setUserPromptDescription("with slot");
        nodeConfigEditService.save(universeId, sqlAgent);
        List<String> linked = new ArrayList<>(sqlAgent.getToolNameList().stream()
                .filter(n -> !ToolName.SKILL.matches(n)).toList());
        linked.add(ToolName.SKILL.wire());

        NodeContextView.CustomContext cc = nodeContextViewService.view(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, linked, null), null).customContext();

        assertThat(cc.skillPull()).isTrue();
        assertThat(cc.entries())
                .extracting(NodeContextView.CustomContextEntry::title,
                        NodeContextView.CustomContextEntry::productSkillName, NodeContextView.CustomContextEntry::loads)
                .containsExactlyInAnyOrder(tuple("monthly sales", false, true), tuple(productSkill, true, false));
    }

    @Test
    void eachCustomContextEntrySaysWhetherItTargetsTheNode() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long branchId = versionService.createBranchForUniverse(universeId, "cc", "cc", "tester").getVersionId();
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "for queries", null,
                "정수로 답한다", branchId, Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT), "tester");
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY, "for the bot", null,
                "짧게 답한다", branchId, Set.of(AgentType.BOT), Set.of(NodeType.QUVI_BOT), "tester");

        NodeContextView view = nodeContextViewService.view(universeId, branchId, NodeType.QUVI_BOT, null, null);

        assertThat(view.customContext().entries())
                .extracting(NodeContextView.CustomContextEntry::title, NodeContextView.CustomContextEntry::targetsNode)
                .containsExactlyInAnyOrder(tuple("for queries", false), tuple("for the bot", true));
    }
}
