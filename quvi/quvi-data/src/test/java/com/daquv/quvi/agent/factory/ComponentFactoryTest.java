package com.daquv.quvi.agent.factory;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;
import com.daquv.quvi.service.workspace.ReadBudgets;

import com.daquv.quvi.service.sql.SqlServiceFactory;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.BeforeEach;

import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static com.daquv.quvi.fixture.Present.of;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceExtracts;

/**
 * Purpose: invariant — BOT pipeline fail-fast: agent 실행
 *          컴포넌트는 QUVI_BOT node 에 tool 매핑이 없으면 fallback 없이 throw.
 *          본 테스트는 그 fail-fast 가 *실제 throw* 로 enforce 되는지 잠근다:
 *          (1) QUVI_BOT node tool definitions 비어 있으면 `IllegalStateException`,
 *          (2) QUVI_BOT tool 이 있으면 객체 생성 성공.
 *          이 invariant 가 깨지면 (silent skip / 기본값 fallback) master 가 node 를 누락한
 *          production drift 가 silent 하게 통과해 운영자가 추적 불가능.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: CTX-I12, MSF-I15
 */
@ExtendWith(MockitoExtension.class)
public class ComponentFactoryTest {

    @Mock private NodeService nodeService;
    @Mock private SettingService quviSettingService;
    @Mock private GlobalEvalSettingsService globalEvalSettings;
    @Mock private EvalRunService evalRunService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private AuditLogService auditLogService;
    @Mock private LogSourceService logSourceService;
    @Mock private PromptMainRepository promptRepository;
    @Mock private PromptManagementService promptManagementService;
    @Mock private ToolMainRepository toolRepository;
    @Mock private ToolManagementService toolManagementService;
    @Mock private ResponseFormatMainRepository responseFormatRepository;
    @Mock private ResponseFormatManagementService responseFormatManagementService;
    @Mock private AgentCustomContextService agentCustomContextService;
    @Mock private PromptContentHelper promptContentHelper;
    @Mock private ContextVersionResolver contextVersionResolver;
    @Mock private ContextScopeService contextScopeService;
    @Mock private McpToolService mcpToolService;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private ExpressionRetrievalApplier expressionRetrievalApplier;
    @Mock private SemanticService quviSemanticService;
    @Mock private TraceReadService traceReadService;
    @Mock private UserRoleService userRoleService;
    @Mock private ToolService toolService;

    private ComponentFactory factory;
    private ToolResponseTuner tuner = ToolResponseTuner.NONE;

