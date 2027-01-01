package com.daquv.quvi.service.agent;

import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — node 배선 편집기는 <b>고를 수 있는 값만</b> 내보이고, 돌려받은 값이 실재하는지
 * 코어가 판정한다. 그리고 배선 이름 중 코드가 정하는 것(contextName)은 이 표면으로도, SL import 로도 고칠 수 없다.
 *
 * <p>잠그는 주장 일곱:
 * <ul>
 *   <li>contextName 은 편집 대상이 아니다 — 그것은 프롬프트와 response format 을 함께 가리켜,
 *       한 글자만 틀려도 그 node 가 둘을 동시에 잃고 조용히 돈다.</li>
 *   <li>SL import 는 file 의 contextName 을 적지 않는다 — 있는 행은 제 값을 지키고, 새 행은 제품 기본을 받는다.</li>
 *   <li>카탈로그에 없는 프롬프트 description 과 도구 이름은 거절이다 — 통과시키면 실행 시
 *       로그 한 줄만 남기고 탈락한다. SL import 는 같은 기준으로 그 값을 경고와 함께 버린다.</li>
 *   <li>편집기를 여는 것은 읽기다 — 꺼진 optional node 가 열어본 것만으로 켜지지 않는다.</li>
 *   <li>목록에는 꺼진 optional node 도 실린다 — 안 실으면 그 node 를 켜는 자리가 화면에 없다.</li>
 *   <li>부르는 곳이 없는 node 는 새로 켜는 자리에 서지 않는다 — 켜도 아무것도 돌지 않는다. 저장된 행이 있으면 그 행은
 *       보인다(지우거나 확인할 자리).</li>
 *   <li>node 의 필수 도구는 배선에 없어도 켜진 것으로 보이고 실행이 싣는다 — 빼는 저장은 거절이다.</li>
 * </ul>
 *
 * Rule: PL-I1, PL-I7, PL-I7b, PL-I7c, PL-I11
 */
class NodeEditorSurfaceTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeEditorService nodeEditorService;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private SlVersionService versionService;
    @Autowired private WiringVersioning wiringVersioning;
    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private ApplicationContext context;

    private Long universeId;
    private Long branchId;

    /**
     * 행위자를 세우지 않는다 — 그것이 이 클래스가 함께 잠그는 주장이다(아래 참조). 배선도 프롬프트
     * 카탈로그도 <b>범위</b>에서 오므로 SecurityContext 없이 성립해야 한다. 배선은 version 의 값이라 고치는 것은
     * branch 위에서다.
     */
    @BeforeEach
    void aRangeWithWiring() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
        branchId = versionService.createBranchForUniverse(universeId, "wiring", "edit wiring", "tester")
                .getVersionId();
    }

    /** 그 값을 실을 자리가 patch 에 없다 — 없는 것이 이 묶음의 요점이다. */
    @Test
    void contextNameCannotBeSentThroughTheEditSeam() {
        assertThat(NodeConfigPatch.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .doesNotContain("contextName");
    }

    @Test
    void savingLeavesContextNameAsTheCodeSetIt() {
        String before = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow().getContextName();

        nodeEditorService.apply(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch(null, null, null, null));

        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT))
                .get().extracting(NodeConfig::getContextName).isEqualTo(before);
    }

    /** 손으로 고친 file·키가 빠진 file 이 export/import 왕복으로 그 이름을 바꾸거나 지우지 못한다. */
    @Test
    void importingWiringLeavesContextNameAsTheProductSetIt() {
        String bot = contextNameOf(NodeType.QUVI_BOT);
        String sql = contextNameOf(NodeType.SQL_AGENT);
        nodeConfigEditService.delete(universeId, branchId, NodeType.LABEL);
        List<String> warnings = new ArrayList<>();

        wiringVersioning.importNodes(branchId, List.of(
                Map.of("nodeType", NodeType.QUVI_BOT.name(), "contextName", bot + "_typo"),
                Map.of("nodeType", NodeType.SQL_AGENT.name()),
                Map.of("nodeType", NodeType.LABEL.name(), "contextName", "hand_written")),
                warnings);

        assertThat(contextNameOf(NodeType.QUVI_BOT)).isEqualTo(bot);
        assertThat(contextNameOf(NodeType.SQL_AGENT)).isEqualTo(sql).isNotBlank();
        assertThat(contextNameOf(NodeType.LABEL))
                .isEqualTo(NodeType.LABEL.getDefaultContextName());
        assertThat(warnings).hasSize(2)
                .anySatisfy(w -> assertThat(w).contains("QUVI_BOT", bot + "_typo"))
                .anySatisfy(w -> assertThat(w).contains("LABEL", "hand_written"));
    }

    /** 다른 배포에서 온 file·손으로 고친 file 의 값이 편집기가 거절하는 배선으로 서지 않는다. 행에 이미 있는 값은 통과한다. */
    @Test
    void importingWiringDropsValuesOutsideTheCatalogWithAWarning() {
        NodeConfig bot = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT).orElseThrow();
        String live = promptMainRepository.save(PromptMain.builder().versionId(branchId)
                .promptName(bot.getContextName()).description("이 배포의 설명").status(PromptStatus.ACTIVE).build())
                .getDescription();
        String liveTool = ToolName.LIST_TABLES.wire();
        String unhandled = ToolName.REPORT_ANOMALY.wire();
        for (String name : List.of(liveTool, unhandled)) {
            toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(name)
                    .description("d").parameters("{}").status(PromptStatus.ACTIVE).build());
        }
        bot.setSystemPromptDescription(null);
        bot.setUserPromptDescription("배포가 물려받은 옛 설명");
        bot.setToolNameList(List.of("RetiredToolName"));
        nodeConfigEditService.save(universeId, bot);
        List<String> warnings = new ArrayList<>();

        wiringVersioning.importNodes(branchId, List.of(Map.of(
                "nodeType", NodeType.QUVI_BOT.name(),
                "systemPromptDescription", "존재하지 않는 설명",
                "userPromptDescription", "배포가 물려받은 옛 설명",
                "toolNames", List.of(liveTool, "RetiredToolName", unhandled, "NoSuchToolAnywhere"))), warnings);

        NodeConfig after = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow();
        assertThat(after.getSystemPromptDescription()).isNull();
        assertThat(after.getUserPromptDescription()).isEqualTo("배포가 물려받은 옛 설명");
        assertThat(after.getToolNameList()).containsExactly(liveTool, "RetiredToolName");
        assertThat(warnings).hasSize(3)
                .anySatisfy(w -> assertThat(w).contains("QUVI_BOT", "존재하지 않는 설명"))
                .anySatisfy(w -> assertThat(w).contains("QUVI_BOT", unhandled))
                .anySatisfy(w -> assertThat(w).contains("QUVI_BOT", "NoSuchToolAnywhere"));

        wiringVersioning.importNodes(branchId, List.of(Map.of(
                "nodeType", NodeType.QUVI_BOT.name(), "systemPromptDescription", live)), warnings);

        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT))
                .get().extracting(NodeConfig::getSystemPromptDescription).isEqualTo(live);
        assertThat(warnings).hasSize(3);
    }

    private String contextNameOf(NodeType nodeType) {
        return nodeConfigEditService.configOf(universeId, branchId, nodeType).orElseThrow().getContextName();
    }

    @Test
    void aPromptDescriptionOutsideTheCatalogIsRefused() {
        assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch(null, "존재하지 않는 설명", null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such prompt");
    }

    /** 이미 저장돼 있는 값은 통과한다 — 아니면 stale 매핑이 도구 수정을 인질로 잡는다. */
    @Test
    void theStoredDescriptionRoundTripsEvenIfTheCatalogLostIt() {
        NodeConfig nc = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow();
        nc.setSystemPromptDescription("배포가 물려받은 옛 설명");
        nodeConfigEditService.save(universeId, nc);

        nodeEditorService.apply(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch(null, "배포가 물려받은 옛 설명", null, null));

        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT))
                .get().extracting(NodeConfig::getSystemPromptDescription)
                .isEqualTo("배포가 물려받은 옛 설명");
    }

    /** 두 칸은 한 선택지 목록을 그린다 — 한 칸에 저장된 옛 값을 다른 칸에 골라도 목록과 같게 통과한다. import 도 같다. */
    @Test
    void theStoredDescriptionIsAcceptedInEitherPromptSlot() {
        NodeConfig nc = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow();
        nc.setSystemPromptDescription("배포가 물려받은 옛 설명");
        nc.setUserPromptDescription(null);
        nodeConfigEditService.save(universeId, nc);

        nodeEditorService.apply(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch("배포가 물려받은 옛 설명", "", null, null));

        NodeConfig applied = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow();
        assertThat(applied.getUserPromptDescription()).isEqualTo("배포가 물려받은 옛 설명");
        assertThat(applied.getSystemPromptDescription()).isNull();

        List<String> warnings = new ArrayList<>();
        wiringVersioning.importNodes(branchId, List.of(Map.of(
                "nodeType", NodeType.QUVI_BOT.name(),
                "systemPromptDescription", "배포가 물려받은 옛 설명")), warnings);

        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT))
                .get().extracting(NodeConfig::getSystemPromptDescription).isEqualTo("배포가 물려받은 옛 설명");
        assertThat(warnings).isEmpty();
    }

    /** 저장된 값은 살아 있지 않아도 선택지에 사유 꼬리표를 달고 선다 — 빠지면 그 칸은 "안 걸었다" 로 보인다. */
    @Test
    void theStoredDescriptionTheCatalogLostIsListedWithAReasonTag() {
        NodeConfig nc = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT)
                .orElseThrow();
        nc.setSystemPromptDescription("배포가 물려받은 옛 설명");
        nodeConfigEditService.save(universeId, nc);

        List<PromptChoiceView> choices = nodeEditorService
                .editor(universeId, branchId, NodeType.QUVI_BOT).promptChoices();

        assertThat(choices).filteredOn(c -> !c.tag().isEmpty())
                .extracting(PromptChoiceView::description, PromptChoiceView::tag)
                .containsExactly(tuple("배포가 물려받은 옛 설명", "(!) not in this scope"));
    }

    @Test
    void aToolNameThatIsNeitherInTheCatalogNorStoredIsRefused() {
        assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, List.of("NoSuchToolAnywhere"), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such tool");
    }

    @Test
    void aRequiredToolStandsWithoutBeingWired_andASaveWithoutItIsRefused() {
        wireExecuteSqlOnSqlAgent(false);

        assertThat(nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT).tools())
                .filteredOn(t -> t.name().equals("ExecuteSql")).singleElement()
                .satisfies(t -> assertThat(t.on() && t.required()).isTrue());
        assertThat(AgentStepConfig.linkedToolDefinitions(nodeConfigResolver.resolve(universeId, branchId),
                NodeType.SQL_AGENT)).extracting(ToolDefinition::getName).contains("ExecuteSql");
        assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ExecuteSql");
    }

    /** 런타임은 2 미만을 끔으로 읽는다 — 받아 두면 적은 값이 아무 일도 하지 않는데 화면에는 걸려 있다. 빈 칸은 끔이라 통과한다. */
    @Test
    void aStallCountBelowTwoIsRefused_twoOrBlankIsSaved() {
        for (int value : new int[] {0, 1}) {
            NodeOverride low = new NodeOverride();
            low.setSameToolWarnAfter(value);
            assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                    new NodeConfigPatch(null, null, null, low)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("sameToolWarnAfter must be 2 or more");
        }
        NodeOverride warn = new NodeOverride();
        warn.setNoProgressWarnAfter(1);
        assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.QUVI_BOT,
                new NodeConfigPatch(null, null, null, warn)))
                .hasMessageContaining("noProgressWarnAfter must be 2 or more");

        NodeOverride ok = new NodeOverride();
        ok.setSameToolWarnAfter(2);
        nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, null, ok));

        NodeOverride saved = nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT).override();
        assertThat(saved.getSameToolWarnAfter()).isEqualTo(2);
        assertThat(saved.getNoProgressWarnAfter()).isNull();
    }

    /**
     * 헛도는 loop 선택지 6개는 저장한 값(true·false·빈 칸, 숫자·빈 칸)이 다시 열 때 그대로 읽힌다. 거절된 Apply 는 저장된 값을 건드리지 않고,
     * override 를 싣지 않은 Apply(prompt·tool 만 고친 것)도 그대로 둔다.
     */
    @Test
    void theLoopGuardFieldsRoundTrip_andARefusedOrOverrideLessApplyKeepsThem() {
        NodeOverride chosen = new NodeOverride();
        chosen.setNoProgressWarnAfter(3);
        chosen.setSameToolWarnAfter(null);
        chosen.setFinalOnLimit(true);
        chosen.setFinalAfterDataResponse(false);
        chosen.setTextToolCallGuard(null);
        chosen.setLengthRetryNudge(true);
        nodeEditorService.apply(universeId, branchId, NodeType.ORCHESTRATOR,
                new NodeConfigPatch(null, null, null, chosen));

        assertSavedLoopGuard(3, null, true, false, null, true);

        NodeOverride refused = new NodeOverride();
        refused.setSameToolWarnAfter(1);
        refused.setFinalOnLimit(false);
        assertThatThrownBy(() -> nodeEditorService.apply(universeId, branchId, NodeType.ORCHESTRATOR,
                new NodeConfigPatch(null, null, null, refused)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sameToolWarnAfter must be 2 or more: 1");
        assertSavedLoopGuard(3, null, true, false, null, true);

        nodeEditorService.apply(universeId, branchId, NodeType.ORCHESTRATOR,
                new NodeConfigPatch(null, null, null, null));
        assertSavedLoopGuard(3, null, true, false, null, true);

        NodeOverride flipped = new NodeOverride();
        flipped.setSameToolWarnAfter(2);
        flipped.setFinalOnLimit(false);
        flipped.setFinalAfterDataResponse(true);
        flipped.setTextToolCallGuard(false);
        nodeEditorService.apply(universeId, branchId, NodeType.ORCHESTRATOR,
                new NodeConfigPatch(null, null, null, flipped));
        assertSavedLoopGuard(null, 2, false, true, false, null);
    }

    private void assertSavedLoopGuard(Integer noProgress, Integer sameTool, Boolean finalOnLimit,
                                      Boolean afterDataResponse, Boolean textToolCallGuard, Boolean lengthRetryNudge) {
        NodeOverride saved = nodeEditorService.editor(universeId, branchId, NodeType.ORCHESTRATOR).override();
        assertThat(saved).isNotNull();
        assertThat(saved.getNoProgressWarnAfter()).isEqualTo(noProgress);
        assertThat(saved.getSameToolWarnAfter()).isEqualTo(sameTool);
        assertThat(saved.getFinalOnLimit()).isEqualTo(finalOnLimit);
        assertThat(saved.getFinalAfterDataResponse()).isEqualTo(afterDataResponse);
        assertThat(saved.getTextToolCallGuard()).isEqualTo(textToolCallGuard);
        assertThat(saved.getLengthRetryNudge()).isEqualTo(lengthRetryNudge);
    }

    /** 빈 목록("전부 Deferred")과 null("기본값을 따름")은 다른 값이다 — 저장이 둘을 뭉치면 운영자가 고른 것이 사라진다. */
    @Test
    void residentToolsRoundTrip_theEmptyListStaysDistinctFromUnset_andNamesAreTidied() {
        NodeOverride override = new NodeOverride();
        override.setResidentTools(java.util.Arrays.asList(" GetTableSchema ", "", null, "GetTableSchema", "ExecuteSql"));
        nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, null, override));

        assertThat(nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT)
                .override().getResidentTools()).containsExactly("GetTableSchema", "ExecuteSql");

        NodeOverride none = new NodeOverride();
        none.setResidentTools(List.of());
        nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, null, none));

        assertThat(nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT)
                .override().getResidentTools()).isEmpty();

        nodeEditorService.apply(universeId, branchId, NodeType.SQL_AGENT,
                new NodeConfigPatch(null, null, null, new NodeOverride()));

        // 항목이 하나도 없으면 override 자체가 저장되지 않는다.
        assertThat(nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT).override()).isNull();
    }

    @Test
    void theEditorOffersTheSeedResidencyAsTheDefault_forToolCallingNodesOnly() {
        NodeEditorView sql = nodeEditorService.editor(universeId, branchId, NodeType.SQL_AGENT);
        assertThat(sql.residentDefaults()).contains("GetTableSchema", "ExecuteSql");
        assertThat(sql.residentPinned()).containsExactlyInAnyOrder("Skill", "AskUserQuestion");

        NodeEditorView single = nodeEditorService.editor(universeId, branchId, NodeType.LABEL);
        assertThat(single.residentDefaults()).isEmpty();
        assertThat(single.residentPinned()).isEmpty();
    }

    @Test
    void openingTheEditorDoesNotTurnAnOptionalNodeOn() {
        nodeConfigEditService.delete(universeId, branchId, NodeType.LABEL);

        NodeEditorView view = nodeEditorService.editor(universeId, branchId, NodeType.LABEL);

        assertThat(view.enabled()).isFalse();
        assertThat(nodeConfigEditService.configOf(universeId, branchId, NodeType.LABEL)).isEmpty();
    }

    /** Orchestrator 는 QUVI 의 MCP 서버(데이터 표면)를 client 로 부른다 — 그 서버를 켠 배포의 Orchestrator node 만 그 행을 비춘다. */
    @Test
    void onlyTheOrchestratorNodeOfADeploymentWithTheMcpServerShowsTheBuiltinMcpRows() {
        wireExecuteSqlOnSqlAgent(true);
        assertThat(editorService(false).editor(universeId, branchId, NodeType.ORCHESTRATOR).builtinMcps())
                .isEmpty();

        NodeEditorService withMcpServer = editorService(true);
        List<BuiltinMcpView> rows =
                withMcpServer.editor(universeId, branchId, NodeType.ORCHESTRATOR).builtinMcps();
        assertThat(rows).extracting(BuiltinMcpView::name).containsExactly("quvi-data");
        assertThat(rows.get(0).tools()).contains("MakeDataResponse", "ExecuteSql", "CreateDataEndpoint", "CallDataEndpoint");
        assertThat(withMcpServer.editor(universeId, branchId, NodeType.SQL_AGENT).builtinMcps())
                .isEmpty();
    }

    /**
     * 데이터 표면은 SQL_AGENT 에 link 된 질의 agent 도구만, 받는 곳이 있을 때만 알림 도구를 낸다 — 행도 그 Version 의 배선을 따른다.
     * 그 node 의 필수 도구(ExecuteSql)는 배선에서 빠져 있어도 link 된 것으로 선다.
     */
    @Test
    void theBuiltinMcpRowListsOnlyTheQueryAgentToolsLinkedOnThisVersion_andNoNotificationToolWithoutRecipients() {
        wireOnSqlAgent(ToolName.RETRIEVE_CODE_MAPPING, false);
        wireOnSqlAgent(ToolName.EXECUTE_SQL, false);

        List<String> tools = editorService(true).editor(universeId, branchId, NodeType.ORCHESTRATOR)
                .builtinMcps().get(0).tools();

        assertThat(tools).contains("MakeDataResponse", "ListTables", "ExecuteSql")
                .doesNotContain("RetrieveCodeMapping", "SendNotification");
    }

    private void wireExecuteSqlOnSqlAgent(boolean linked) {
        wireOnSqlAgent(ToolName.EXECUTE_SQL, linked);
    }

    // 도구는 이 Version 에 있고, SQL_AGENT 에 link 되었는지만 다르다.
    private void wireOnSqlAgent(ToolName tool, boolean linked) {
        String name = tool.wire();
        if (context.getBean(ToolService.class).findActiveByScope(branchId).stream()
                .noneMatch(t -> name.equals(t.getToolName()))) {
            toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(name)
                    .description("d").parameters("{}").status(PromptStatus.ACTIVE).build());
        }
        NodeConfig sqlAgent = nodeConfigEditService.draftOf(universeId, branchId, NodeType.SQL_AGENT);
        List<String> names = new ArrayList<>(sqlAgent.getToolNameList());
        names.removeIf(tool::matches);
        if (linked) {
            names.add(name);
        }
        sqlAgent.setToolNameList(names);
        nodeConfigEditService.save(universeId, sqlAgent);
    }

    // 공유 context 의 bean 을 고치지 않고 따로 세운다 — 그 bean 은 같은 context 를 쓰는 다른 클래스와 함께 돈다.
    private NodeEditorService editorService(boolean mcpServerEnabled) {
        return new NodeEditorService(nodeConfigEditService, nodeConfigResolver,
                context.getBean(PromptService.class), context.getBean(ToolService.class),
                context.getBean(McpToolService.class), context.getBean(NodeToolRefLegibility.class),
                context.getBean(ToolPolicyService.class), context.getBean(ContextVersionResolver.class),
                context.getBean(NativeToolDefaults.class), context.getBean(AgentCustomContextRepository.class),
                context.getBean(CustomContextScopes.class), context.getBean(DecisionHeadRepository.class),
                context.getBean(NotificationGate.class),
                mcpServerEnabled);
    }

    @Test
    void theListCarriesOptionalNodesThatAreOff() {
        nodeConfigEditService.delete(universeId, branchId, NodeType.LABEL);

        List<NodeRowView> nl2sql = nodeEditorService.groups(universeId, branchId).stream()
                .filter(group -> group.agentType() == AgentType.NL2SQL)
                .findFirst().orElseThrow().nodes();

        assertThat(nl2sql).anySatisfy(row -> {
            assertThat(row.nodeType()).isEqualTo(NodeType.LABEL);
            assertThat(row.enabled()).isFalse();
        });
    }

    /** 목록은 pipeline 별로 갈린다 — 한 목록에 쏟으면 채팅 경로에 없는 node 가 그 사이에 섞인다. */
    @Test
    void nodesAreGroupedByTheirOwnAgent() {
        List<NodeAgentGroup> groups = nodeEditorService.groups(universeId, branchId);

        assertThat(groups).extracting(NodeAgentGroup::agentType)
                .containsExactly(AgentType.values());
        assertThat(groupOf(groups, AgentType.UTILITY))
                .extracting(NodeRowView::nodeType)
                .contains(NodeType.UTTERANCE_REWRITE)
                .doesNotContain(NodeType.SQL_AGENT, NodeType.LABEL,
                        NodeType.PROSPECTOR);
        assertThat(groupOf(groups, AgentType.BOT))
                .extracting(NodeRowView::nodeType)
                .contains(NodeType.QUVI_BOT, NodeType.PROSPECTOR);
        assertThat(groupOf(groups, AgentType.NL2SQL))
                .extracting(NodeRowView::nodeType)
                .contains(NodeType.LABEL);
    }

    /**
     * 목록의 값은 저장된 배선이다 — 이 칸들이 늘 비어 있던 것이 이 표면의 첫 결함이었다.
     *
     * <p>도구 이름을 저장 경로가 아니라 손으로 박는 이유는 두 가지다: 표시를 보는 테스트라
     * 카탈로그에 무엇이 실려 있는지에 기대고 싶지 않고, <b>해석 안 되는 이름도 목록에 뜨는가</b>가
     * 함께 잠긴다 — 그것이 안 보이던 것이 "24개 중 21개가 조용히 탈락" 사고였다.
     */
    @Test
    void theListShowsWhatIsActuallyWired() {
        NodeConfig sqlAgent = nodeConfigEditService.configOf(universeId, branchId, NodeType.SQL_AGENT)
                .orElseThrow();
        sqlAgent.setToolNameList(List.of("RetiredToolName"));
        nodeConfigEditService.save(universeId, sqlAgent);

        NodeRowView row = groupOf(nodeEditorService.groups(universeId, branchId), AgentType.NL2SQL)
                .stream().filter(r -> r.nodeType() == NodeType.SQL_AGENT)
                .findFirst().orElseThrow();

        assertThat(row.contextName()).isEqualTo(sqlAgent.getContextName()).isNotBlank();
        assertThat(row.tools()).extracting(ToolRefView::name, ToolRefView::tag)
                .containsExactly(tuple("RetiredToolName", "[MISSING]"));
    }

    /**
     * 배선과 프롬프트 카탈로그는 <b>범위</b>의 main 에서 함께 온다 — 행위자의 것이 아니다.
     *
     * <p>흘려 두면 여러 범위를 오가는 master 에게 둘이 다른 Universe 의 것이 되고, 목록이 걸린
     * 프롬프트 전부를 "카탈로그에 없다" 로 표시한다. 행위자 없이 도는 것으로 그 결합의 부재를
     * 잠근다 — 행위자를 타면 SecurityContext 가 없는 여기서 터진다.
     */
    @Test
    void theSurfaceDoesNotRideOnWhoIsAsking() {
        assertThat(nodeEditorService.groups(universeId, null)).isNotEmpty();
        assertThat(nodeEditorService.editor(universeId, null, NodeType.QUVI_BOT)).isNotNull();
    }

    private List<NodeRowView> groupOf(List<NodeAgentGroup> groups, AgentType agentType) {
        return groups.stream().filter(group -> group.agentType() == agentType)
                .findFirst().orElseThrow().nodes();
    }
}