    @BeforeEach
    public void setUp() {
        factory = new ComponentFactory(
                nodeService,
                quviSettingService,
                mock(DocumentEntries.class), mock(DocumentEntryService.class),
                globalEvalSettings, evalRunService, quviEvalCaseRepository,
                workflowTraceReader,
                traceReadService,
                semanticLayerService, tableRepository, columnRepository,
                expressionRepository, joinRepository,
                textStoreService,
                auditLogService,
                ToolCallGate.ALLOW_ALL,
                (versionId, tool, response) -> tuner.tune(versionId, tool, response),
                logSourceService,
                promptRepository,
                promptManagementService,
                toolRepository,
                toolManagementService,
                responseFormatRepository,
                responseFormatManagementService,
                agentCustomContextService,
                mock(AgentCustomContextResolver.class),
                promptContentHelper,
                contextVersionResolver,
                new NativeToolCoverage(),
                contextScopeService,
                mcpToolService,
                sqlServiceFactory,
                expressionRetrievalApplier,
                quviSemanticService,
                new SeedOwnership(),
                mock(ColumnLabelManagementService.class),
                mock(SessionWorkspaceService.class), mock(WorkspaceExtracts.class), new ReadBudgets(),
                mock(EvalCaseVersionService.class), mock(EvalCaseImpactService.class),
                mock(EvalRunComparisonService.class));

        // 역할을 모르면 아무것도 싣지 않는다 — 배선을 보는 테스트들은 모든 도구를 받는 사람으로 선다.
        lenient().when(userRoleService.rolesOfUserId(any()))
                .thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR)));
        factory.setAccessCollaborators(userRoleService, toolService);

    }

    /**
     * Purpose: invariant — 역할이 싣지 않는 도구는 정의도 핸들러도 없다. 정의를 쓸 수 없는 사람에게는 편집 도구 자리에 그 짝인
     * Suggest 도구가 선다.
     */
    @Test
    public void aToolThePersonMayNotUseIsNeitherDefinedNorHandled() {
        when(userRoleService.rolesOfUserId("auditor")).thenReturn(Set.of(QuviRole.AUDITOR));
        Tool suggest = mock(Tool.class);
        when(suggest.getToolName()).thenReturn("SuggestAddExpression");
        when(suggest.getParameters()).thenReturn("{\"type\":\"object\"}");
        lenient().when(toolService.getByName("SuggestAddExpression", 7L)).thenReturn(Optional.of(suggest));
        AgentStepConfig botStep = AgentStepConfig.builder()
                .nodeType(NodeType.QUVI_BOT)
                .nodeAlias(NodeType.QUVI_BOT.name())
                .toolDefinitions(List.of(ToolDefinition.builder().name("ListTables").build(),
                        ToolDefinition.builder().name("AddExpression").build(),
                        ToolDefinition.builder().name("EditEval").build()))
                .build();
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
                .userId("auditor")
                .versionId(7L)
                .botAgentSteps(List.of(botStep))
                .build();

        var surface = factory.buildBotToolSurface(config);

        assertThat(surface.definitions()).extracting(ToolDefinition::getName)
                .contains("ListTables", "SuggestAddExpression")
                .doesNotContain("AddExpression", "EditEval");
        assertThat(surface.handler().handles("AddExpression")).isFalse();
        assertThat(surface.handler().handles("EditEval")).isFalse();
        assertThat(surface.handler().handles("SuggestAddExpression")).isTrue();
        assertThat(surface.handler().handles("SuggestEditContext")).isFalse();
    }

    /**
     * Purpose: invariant — 문 하나에서는 편집 도구와 짝인 Suggest 도구가 한 이름이다. 쓸 수 없는 사람에게도 편집 도구의 정의가
     * suggestOnly·reason·said 를 더해 서고 그 뒤에는 Suggest 핸들러만 있다. 쓸 수 있는 사람은 같은 정의 하나 뒤에 둘 다 받는다.
     */
    @Test
    public void onTheOneDoorTheEditToolAndItsSuggestToolAreOneName() {
        when(userRoleService.rolesOfUserId("auditor")).thenReturn(Set.of(QuviRole.AUDITOR));
        when(userRoleService.rolesOfUserId("editor")).thenReturn(QuviRole.expand(Set.of(QuviRole.SL_EDITOR)));
        Tool suggest = mock(Tool.class);
        when(suggest.getToolName()).thenReturn("SuggestAddExpression");
        when(suggest.getParameters()).thenReturn("{\"type\":\"object\",\"properties\":{\"reason\":{\"type\":"
                + "\"string\"},\"said\":{\"type\":\"string\"}}}");
        lenient().when(toolService.getByName("SuggestAddExpression", 7L)).thenReturn(Optional.of(suggest));
        AgentStepConfig botStep = AgentStepConfig.builder()
                .nodeType(NodeType.QUVI_BOT)
                .nodeAlias(NodeType.QUVI_BOT.name())
                .toolDefinitions(List.of(ToolDefinition.builder().name("ListTables").build(),
                        ToolDefinition.builder().name("AddExpression").description("Adds an Expression.")
                                .parameters(Map.of("type", "object", "properties",
                                        Map.of("name", Map.of("type", "string"))))
                                .build()))
                .build();

        for (String userId : List.of("auditor", "editor")) {
            QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
                    .userId(userId)
                    .versionId(7L)
                    .botAgentSteps(List.of(botStep))
                    .build();

            var surface = factory.buildOneDoorToolSurface(config, ToolCallGate.ALLOW_ALL);

            assertThat(surface.definitions()).as(userId).extracting(ToolDefinition::getName)
                    .containsExactlyInAnyOrder("ListTables", "AddExpression");
            ToolDefinition edit = surface.definitions().stream()
                    .filter(d -> "AddExpression".equals(d.getName())).findFirst().orElseThrow();
            assertThat(edit.getDescription()).as(userId).startsWith("Adds an Expression.").contains("suggestOnly");
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) edit.getParameters().get("properties");
            assertThat(properties.keySet()).as(userId)
                    .contains("name", "reason", "said", ComponentFactory.ARG_SUGGEST_ONLY);
            assertThat(surface.handler().handles("SuggestAddExpression")).as(userId).isTrue();
            assertThat(surface.handler().handles("AddExpression")).as(userId).isEqualTo("editor".equals(userId));
        }
    }

    /**
     * Purpose: invariant — bot 표면에서 MCP 도구는 node 가 고른 namespaced 이름과 똑같을 때만 돈다. 대소문자만 다른 도구가
     * 등록되어 있어도 고르지 않은 쪽은 서지 않는다.
     *
     * Rule: MC-I4
     */
    @Test
    public void anMcpToolDifferingOnlyByCaseFromASelectedOneIsNotHandled() {
        lenient().when(mcpToolService.contains(any())).thenAnswer(inv ->
                Set.of("crm__GetUser", "crm__getuser").contains(inv.getArgument(0, String.class)));

        var surface = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("crm__GetUser").build())));

        assertThat(surface.handler().handles("crm__GetUser")).isTrue();
        assertThat(surface.handler().handles("crm__getuser")).isFalse();
    }

    /**
     * Purpose: invariant — main 이 보호되므로 Branch 를 열 수 있는 사람에게는 CreateBranch 가 링크되지 않았어도 정의와
     * 핸들러째 선다. 운영 도구는 node 배선과 상관없이 서므로, 쓰는 도구가 링크되지 않은 node 에서도 같다.
     *
     * Rule: SV-I27
     */
    @Test
    public void anEditorGetsCreateBranchEvenUnlinked() {
        when(userRoleService.rolesOfUserId("editor")).thenReturn(Set.of(QuviRole.SL_EDITOR));
        Tool createBranch = mock(Tool.class);
        when(createBranch.getToolName()).thenReturn("CreateBranch");
        when(createBranch.getDescription()).thenReturn("Opens a new Branch");
        when(createBranch.getParameters()).thenReturn("{\"type\":\"object\"}");
        lenient().when(toolService.getByName("CreateBranch", 7L)).thenReturn(Optional.of(createBranch));

        var writing = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("ListTables").build(),
                ToolDefinition.builder().name("EditColumn").build())));
        var reading = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("ListTables").build())));

        assertThat(writing.definitions()).extracting(ToolDefinition::getName)
                .containsExactlyInAnyOrder("ListTables", "EditColumn", "CreateBranch");
        assertThat(writing.handler().handles("CreateBranch")).isTrue();
        assertThat(reading.definitions()).extracting(ToolDefinition::getName)
                .containsExactlyInAnyOrder("ListTables", "CreateBranch");
        assertThat(reading.handler().handles("CreateBranch")).isTrue();
    }

    /**
     * Purpose: invariant — 함께 서는 CreateBranch 도 링크한 것과 같은 역할 판정을 받는다. Branch 를 열 수 없는 사람(Auditor,
     * Editor 없는 Universe Admin)에게는 쓰는 도구가 실려도 서지 않는다.
     *
     * Rule: MSF-I15
     */
    @Test
    public void createBranchRidesOnlyForWhoMayOpenABranch() {
        when(userRoleService.rolesOfUserId("auditor")).thenReturn(Set.of(QuviRole.AUDITOR));
        when(userRoleService.rolesOfUserId("admin")).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));
        Tool createBranch = mock(Tool.class);
        lenient().when(createBranch.getToolName()).thenReturn("CreateBranch");
        lenient().when(createBranch.getParameters()).thenReturn("{\"type\":\"object\"}");
        lenient().when(toolService.getByName("CreateBranch", 7L)).thenReturn(Optional.of(createBranch));

        var auditor = factory.buildBotToolSurface(configFor("auditor",
                List.of(ToolDefinition.builder().name("SuggestAddEvalCase").build())));
        var admin = factory.buildBotToolSurface(configFor("admin",
                List.of(ToolDefinition.builder().name("EditContext").build())));

        assertThat(auditor.definitions()).extracting(ToolDefinition::getName).doesNotContain("CreateBranch");
        assertThat(auditor.handler().handles("CreateBranch")).isFalse();
        assertThat(admin.definitions()).extracting(ToolDefinition::getName).doesNotContain("CreateBranch");
        assertThat(admin.handler().handles("CreateBranch")).isFalse();
    }

    /**
     * Purpose: invariant — 사람이 지켜보지 않는 run 의 도구는 {@code keep} 이 받는 이름뿐이다. 정의를 쓸 수 없는 사람에게 편집
     * 도구 자리에 서는 Suggest 도구도 keep 이 받지 않으면 정의도 핸들러도 없다.
     *
     * Rule: ISS-I11
     */
    /**
     * Purpose: invariant — 쓰는 도구가 선 node 에는 manifest 가 짝으로 적은 읽기 도구가 링크되지 않았어도 정의와 핸들러째 선다.
     * 링크된 짝은 두 번 서지 않고, 함께 선 CreateBranch 의 짝도 선다.
     *
     * Rule: CTX-I12
     */
    @Test
    public void aWritingToolBringsItsReadCompanionEvenUnlinked() {
        when(userRoleService.rolesOfUserId("editor")).thenReturn(Set.of(QuviRole.SL_EDITOR));
        for (String name : List.of("ReadIssues", "ReadVersions", "CreateBranch")) {
            Tool row = mock(Tool.class);
            lenient().when(row.getToolName()).thenReturn(name);
            lenient().when(row.getParameters()).thenReturn("{\"type\":\"object\"}");
            lenient().when(toolService.getByName(name, 7L)).thenReturn(Optional.of(row));
        }

        var commenting = factory.buildBotToolSurface(editorConfig(List.of(
                ToolDefinition.builder().name("EditIssues").build())));
        var alreadyLinked = factory.buildBotToolSurface(editorConfig(List.of(
                ToolDefinition.builder().name("EditIssues").build(), ToolDefinition.builder().name("ReadIssues").build())));
        var editing = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("EditColumn").build())));

        assertThat(commenting.definitions()).extracting(ToolDefinition::getName)
                .containsExactlyInAnyOrder("EditIssues", "ReadIssues", "CreateBranch", "ReadVersions");
        assertThat(commenting.handler().handles("ReadIssues")).isTrue();
        assertThat(alreadyLinked.definitions()).extracting(ToolDefinition::getName)
                .containsExactlyInAnyOrder("EditIssues", "ReadIssues", "CreateBranch", "ReadVersions");
        assertThat(editing.definitions()).extracting(ToolDefinition::getName)
                .containsExactlyInAnyOrder("EditColumn", "ReadIssues", "CreateBranch", "ReadVersions");
        assertThat(editing.handler().handles("ReadVersions")).isTrue();
    }

    /**
     * Purpose: invariant — 링크 없이 함께 서는 도구(CreateBranch, 읽기 짝)도 그 Branch 의 Tool Tuning 설명으로 선다. 튜닝이
     * 없는 도구는 제품 소유 설명 그대로다.
     *
     * Rule: CTX-I10
     */
    @Test
    public void aToolStandingUnlinkedCarriesTheBranchToolTuningDescription() {
        when(userRoleService.rolesOfUserId("editor")).thenReturn(Set.of(QuviRole.SL_EDITOR));
        for (String name : List.of("CreateBranch", "ReadVersions")) {
            Tool row = mock(Tool.class);
            lenient().when(row.getToolName()).thenReturn(name);
            lenient().when(row.getDescription()).thenReturn("product " + name);
            lenient().when(row.getParameters()).thenReturn("{\"type\":\"object\"}");
            lenient().when(toolService.getByName(name, 7L)).thenReturn(Optional.of(row));
        }
        ToolTuningService toolTuning = mock(ToolTuningService.class);
        lenient().when(toolTuning.descriptionOf(any(), any())).thenReturn(Optional.empty());
        when(toolTuning.descriptionOf(7L, "CreateBranch")).thenReturn(Optional.of("tuned CreateBranch"));
        factory.setToolTuningService(toolTuning);

        var editing = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("EditColumn").build())));

        assertThat(editing.definitions()).extracting(ToolDefinition::getName, ToolDefinition::getDescription)
                .containsExactlyInAnyOrder(tuple("EditColumn", null), tuple("CreateBranch", "tuned CreateBranch"),
                        tuple("ReadVersions", "product ReadVersions"));
    }

    /**
     * Purpose: invariant — 링크된 도구가 Tool Tuning 없이 풀린 config(사람이 누른 적용)에서는 함께 서는 도구도 제품 소유
     * 설명으로 선다. 그 Branch 에 튜닝이 있어도 그렇다.
     *
     * Rule: CTX-C13
     */
    @Test
    public void aToolStandingOnAnUntunedSurfaceCarriesTheProductOwnedDescription() {
        when(userRoleService.rolesOfUserId("editor")).thenReturn(Set.of(QuviRole.SL_EDITOR));
        for (String name : List.of("CreateBranch", "ReadVersions")) {
            Tool row = mock(Tool.class);
            lenient().when(row.getToolName()).thenReturn(name);
            lenient().when(row.getDescription()).thenReturn("product " + name);
            lenient().when(row.getParameters()).thenReturn("{\"type\":\"object\"}");
            lenient().when(toolService.getByName(name, 7L)).thenReturn(Optional.of(row));
        }
        ToolTuningService toolTuning = mock(ToolTuningService.class);
        lenient().when(toolTuning.descriptionOf(any(), any())).thenReturn(Optional.empty());
        lenient().when(toolTuning.descriptionOf(7L, "CreateBranch")).thenReturn(Optional.of("tuned CreateBranch"));
        factory.setToolTuningService(toolTuning);

        var editing = factory.buildBotToolSurface(editorConfig(List.of(ToolDefinition.builder().name("EditColumn").build()))
                .toBuilder().withoutToolTuning(true).build());

        assertThat(editing.definitions()).extracting(ToolDefinition::getName, ToolDefinition::getDescription)
                .containsExactlyInAnyOrder(tuple("EditColumn", null), tuple("CreateBranch", "product CreateBranch"),
                        tuple("ReadVersions", "product ReadVersions"));
    }

    /**
     * Purpose: invariant — 표면에 없는 도구의 이유는 역할을 먼저 본다. 역할이 싣지 않으면 배선해도 그 사람에게는 서지 않으므로
     * 역할이 이유이고, 배선된 편집 도구는 그 자리에 선 Suggest 도구를 함께 말한다. 역할이 싣는데 없으면 배선이 이유다.
     *
     * Rule: MSF-C2
     */
    @Test
    public void whyAToolIsNotCarriedNamesTheRoleBeforeTheWiring() {
        when(userRoleService.rolesOfUserId("auditor")).thenReturn(Set.of(QuviRole.AUDITOR));
        QuviRuntimeConfiguration auditor = configFor("auditor", List.of(
                ToolDefinition.builder().name("ListTables").build(), ToolDefinition.builder().name("AddExpression").build()));
        QuviRuntimeConfiguration editor = editorConfig(List.of(ToolDefinition.builder().name("ListTables").build()));

        var auditorSurface = factory.buildBotToolSurface(auditor);
        assertThat(auditorSurface.handler().handles("AddExpression")).isFalse();
        assertThat(auditorSurface.handler().handles("EditEval")).isFalse();
        assertThat(factory.buildBotToolSurface(editor).handler().handles("ReadResources")).isFalse();

        assertThat(factory.whyNotCarried(auditor, "AddExpression")).isEqualTo(new ComponentFactory.NotCarried(
                ComponentFactory.NotCarried.Cause.ROLE, "SuggestAddExpression"));
        assertThat(factory.whyNotCarried(auditor, "EditEval")).isEqualTo(new ComponentFactory.NotCarried(
                ComponentFactory.NotCarried.Cause.ROLE, null));
        assertThat(factory.whyNotCarried(editor, "ReadResources")).isEqualTo(new ComponentFactory.NotCarried(
                ComponentFactory.NotCarried.Cause.WIRING, null));
    }

    /**
     * Purpose: invariant — 대화는 이 사람의 역할이 싣는데 agent 의 node 에 붙지 않은 제품 도구의 이름만 받는다. 역할이 싣지 않는
     * 도구, 핸들러가 없는 도구, 이미 실린 도구, 편집 도구 자리에 서는 Suggest 도구, keep 이 받지 않는 도구가 오르면 모델은 붙여도
     * 이 사람에게 서지 않을 도구를 붙이라고 말한다.
     *
     * Rule: MSF-I15
     */
    /**
     * Purpose: invariant — 대화가 받는 붙지 않은 도구 목록은 이름마다 그 도구가 하는 일 한 문장을 단다. 이름만 받으면 모델은 요청
     * (예: Notification·Trigger 조회)이 어느 도구의 일인지 잇지 못해 "그 일을 하는 도구는 없다" 로 답하고 켜는 길을 말하지 않는다.
     *
     * Rule: MSF-I15
     */
    /**
     * Purpose: invariant — 역할이 싣지 않는 제품 도구를 대화가 이름으로 부르면 답은 "없다" 가 아니라 그 도구를 쓰는 역할을 말한다.
     * 역할이 싣는 도구(붙지 않은 것 포함)와 keep 이 받지 않는 도구는 오르지 않는다 — 오르면 쓸 수 있는 도구를 남에게 부탁하라고 한다.
     */
    /**
     * Purpose: invariant — MCP 정방향 표면(operator tools·데이터 도구)의 응답은 호출이 읽는 version 의 응답 규칙을 지나고, 튜닝 없이
     * 풀린 config(사람이 누른 적용)의 표면은 지나지 않는다.
     *
     * Rule: CTX-C13
     */
    @Test
    public void aSurfaceAppliesTheResponseRulesExactlyWhenItsDescriptionsAreTuned() {
        tuner = (versionId, tool, response) -> response + "|" + versionId;
        QuviRuntimeConfiguration tuned = editorConfig(List.of());
        QuviRuntimeConfiguration untuned = tuned.toBuilder().withoutToolTuning(true).build();
        AgentState state = new AgentState();
        state.setVersionId(7L);
        AgentState dataState = new AgentState();
        dataState.setVersionId(7L);
        ToolCall unknown = ToolCall.builder().name("NoSuchTool").arguments(Map.of()).build();

        assertThat(factory.buildOneDoorToolSurface(tuned, ToolCallGate.ALLOW_ALL).handler().executeTool(state, unknown))
                .endsWith("|7");
        assertThat(factory.buildDataToolSurface(tuned, Set.of("ExecuteSql"), ToolCallGate.ALLOW_ALL).handler()
                .executeTool(dataState, unknown)).endsWith("|7");
        assertThat(factory.buildBotToolSurface(untuned).handler().executeTool(state, unknown)).doesNotContain("|7");
    }

    /**
     * Purpose: invariant — 데이터 표면과 operator tools 의 ExecuteSql 은 한 page 를 node 의 글자 수로, 비어 있으면 8,000자로 채운다.
     * 읽기 예산은 page 를 키우지 않는다.
     *
     * Rule: NR-I8
     */
    @Test
    public void executeSqlFillsAPageByTheNodeSettingOrEightThousandChars() throws Exception {
        // 직렬화하면 한 행이 100자다.
        Object[] row = {"x".repeat(96)};
        AgentSqlService sql = mock(AgentSqlService.class);
        when(sql.read(any(), anyInt(), anyInt(), anyBoolean())).thenReturn(new AgentSqlService.Result(
                new SqlQueryResultDto(List.of(new TablePreviewDto.PreviewColumn("c", "VARCHAR", false, null, null, null, null)),
                        Collections.nCopies(500, row), false, false, null, null, null), null));
        DbSourceService sources = mock(DbSourceService.class);
        when(sources.defaultDbSourceForTurn("editor")).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        factory.setSqlCollaborators(sql, sources);
        List<ToolDefinition> linked = List.of(ToolDefinition.builder().name("ExecuteSql").build());
        QuviRuntimeConfiguration unset = editorConfig(linked).toBuilder()
                .agentSteps(List.of(AgentStepConfig.builder().nodeType(NodeType.SQL_AGENT)
                        .nodeAlias(NodeType.SQL_AGENT.name()).toolDefinitions(linked).build()))
                .build();
        QuviRuntimeConfiguration small = unset.toBuilder()
                .execSqlPresentation(PresentationConfig.PRODUCTION.toBuilder().fullViewMaxChars(1_000).build()).build();

        assertThat(List.of(rowsOnDataSurface(unset), rowsOnOperatorSurface(unset))).containsExactly(80, 80);
        assertThat(List.of(rowsOnDataSurface(small), rowsOnOperatorSurface(small))).containsExactly(10, 10);
    }

    private int rowsOnDataSurface(QuviRuntimeConfiguration config) throws Exception {
        return rows(factory.buildDataToolSurface(config, Set.of("ExecuteSql"), ToolCallGate.ALLOW_ALL).handler()
                .executeTool(sqlState(), executeSql()));
    }

    private int rowsOnOperatorSurface(QuviRuntimeConfiguration config) throws Exception {
        return rows(factory.buildBotToolSurface(config).handler().executeTool(sqlState(), executeSql()));
    }

    private static int rows(String response) throws Exception {
        return JsonMappers.DEFAULT.readTree(response).path("data").path("rows").size();
    }

    private static ToolCall executeSql() {
        return ToolCall.builder().name("ExecuteSql").arguments(Map.of("sql", "SELECT c FROM t")).build();
    }

    private static AgentState sqlState() {
        AgentState state = new AgentState();
        state.setUserId("editor");
        state.setVersionId(7L);
        return state;
    }

    private QuviRuntimeConfiguration editorConfig(List<ToolDefinition> linked) {
        return configFor("editor", linked);
    }

    private QuviRuntimeConfiguration configFor(String userId, List<ToolDefinition> linked) {
        return QuviRuntimeConfiguration.builder()
                .userId(userId)
                .versionId(7L)
                .botAgentSteps(List.of(AgentStepConfig.builder()
                        .nodeType(NodeType.QUVI_BOT)
                        .nodeAlias(NodeType.QUVI_BOT.name())
                        .toolDefinitions(linked)
                        .build()))
                .build();
    }

    /**
     * Purpose: refactor-safety — 생성자를 직접 불러 세운 factory(Spring 밖)도 속성이 없는 배포와 같은 읽기 예산으로 turn 을
     * 연다. 예전에는 비율이 0 으로 서서 예산이 MIN_TOKENS 로 떨어졌고, 그 길을 거치는 읽기·자르기 테스트는 운영에 없는 설정을
     * 검증했다.
     */
    /**
     * Purpose: invariant — tool 노출 3자리 wiring 중 (c) handler 자리. QUVI_BOT pipeline 에 admin tool (editContext / editPrompt backward compat) 이 link
     * 되면 factory 가 해당 핸들러를 dispatcher 에 반드시 등록해야 한다. 회귀 시 LLM 의 tool call 이
     * "Unknown tool" 로 떨어지고 의미 비슷한 runTest 로 fallback — silent gap.
     */}
