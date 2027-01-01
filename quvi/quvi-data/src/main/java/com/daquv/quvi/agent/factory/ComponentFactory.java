package com.daquv.quvi.agent.factory;

import com.daquv.quvi.chat.controller.ChatMessageController;
import com.daquv.quvi.chat.controller.ChatVocController;
import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.agent.tool.DecodingRuleEditHandler;
import com.daquv.quvi.agent.tool.CodeMappingEdits;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.EditTrainingExamplesHandler;
import com.daquv.quvi.agent.tool.EditTrainingHandler;
import com.daquv.quvi.agent.tool.EditUniversesHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.ListDecodingRulesHandler;
import com.daquv.quvi.agent.tool.ListTrainingExamplesHandler;
import com.daquv.quvi.agent.tool.PickTrainingExampleAnswersHandler;
import com.daquv.quvi.agent.tool.ReadEvalHandler;
import com.daquv.quvi.agent.tool.EvalReadings;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.controller.InquiryPurposeController;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.agent.tool.ReadTrainingHandler;
import com.daquv.quvi.agent.tool.SampleTrainingExamplesHandler;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.suggestion.GoldSqlRunCheck;

import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.agent.nl2sql.tool.RetrieveCodeMappingHandler;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolCallGuard;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.CoreServices;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.tool.AskUserQuestionHandler;
import com.daquv.quvi.agent.common.tool.SkillHandler;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.tool.ExpressionAddHandler;
import com.daquv.quvi.agent.tool.ExpressionDeleteHandler;
import com.daquv.quvi.agent.tool.ExpressionEditHandler;
import com.daquv.quvi.agent.tool.ColumnEditHandler;
import com.daquv.quvi.agent.tool.SetColumnVisibilityHandler;
import com.daquv.quvi.agent.tool.TableDeleteHandler;
import com.daquv.quvi.agent.tool.ColumnDeleteHandler;
import com.daquv.quvi.agent.tool.EditDocumentHandler;
import com.daquv.quvi.agent.tool.ListColumnLabelsHandler;
import com.daquv.quvi.agent.tool.ListDocumentsHandler;
import com.daquv.quvi.agent.tool.EditColumnLabelHandler;
import com.daquv.quvi.agent.tool.JoinAddHandler;
import com.daquv.quvi.agent.tool.JoinDeleteHandler;
import com.daquv.quvi.agent.tool.JoinEditHandler;
import com.daquv.quvi.agent.tool.TableEditHandler;
import com.daquv.quvi.agent.tool.EditEvalHandler;
import com.daquv.quvi.agent.tool.SettingAreaMount;
import com.daquv.quvi.agent.tool.ExecuteSqlHandler;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.agent.tool.EditContextHandler;
import com.daquv.quvi.agent.tool.AddContextHandler;
import com.daquv.quvi.agent.tool.DeleteContextHandler;
import com.daquv.quvi.agent.tool.GetContextHandler;
import com.daquv.quvi.agent.tool.GetLogHandler;
import com.daquv.quvi.agent.tool.GetWorkflowTraceHandler;
import com.daquv.quvi.agent.tool.ListWorkflowsHandler;
import com.daquv.quvi.agent.tool.ReadEvalStatusHandler;
import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.daquv.quvi.service.workspace.ReadBudgets;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceExtracts;
import com.daquv.quvi.agent.tool.ReadEvalRunsHandler;
import com.daquv.quvi.agent.tool.ListSuggestionsHandler;
import com.daquv.quvi.agent.tool.EditIssuesHandler;
import com.daquv.quvi.agent.tool.SubmitAnalysisReviewHandler;
import com.daquv.quvi.agent.tool.CreateBranchHandler;
import com.daquv.quvi.agent.tool.DetectionViews;
import com.daquv.quvi.agent.tool.BranchCardHandler;
import com.daquv.quvi.agent.tool.ReadIssuesHandler;
import com.daquv.quvi.agent.tool.ReadAuditLogHandler;
import com.daquv.quvi.agent.tool.ReadUniversesHandler;
import com.daquv.quvi.agent.tool.PipelineObjectsView;
import com.daquv.quvi.agent.tool.PipelineRunViews;
import com.daquv.quvi.agent.tool.RecentNotificationsView;
import com.daquv.quvi.agent.tool.StarterQuestionGoldCasesView;
import com.daquv.quvi.agent.tool.StarterQuestionReviewViews;
import com.daquv.quvi.agent.tool.ReadInquiryPurposesHandler;
import com.daquv.quvi.agent.tool.ProspectorReadsView;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.agent.tool.QueryGuardViews;
import com.daquv.quvi.agent.tool.AgentNodeViews;
import com.daquv.quvi.agent.tool.AnalysisEvidenceViews;
import com.daquv.quvi.agent.tool.SemanticContextViews;
import com.daquv.quvi.agent.tool.SemanticLayerViews;
import com.daquv.quvi.agent.tool.QueryGuardButtons;
import com.daquv.quvi.agent.tool.QueryGuardRules;
import com.daquv.quvi.agent.tool.ListFolderPart;
import com.daquv.quvi.controller.ListFolderController;
import com.daquv.quvi.controller.McpEventController;
import com.daquv.quvi.controller.NotificationSettingsController;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.controller.QueryGuardGateLogController;
import com.daquv.quvi.controller.QueryGuardPoolController;
import com.daquv.quvi.controller.QueryGuardRuleController;
import com.daquv.quvi.controller.QueryGuardScheduleController;
import com.daquv.quvi.controller.QueryGuardSimilarityController;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.agent.tool.ReadVersionsHandler;
import com.daquv.quvi.agent.tool.GuardrailEventsView;
import com.daquv.quvi.agent.tool.ResourcesVersionPart;
import com.daquv.quvi.agent.tool.ResourcesVersionsView;
import com.daquv.quvi.agent.tool.DocumentQueryCardHandler;
import com.daquv.quvi.agent.tool.DocumentQueryReadHandler;
import com.daquv.quvi.agent.tool.ImportTablesHandler;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.controller.AgentNodeConfigController;
import com.daquv.quvi.controller.ContextEditController;
import com.daquv.quvi.controller.DecisionTrainingController;
import com.daquv.quvi.controller.DecodingRuleController;
import com.daquv.quvi.controller.SettingController;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.controller.InformationSchemaController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.agent.tool.DriftWatchView;
import com.daquv.quvi.controller.SlDriftWatchController;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.controller.DetectionController;
import com.daquv.quvi.controller.GuardrailController;
import com.daquv.quvi.controller.AuditLogController;
import com.daquv.quvi.controller.TraceController;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.agent.tool.CodeMappingCardHandler;
import com.daquv.quvi.agent.tool.CodeMappingReadHandler;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.controller.AnalysisEvidenceController;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.QuFeedLookup;
import com.daquv.quvi.agent.tool.SuggestAddEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestDeleteEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestEditEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestionTargetReader;
import com.daquv.quvi.agent.tool.DetectionReview;
import com.daquv.quvi.agent.tool.SettingAreaPart;
import com.daquv.quvi.agent.tool.ReviewSuggestionHandler;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.eval.EvalCrudService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import com.daquv.quvi.agent.tool.ListContextHandler;
import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.agent.tool.ListTableHandler;
import com.daquv.quvi.agent.tool.QueryReadContext;
import com.daquv.quvi.agent.tool.EditingSemanticReadContext;
import com.daquv.quvi.agent.common.tool.McpToolHandler;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.service.log.SlowEventReader;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.eval.GlobalEvalSettingsService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.analysisreview.AnalysisReviewService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticEncPreviewService;
import com.daquv.quvi.service.sql.mask.MaskFormatPreviewService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.agent.common.tool.StandingTools;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.agent.tool.SuggestEditHandler;
import com.daquv.quvi.agent.tool.WorkflowSessionViews;
import com.daquv.quvi.agent.tool.WorkflowStatistics;
import com.daquv.quvi.agent.tool.WorkflowTraceViews;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;

import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.entity.NodeType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * agent 실행 컴포넌트(ExecuteToolLoop)를 생성하는 팩토리.
 */
@Slf4j
@Service
public class ComponentFactory {

    private static final int PURPOSE_MAX_LENGTH = 240;

    private final CoreServices coreServices;
    private final SettingService quviSettingService;
    private final DocumentEntries documentEntries;
    private final DocumentEntryService documentEntryService;
    private final GlobalEvalSettingsService globalEvalSettings;
    private final EvalRunService evalRunService;
    private final EvalCaseRepository quviEvalCaseRepository;
    private final EvalCaseVersionService evalCaseVersionService;
    private final EvalCaseImpactService evalCaseImpactService;
    private final EvalRunComparisonService evalRunComparisonService;
    private final WorkflowTraceReader workflowTraceReader;
    private final TraceReadService traceReadService;
    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final TextStoreService textStoreService;

    // 생성자 밖에서 받는다 — 생성자를 직접 부르는 테스트가 여럿이고, 이것들이 없어도 나머지 도구는 그대로 선다.
    private SuggestionReviewService suggestionReviewService;
    private EvalCrudService evalCrudService;
    private AgentSuggestionService agentSuggestionService;

    // 새 항목의 이름이 이미 있는지 — 더하는 도구들이 Suggestion 큐와 같은 판정을 쓴다. 생성자 밖인 이유는 위와 같다.
    private NewItemIdentity newItemIdentity;

    // 생성자 밖인 이유는 위와 같다.
    private ObjectProvider<GuardrailService> guardrailService;

    @Autowired(required = false)
    void setGuardrailService(ObjectProvider<GuardrailService> guardrailService) {
        this.guardrailService = guardrailService;
    }

    @Autowired
    void setNewItemIdentity(NewItemIdentity newItemIdentity) {
        this.newItemIdentity = newItemIdentity;
    }

    @Autowired
    void setSuggestionCollaborators(SuggestionReviewService suggestionReviewService,
                                  EvalCrudService evalCrudService, AgentSuggestionService agentSuggestionService) {
        this.suggestionReviewService = suggestionReviewService;
        this.evalCrudService = evalCrudService;
        this.agentSuggestionService = agentSuggestionService;
    }

    // 대화하는 사람의 역할이 무엇을 싣는지 정한다(ToolAccess). 생성자 밖인 이유는 위 셋과 같다 — 다만 이것이 없으면
    // 도구를 하나도 싣지 않는다. 역할을 모르는 채 다 싣는 것은 막힌 사람에게 쓰기를 여는 일이다.
    private UserRoleService userRoleService;
    private ToolService toolService;

    @Autowired
    public void setAccessCollaborators(UserRoleService userRoleService, ToolService toolService) {
        this.userRoleService = userRoleService;
        this.toolService = toolService;
    }

    // Issue 도구의 자리. 생성자 밖인 이유는 위 셋과 같다.
    private IssueService issueService;
    private QuFeedLookup quFeedLookup;

    @Autowired
    void setIssueCollaborators(IssueService issueService, QuFeedLookup quFeedLookup) {
        this.issueService = issueService;
        this.quFeedLookup = quFeedLookup;
    }

    // EditTable 의 Access Rule·EditColumn 의 Masking 카드가 화면과 같은 저장·미리보기를 부르는 자리. 생성자 밖인 이유는 위와 같고,
    // 쓸 때 꺼내는 것은 셰이핑 쪽 bean 사슬이 이 factory 보다 넓어서다.
    private ObjectProvider<SemanticAccessRuleService> accessRuleService;
    private ObjectProvider<MaskFormatPreviewService> maskFormatPreviewService;
    private ObjectProvider<SemanticEncPreviewService> encPreviewService;

    @Autowired
    void setDefinitionCardCollaborators(ObjectProvider<SemanticAccessRuleService> accessRuleService,
                                        ObjectProvider<MaskFormatPreviewService> maskFormatPreviewService,
                                        ObjectProvider<SemanticEncPreviewService> encPreviewService) {
        this.accessRuleService = accessRuleService;
        this.maskFormatPreviewService = maskFormatPreviewService;
        this.encPreviewService = encPreviewService;
    }

    private static <T> T ifAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }

    // SubmitAnalysisReview 의 자리. 생성자 밖인 이유는 위와 같다.
    private AnalysisReviewService analysisReviewService;

    @Autowired
    void setAnalysisReviewCollaborators(AnalysisReviewService analysisReviewService) {
        this.analysisReviewService = analysisReviewService;
    }

    // CreateBranch·ReadVersions 와 Pull Request 카드의 자리. 생성자 밖인 이유는 위 셋과 같다.
    // ReadVersions 가 컨트롤러를 받는 것은 범위·역할 판정이 컨트롤러에 있어서다 — 서비스를 부르면 그 판정을 건너뛴다.
    private LayerVersionRepository layerVersionRepository;
    // 컨트롤러는 쓸 때 꺼낸다 — 컨트롤러가 기대는 서비스 쪽에서 이 factory 로 되돌아오는 길이 생겨도 기동이 막히지 않게.
    private ObjectProvider<SlVersionController> slVersionController;
    private ObjectProvider<SlReviewService> slReviewService;

    // ReadVersions 의 Issue·내보내기 view 와 ListSuggestions·ReviewSuggestion 의 미리보기가 쓰는 것 — 쓸 때 꺼낸다.
    private ObjectProvider<IssueController> issueController;
    private ObjectProvider<UserNameService> userNames;
    private ObjectProvider<GoldSqlRunCheck> goldSqlRunCheck;

    @Autowired(required = false)
    void setVersionAndSuggestionReads(ObjectProvider<IssueController> issueController,
                                      ObjectProvider<UserNameService> userNames,
                                      ObjectProvider<GoldSqlRunCheck> goldSqlRunCheck) {
        this.issueController = issueController;
        this.userNames = userNames;
        this.goldSqlRunCheck = goldSqlRunCheck;
    }

    // MCP 서버를 연 배포에는 Eval 도구가 선다 — ReadEval 은 held-out 케이스를 건수로만 낸다. 어느 채널의 agent 든 같다.
    @Value("${" + McpServer.PROPERTY_ENABLED + ":false}")
    private boolean evalTools;
    private ObjectProvider<AgentDrivenEvalRunService> evalRuns;

    @Autowired
    void setEvalRuns(ObjectProvider<AgentDrivenEvalRunService> evalRuns) {
        this.evalRuns = evalRuns;
    }

    private EvalReadings evalReadings() {
        AgentDrivenEvalRunService runs = evalTools && evalRuns != null ? evalRuns.getIfAvailable() : null;
        return runs == null ? null : new EvalReadings(evalRunService, quviEvalCaseRepository, runs);
    }

    @Autowired
    void setBranchCollaborators(LayerVersionRepository layerVersionRepository,
                                ObjectProvider<SlVersionController> slVersionController,
                                ObjectProvider<SlReviewService> slReviewService) {
        this.layerVersionRepository = layerVersionRepository;
        this.slVersionController = slVersionController;
        this.slReviewService = slReviewService;
    }

    // ExecuteSql 의 실행 자리. 생성자 밖인 이유는 위 셋과 같다 — 없으면 ExecuteSql 이 NOT_CONFIGURED 로 답한다.
    // Decision Training·Decoding Rule 도구 — 화면과 같은 service 를 부른다. 늦게 꺼내는 것은 이 service 들이 Agent 해소를 거쳐
    // 이 factory 와 같은 고리에 닿기 때문이다.
    private ObjectProvider<DecisionTrainingSetService> decisionTrainingSet;

    @Autowired
    public void setDecisionTrainingCollaborators(ObjectProvider<DecisionTrainingSetService> decisionTrainingSet) {
        this.decisionTrainingSet = decisionTrainingSet;
    }

    private ObjectProvider<DecodingRuleService> decodingRuleService;
    private ObjectProvider<DecodingRulePayloadSource> decodingRulePayloadSource;

    @Autowired
    public void setDecodingRuleCollaborators(ObjectProvider<DecodingRuleService> decodingRuleService,
                                      ObjectProvider<DecodingRulePayloadSource> decodingRulePayloadSource) {
        this.decodingRuleService = decodingRuleService;
        this.decodingRulePayloadSource = decodingRulePayloadSource;
    }

    // Agent 화면이 읽는 것 — ListContexts area agentNodes·ReadTraining·ListDecodingRules 의 화면 view 가 화면과 같은 컨트롤러를
    // 부른다. 컨트롤러를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는 그 view 만 서지 않는다.
    private ObjectProvider<AgentNodeConfigController> agentNodeConfigController;
    private ObjectProvider<ContextEditController> contextEditController;
    private ObjectProvider<SettingController> settingController;
    private ObjectProvider<DecisionTrainingController> decisionTrainingController;
    private ObjectProvider<DecodingRuleController> decodingRuleController;

    @Autowired
    public void setAgentScreenControllers(ObjectProvider<AgentNodeConfigController> agentNodeConfigController,
                                          ObjectProvider<ContextEditController> contextEditController,
                                          ObjectProvider<SettingController> settingController,
                                          ObjectProvider<DecisionTrainingController> decisionTrainingController,
                                          ObjectProvider<DecodingRuleController> decodingRuleController) {
        this.agentNodeConfigController = agentNodeConfigController;
        this.contextEditController = contextEditController;
        this.settingController = settingController;
        this.decisionTrainingController = decisionTrainingController;
        this.decodingRuleController = decodingRuleController;
    }

    // Universe 도구 — 화면과 같은 컨트롤러를 부른다. 무엇이 보이는지와 역할 판정이 컨트롤러와 그 아래 service 에 있다.
    private ObjectProvider<UniverseController> universeController;
    private ObjectProvider<DbSourceController> dbSourceController;
    private ObjectProvider<UniverseScopeGuard> universeScopeGuard;
    private ObjectProvider<UserRepository> userRepository;

    @Autowired
    public void setUniverseCollaborators(ObjectProvider<UniverseController> universeController,
                                         ObjectProvider<DbSourceController> dbSourceController,
                                         ObjectProvider<UniverseScopeGuard> universeScopeGuard,
                                         ObjectProvider<UserRepository> userRepository) {
        this.universeController = universeController;
        this.dbSourceController = dbSourceController;
        this.universeScopeGuard = universeScopeGuard;
        this.userRepository = userRepository;
    }

    // Semantic Layer 구조 도구 — Semantic Layer 화면과 같은 컨트롤러를 부른다. 범위 판정이 컨트롤러에 있어서다.
    private ObjectProvider<SemanticLayerController> semanticLayerController;
    private ObjectProvider<InformationSchemaController> informationSchemaController;
    private ObjectProvider<UniverseService> universeService;
    private ObjectProvider<DbSourceService> dbSourceService;

    @Autowired
    public void setSemanticLayerStructureCollaborators(
            ObjectProvider<SemanticLayerController> semanticLayerController,
            ObjectProvider<InformationSchemaController> informationSchemaController,
            ObjectProvider<UniverseService> universeService, ObjectProvider<DbSourceService> dbSourceService) {
        this.semanticLayerController = semanticLayerController;
        this.informationSchemaController = informationSchemaController;
        this.universeService = universeService;
        this.dbSourceService = dbSourceService;
    }

    // Code Mapping 의 수집과 JSON 파일 — Code Mappings 화면과 같은 컨트롤러를 부른다. 역할·범위 판정이 컨트롤러와 그 아래에 있다.
    private ObjectProvider<CodeMappingController> codeMappingController;
    private ObjectProvider<VersionWriteGuard> versionWriteGuard;

    @Autowired
    public void setCodeMappingOperationCollaborators(ObjectProvider<CodeMappingController> codeMappingController,
                                                     ObjectProvider<VersionWriteGuard> versionWriteGuard) {
        this.codeMappingController = codeMappingController;
        this.versionWriteGuard = versionWriteGuard;
    }

    // Statistics·분석 근거 도구 — 화면과 같은 컨트롤러를 부른다. 범위·역할 판정은 그 아래 service 가 Trace 의 판정으로 한다.
    private ObjectProvider<AnalysisEvidenceController> analysisEvidenceController;

    @Autowired
    public void setAnalysisEvidenceController(ObjectProvider<AnalysisEvidenceController> analysisEvidenceController) {
        this.analysisEvidenceController = analysisEvidenceController;
    }

    // Resources Version — 설정 영역마다의 view history·op restore 와 Universe 도구의 Assignment Condition 이 화면과 같은 컨트롤러를
    // 부른다. 읽는 역할과 보이는 항목의 판정이 컨트롤러와 그 아래 service 에 있다.
    private ObjectProvider<CheckpointVersionController> checkpointVersionController;
    private ObjectProvider<CheckpointVersionService> checkpointVersionService;

    @Autowired
    public void setResourcesVersionCollaborators(ObjectProvider<CheckpointVersionController> checkpointVersionController,
                                                 ObjectProvider<CheckpointVersionService> checkpointVersionService) {
        this.checkpointVersionController = checkpointVersionController;
        this.checkpointVersionService = checkpointVersionService;
    }

    // Pipelines 화면의 Pipeline Object 목록 — 그 화면의 컨트롤러가 System Admin 을 잰다.
    private ObjectProvider<PipelineController> pipelineController;

    @Autowired
    public void setPipelineController(ObjectProvider<PipelineController> pipelineController) {
        this.pipelineController = pipelineController;
    }

    // Drift 탭이 부르는 컨트롤러를 그대로 부른다 — Drift Watch 는 설정 영역 driftWatch 의 기록·버튼으로 선다.
    private ObjectProvider<SlDriftWatchController> slDriftWatchController;

    @Autowired
    public void setDriftCollaborators(ObjectProvider<SlDriftWatchController> slDriftWatchController) {
        this.slDriftWatchController = slDriftWatchController;
    }

    // Guardrail 탭의 Event 목록 — 그 탭과 같은 컨트롤러를 부른다. 설정 영역 mcpGuardrailEvents 의 기록으로 선다.
    private ObjectProvider<GuardrailController> guardrailController;

    @Autowired
    public void setGuardrailController(ObjectProvider<GuardrailController> guardrailController) {
        this.guardrailController = guardrailController;
    }

    // Detection — Prospector 화면과 같은 컨트롤러를 부른다. 역할 판정이 컨트롤러에 있다. 설정 영역 anomalyWatchRules 의 기록·버튼으로 선다.
    private ObjectProvider<DetectionController> detectionController;
    private ObjectProvider<DetectionService> detectionService;

    @Autowired
    public void setDetectionCollaborators(ObjectProvider<DetectionController> detectionController,
                                          ObjectProvider<DetectionService> detectionService) {
        this.detectionController = detectionController;
        this.detectionService = detectionService;
    }

    // Trace 의 발화 상세·Session 읽기와 Slow Log — 화면의 컨트롤러를 부른다. 범위·역할·가림 판정은 그 아래 service 에 있다. 대화 기록과
    // 신고는 브라우저 채널의 것이라 그 채널을 끈 배포에는 컨트롤러가 없다.
    private ObjectProvider<TraceController> traceController;
    private ObjectProvider<ChatMessageController> chatMessageController;
    private ObjectProvider<ChatVocController> chatVocController;
    private ObjectProvider<SlowEventReader> slowEventReader;

    @Autowired
    public void setTraceCollaborators(ObjectProvider<TraceController> traceController,
                                      ObjectProvider<ChatMessageController> chatMessageController,
                                      ObjectProvider<ChatVocController> chatVocController,
                                      ObjectProvider<SlowEventReader> slowEventReader) {
        this.traceController = traceController;
        this.chatMessageController = chatMessageController;
        this.chatVocController = chatVocController;
        this.slowEventReader = slowEventReader;
    }

    // ReadAuditLog — 화면의 컨트롤러를 부른다. 읽는 역할과 Universe Admin 의 범위 판정이 컨트롤러에 있다.
    private ObjectProvider<AuditLogController> auditLogController;

    @Autowired
    public void setAuditLogCollaborators(ObjectProvider<AuditLogController> auditLogController) {
        this.auditLogController = auditLogController;
    }

    // ReadInquiryPurposes — 조회 목적 기록을 읽던 화면의 컨트롤러. 읽는 역할과 Universe 판정이 컨트롤러에 있다.
    private ObjectProvider<InquiryPurposeController> inquiryPurposeController;

    @Autowired
    public void setInquiryPurposeController(ObjectProvider<InquiryPurposeController> inquiryPurposeController) {
        this.inquiryPurposeController = inquiryPurposeController;
    }

    // EditEval 의 op stop·delete — Eval 화면의 run 이력과 같은 컨트롤러를 부른다. 그 run 의 Universe 판정이 컨트롤러에 있다.
    private ObjectProvider<EvalExecutionController> evalExecutionController;

    @Autowired
    public void setEvalCollaborators(ObjectProvider<EvalExecutionController> evalExecutionController) {
        this.evalExecutionController = evalExecutionController;
    }

    // Query Guard — 화면과 같은 컨트롤러를 부른다. 컨트롤러는 quvi.query-guard.enabled 일 때만 서므로, 꺼진 배포에는 설정 영역
    // queryGuard 의 기록·버튼도 서지 않는다.
    private ObjectProvider<QueryGuardPoolController> queryGuardPoolController;
    private ObjectProvider<QueryGuardSimilarityController> queryGuardSimilarityController;
    private ObjectProvider<QueryGuardScheduleController> queryGuardScheduleController;
    private ObjectProvider<QueryGuardGateLogController> queryGuardGateLogController;
    private ObjectProvider<QueryGuardSqlLifecycleService> queryGuardLifecycle;

    @Autowired
    public void setQueryGuardCollaborators(ObjectProvider<QueryGuardPoolController> pool,
                                           ObjectProvider<QueryGuardSimilarityController> similarity,
                                           ObjectProvider<QueryGuardScheduleController> schedule,
                                           ObjectProvider<QueryGuardGateLogController> gateLogs,
                                           ObjectProvider<QueryGuardSqlLifecycleService> lifecycle) {
        this.queryGuardPoolController = pool;
        this.queryGuardSimilarityController = similarity;
        this.queryGuardScheduleController = schedule;
        this.queryGuardGateLogController = gateLogs;
        this.queryGuardLifecycle = lifecycle;
    }

    // Guard Rule — Rules 탭과 같은 컨트롤러. 영역 queryGuard 에 규칙의 기록·버튼으로 붙는다.
    private ObjectProvider<QueryGuardRuleController> queryGuardRuleController;

    @Autowired
    public void setQueryGuardRuleController(ObjectProvider<QueryGuardRuleController> rules) {
        this.queryGuardRuleController = rules;
    }

    // Document Query·Column Profile 도구 — 화면과 같은 컨트롤러를 부른다. 역할·범위 판정이 컨트롤러에 있다.
    private ObjectProvider<DocumentController> documentController;
    private ObjectProvider<DocumentQueryService> documentQueryService;
    private ObjectProvider<ColumnProfileController> columnProfileController;
    private ObjectProvider<ColumnProfileQueryService> columnProfileQueryService;

    @Autowired
    public void setDocumentQueryAndProfileCollaborators(ObjectProvider<DocumentController> documentController,
                                                        ObjectProvider<DocumentQueryService> documentQueryService,
                                                        ObjectProvider<ColumnProfileController> columnProfileController,
                                                        ObjectProvider<ColumnProfileQueryService> columnProfileQueryService) {
        this.documentController = documentController;
        this.documentQueryService = documentQueryService;
        this.columnProfileController = columnProfileController;
        this.columnProfileQueryService = columnProfileQueryService;
    }

    // Prospector 화면의 읽은 목록과 Notifications 화면의 최근 알림 — 그 화면과 같은 service 를 부른다.
    private ObjectProvider<ProspectorReadsService> prospectorReadsService;
    private ObjectProvider<ProspectorSettingsService> prospectorSettingsService;
    private ObjectProvider<NotificationSettingsService> notificationSettingsService;

    @Autowired
    public void setConsoleReadCollaborators(ObjectProvider<ProspectorReadsService> prospectorReadsService,
                                            ObjectProvider<ProspectorSettingsService> prospectorSettingsService,
                                            ObjectProvider<NotificationSettingsService> notificationSettingsService) {
        this.prospectorReadsService = prospectorReadsService;
        this.prospectorSettingsService = prospectorSettingsService;
        this.notificationSettingsService = notificationSettingsService;
    }

    // 목록 화면의 폴더 — 그 목록 화면이 부르는 폴더 문(컨트롤러)을 그대로 부른다. 누가 읽고 고치는지는 그 문이 잰다.
    private ObjectProvider<ListFolderController> listFolderController;
    private ObjectProvider<McpEventController> mcpEventController;
    private ObjectProvider<NotificationSettingsController> notificationSettingsController;

    @Autowired
    public void setListFolderCollaborators(ObjectProvider<ListFolderController> listFolderController,
                                           ObjectProvider<McpEventController> mcpEventController,
                                           ObjectProvider<NotificationSettingsController> notificationSettingsController) {
        this.listFolderController = listFolderController;
        this.mcpEventController = mcpEventController;
        this.notificationSettingsController = notificationSettingsController;
    }

    // 설정 영역 — Trigger·Notification·DB Source 처럼 Settings 화면 밖의 설정을 ReadResources·EditResources 가 그 화면의 service 로 다룬다.
    private ObjectProvider<SettingArea> settingAreas;

    @Autowired
    public void setSettingAreas(ObjectProvider<SettingArea> settingAreas) {
        this.settingAreas = settingAreas;
    }

    private SettingAreas settingAreas() {
        if (settingAreas == null) {
            return SettingAreas.none();
        }
        return new SettingAreas(settingAreas.orderedStream().toList());
    }

    private AgentSqlService agentSqlService;
    private DbSourceService dbConnectionService;

    @Autowired
    void setSqlCollaborators(AgentSqlService agentSqlService, DbSourceService dbConnectionService) {
        this.agentSqlService = agentSqlService;
        this.dbConnectionService = dbConnectionService;
    }

    // 부를 때 푼다 — 쓰기의 판정은 실행 스택 전부를 끌어와, 기동 시점에 잡으면 이 factory 를 쓰는 서비스와 의존이 한 바퀴를 돈다.
    private ObjectProvider<AgentWriteService> agentWriteService;

    @Autowired
    void setAgentWriteService(ObjectProvider<AgentWriteService> agentWriteService) {
        this.agentWriteService = agentWriteService;
    }

    static final double DEFAULT_READ_WINDOW_FRACTION = 0.25;
    static final int DEFAULT_OPEN_QUESTION_CAP = 10;

    // 초기값은 생성자를 직접 부르는 조립(Spring 밖)용이다 — 없으면 0 으로 서서 읽기 예산이 MIN_TOKENS 로, Question 상한이 0 으로
    // 떨어진다. 그 길도 속성이 없을 때의 배포와 같은 값으로 서게, @Value 의 기본값과 같은 상수를 쓴다.
    @Value("${quvi.quvibot.read.window-fraction:" + DEFAULT_READ_WINDOW_FRACTION + "}")
    private double readWindowFraction = DEFAULT_READ_WINDOW_FRACTION;
    @Value("${quvi.issue.open-question-cap:" + DEFAULT_OPEN_QUESTION_CAP + "}")
    private int openQuestionCap = DEFAULT_OPEN_QUESTION_CAP;
    private final LogSourceService logSourceService;
    private final PromptMainRepository promptRepository;
    private final PromptManagementService promptManagementService;
    private final ToolMainRepository toolRepository;
    private final ToolManagementService toolManagementService;
    private final ResponseFormatMainRepository responseFormatRepository;
    private final ResponseFormatManagementService responseFormatManagementService;
    private final AgentCustomContextService agentCustomContextService;
    private final AgentCustomContextResolver agentCustomContextResolver;
    private final PromptContentHelper promptContentHelper;
    private final ContextVersionResolver contextVersionResolver;
    private final NativeToolCoverage nativeToolCoverage;
    private final ContextScopeService contextScopeService;
    private final McpToolService mcpToolService;
    private final SeedOwnership seedOwnership;
    private final SqlServiceFactory sqlServiceFactory;
    private final ExpressionRetrievalApplier expressionRetrievalApplier;
    private final SemanticService quviSemanticService;
    private final ColumnLabelManagementService columnLabelManagementService;
    private final SessionWorkspaceService sessionWorkspaceService;
    private final WorkspaceExtracts workspaceExtracts;
    private final ReadBudgets readBudgets;

    // 생성자를 직접 부르는 테스트가 여럿이라 밖에서 받는다. 없으면 RetrieveCodeMapping 이 NOT_CONFIGURED 로 답한다.
    private CodeMappingService codeMappingService;

    @Autowired(required = false)
    void setCodeMappingService(CodeMappingService codeMappingService) {
        this.codeMappingService = codeMappingService;
    }

    // 생성자를 직접 부르는 테스트가 여럿이라 밖에서 받는다. 없으면 RetrieveCodeMapping 이 값을 내지 못하고 실패한다 — 가리지
    // 못한 수집 값을 원본으로 내지 않는다.
    private CodeMappingCollectionService codeMappingCollectionService;

    @Autowired(required = false)
    void setCodeMappingCollectionService(CodeMappingCollectionService codeMappingCollectionService) {
        this.codeMappingCollectionService = codeMappingCollectionService;
    }

    // 생성자를 직접 부르는 테스트가 여럿이라 밖에서 받는다. 없으면 Code Mapping 편집 도구가 서지 않는다.
    private CodeMappingCrudService codeMappingCrudService;

    @Autowired(required = false)
    public void setCodeMappingCrudService(CodeMappingCrudService codeMappingCrudService) {
        this.codeMappingCrudService = codeMappingCrudService;
    }

    // 생성자를 직접 부르는 테스트가 여럿이라 밖에서 받는다. 없으면 링크 없이 함께 서는 도구가 제품 소유 설명으로 선다.
    private ToolTuningService toolTuningService;

    @Autowired
    void setToolTuningService(ToolTuningService toolTuningService) {
        this.toolTuningService = toolTuningService;
    }

    public ComponentFactory(
            NodeService nodeService,
            SettingService quviSettingService,
            DocumentEntries documentEntries,
            DocumentEntryService documentEntryService,
            GlobalEvalSettingsService globalEvalSettings,
            EvalRunService evalRunService,
            EvalCaseRepository quviEvalCaseRepository,
            WorkflowTraceReader workflowTraceReader,
            TraceReadService traceReadService,
            SemanticLayerService semanticLayerService,
            SemanticTableRepository tableRepository,
            SemanticColumnRepository columnRepository,
            SemanticExpressionRepository expressionRepository,
            SemanticJoinRepository joinRepository,
            TextStoreService textStoreService,
            AuditLogService auditLogService,
            ToolCallGate toolCallGate,
            ToolResponseTuner toolResponseTuner,
            LogSourceService logSourceService,
            PromptMainRepository promptRepository,
            PromptManagementService promptManagementService,
            ToolMainRepository toolRepository,
            ToolManagementService toolManagementService,
            ResponseFormatMainRepository responseFormatRepository,
            ResponseFormatManagementService responseFormatManagementService,
            AgentCustomContextService agentCustomContextService,
            AgentCustomContextResolver agentCustomContextResolver,
            PromptContentHelper promptContentHelper,
            ContextVersionResolver contextVersionResolver,
            NativeToolCoverage nativeToolCoverage,
            ContextScopeService contextScopeService,
            McpToolService mcpToolService,
            SqlServiceFactory sqlServiceFactory,
            ExpressionRetrievalApplier expressionRetrievalApplier,
            SemanticService quviSemanticService,
            SeedOwnership seedOwnership,
            ColumnLabelManagementService columnLabelManagementService,
            SessionWorkspaceService sessionWorkspaceService,
            WorkspaceExtracts workspaceExtracts,
            ReadBudgets readBudgets,
            EvalCaseVersionService evalCaseVersionService,
            EvalCaseImpactService evalCaseImpactService,
            EvalRunComparisonService evalRunComparisonService) {
        this.evalCaseVersionService = evalCaseVersionService;
        this.evalCaseImpactService = evalCaseImpactService;
        this.evalRunComparisonService = evalRunComparisonService;
        this.sessionWorkspaceService = sessionWorkspaceService;
        this.workspaceExtracts = workspaceExtracts;
        this.readBudgets = readBudgets;
        this.coreServices = new CoreServices(nodeService, textStoreService, auditLogService, toolCallGate, toolResponseTuner);
        this.seedOwnership = seedOwnership;
        this.sqlServiceFactory = sqlServiceFactory;
        this.expressionRetrievalApplier = expressionRetrievalApplier;
        this.quviSemanticService = quviSemanticService;
        this.columnLabelManagementService = columnLabelManagementService;
        this.quviSettingService = quviSettingService;
        this.documentEntries = documentEntries;
        this.documentEntryService = documentEntryService;
        this.globalEvalSettings = globalEvalSettings;
        this.evalRunService = evalRunService;
        this.quviEvalCaseRepository = quviEvalCaseRepository;
        this.workflowTraceReader = workflowTraceReader;
        this.traceReadService = traceReadService;
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.expressionRepository = expressionRepository;
        this.joinRepository = joinRepository;
        this.textStoreService = textStoreService;
        this.logSourceService = logSourceService;
        this.promptRepository = promptRepository;
        this.promptManagementService = promptManagementService;
        this.toolRepository = toolRepository;
        this.toolManagementService = toolManagementService;
        this.responseFormatRepository = responseFormatRepository;
        this.responseFormatManagementService = responseFormatManagementService;
        this.agentCustomContextService = agentCustomContextService;
        this.agentCustomContextResolver = agentCustomContextResolver;
        this.promptContentHelper = promptContentHelper;
        this.contextVersionResolver = contextVersionResolver;
        this.nativeToolCoverage = nativeToolCoverage;
        this.contextScopeService = contextScopeService;
        this.mcpToolService = mcpToolService;
    }

    /**
     * 판정 카드를 세우는 도구 — node 에 붙어 있지 않아도 선다. Suggestions 화면이 카드와 같은 지금 값 → 바꿀 값을 보이려고
     * 부른다. 아무것도 쓰지 않는다.
     */
    public ReviewSuggestionHandler reviewSuggestionHandler() {
        return reviewSuggestionHandler(addEvalCaseHandler(), editEvalCaseHandler(), deleteEvalCaseHandler());
    }

    // 이 factory 가 세우는 자리(MCP 데이터 표면·operator tools)는 모두 밖으로 나가는 자리다 — 질의 agent 와 달리 수집 값을 가린다.
    private List<String[]> shownCodeMappingValues(CodeMapping mapping, List<String[]> pairs, String userId) {
        if (codeMappingCollectionService == null) {
            throw new IllegalStateException("Code Mapping 수집 값을 가릴 자리가 없다");
        }
        return codeMappingCollectionService.pairsForCurrentViewer(mapping, pairs, userId);
    }

    private ExecuteSqlHandler botExecuteSqlHandler(QuviRuntimeConfiguration config) {
        return new ExecuteSqlHandler(agentSqlService,
                userId -> dbConnectionService == null ? null
                        : dbConnectionService.defaultDbSourceForTurn(userId).orElse(null),
                readBudgets.readBudget(readWindowFraction),
                agentWriteService == null ? null : agentWriteService.getIfAvailable(),
                config.getExecSqlPresentation() != null ? config.getExecSqlPresentation() : PresentationConfig.EXEC_SQL);
    }

    private SuggestAddEvalCaseHandler addEvalCaseHandler() {
        return new SuggestAddEvalCaseHandler(quviSettingService, newItemIdentity, evalCaseVersionService,
                agentSuggestionService);
    }

    private SuggestEditEvalCaseHandler editEvalCaseHandler() {
        return new SuggestEditEvalCaseHandler(quviSettingService, quviEvalCaseRepository, textStoreService,
                evalCaseVersionService, evalCrudService, agentSuggestionService);
    }

    private SuggestDeleteEvalCaseHandler deleteEvalCaseHandler() {
        return new SuggestDeleteEvalCaseHandler(quviSettingService, quviEvalCaseRepository, textStoreService,
                evalCaseVersionService, agentSuggestionService);
    }

    private ReviewSuggestionHandler reviewSuggestionHandler(SuggestAddEvalCaseHandler evalCaseCard,
                                                            SuggestEditEvalCaseHandler evalCaseEditCard,
                                                            SuggestDeleteEvalCaseHandler evalCaseDeleteCard) {
        return new ReviewSuggestionHandler(suggestionReviewService, quviSettingService,
                new SuggestionTargetReader(expressionRepository, joinRepository, tableRepository, columnRepository,
                        textStoreService, new GetContextHandler(promptRepository, toolRepository,
                        responseFormatRepository, promptContentHelper, agentCustomContextService,
                        contextVersionResolver, seedOwnership)),
                evalCaseCard, evalCaseEditCard, evalCaseDeleteCard, available(goldSqlRunCheck));
    }

    /**
     * MCP 정방향 서버용 — LLM node/executor 없이 BOT tool 표면(정의 + dispatch multiplexer)만 조립한다.
     * {@link #createExecuteToolLoop} 과 동일 소스(QUVI_BOT step 의 도구 정의 + BOT handler)를
     * 쓰되 {@link ExecuteToolLoop} 를 만들지 않는다("driver 만 갈아끼운다"). 매핑이 비어도 예외 없이 빈
     * 표면을 반환한다(createExecuteToolLoop 의 isEmpty 가드 미적용 — 정방향 tools/list 는 빈 카탈로그 허용).
     */
    public ToolSurface<AgentState> buildBotToolSurface(QuviRuntimeConfiguration config) {
        return buildBotToolSurface(config, coreServices.toolCallGate());
    }

    /**
     * quvi-data 는 LLM 없는 MCP 서버이므로, 운영 도구 목록을 DB 의 QUVI_BOT 노드 배선에 묶지 않고
     * 핸들러가 있는 모든 운영 도구 정의를 직접 조립한다.
     */
    private List<ToolDefinition> mcpSurfaceToolDefinitions(QuviRuntimeConfiguration config) {
        Map<String, ToolDefinition> byName = new LinkedHashMap<>();
        for (ToolName tool : NodeToolHandlers.of(NodeType.QUVI_BOT)) {
            standing(tool.wire(), config).ifPresent(td -> byName.putIfAbsent(td.getName(), td));
        }
        for (ToolDefinition td : AgentStepConfig.linkedToolDefinitions(config.getBotAgentSteps(), NodeType.QUVI_BOT)) {
            byName.putIfAbsent(td.getName(), td);
        }
        return List.copyOf(byName.values());
    }

    /** {@code gate} — MCP 표면의 관문(표면 정책이 있으면 그것, 없으면 tool 정책). */
    public ToolSurface<AgentState> buildBotToolSurface(QuviRuntimeConfiguration config, ToolCallGate gate) {
        List<ToolDefinition> toolDefinitions = forActor(mcpSurfaceToolDefinitions(config), config, name -> true);
        Set<String> allowedToolNames = toolDefinitions.stream()
                .map(ToolDefinition::getName).collect(Collectors.toSet());
        List<ToolHandler<? super ToolState>> handlers =
                buildQuviBotToolHandlers(allowedToolNames, config);
        return new ToolSurface<>(toolDefinitions, surfaceDispatcher(handlers, gate, config));
    }

    // Guardrail 은 이 호출이 여기 닿기 전에 표면이 걸었다. 응답 규칙은 설명과 함께 걸리거나 함께 빠진다 — 한쪽만 걸면 같은 Branch 의
    // 두 run 을 비교하는 사람이 반쪽만 돈 실험을 읽는다.
    private <S extends AgentDomainState> ToolDispatcher<S> surfaceDispatcher(
            List<? extends ToolHandler<? super S>> handlers, ToolCallGate gate, QuviRuntimeConfiguration config) {
        return new ToolDispatcher<>(handlers, coreServices.auditLogService(), gate, ToolCallGuard.NONE,
                config.isWithoutToolTuning() ? ToolResponseTuner.NONE : coreServices.toolResponseTuner());
    }

    /** 문 하나에서 편집 도구가 Suggestion 만 남기게 하는 인자. */
    public static final String ARG_SUGGEST_ONLY = "suggestOnly";

    private static final String MERGED_EDIT_NOTE = "\n\nWrites or suggests. The call writes nothing and leaves a "
            + "Suggestion that a Semantic Layer Editor applies when your role cannot write this, or when you pass `"
            + ARG_SUGGEST_ONLY + ": true`; a Suggestion needs `reason` (why it "
            + "should hold) and, if the person said it, `said` (their words verbatim). The result says which: a "
            + "Suggestion comes back with `applied: false`, its id and why it was suggested — tell the person it was "
            + "proposed, not made.";

    /**
     * 문 하나(MCP)에 서는 agent 의 도구 — {@link #buildBotToolSurface(QuviRuntimeConfiguration, ToolCallGate)} 와 같되 편집 도구와 짝인 Suggest
     * 도구가 한 이름이다. 목록에는 편집 도구의 정의 하나가 {@link #ARG_SUGGEST_ONLY}·{@code reason}·{@code said} 를 더해 서고, 쓸지
     * 제안할지는 부르는 쪽이 정해 Suggest 이름으로 보낸다. 그래서 Suggest 핸들러는 정의 없이 실리고(옛 Suggest 이름으로 부르는 client
     * 도 그대로 돈다), 쓸 수 없는 사람의 편집 도구는 정의만 있고 핸들러가 없다 — 이름을 알아도 쓰는 자리가 없다.
     */
    public ToolSurface<AgentState> buildOneDoorToolSurface(QuviRuntimeConfiguration config, ToolCallGate gate) {
        List<ToolDefinition> linked = mcpSurfaceToolDefinitions(config);
        Map<String, ToolDefinition> linkedByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        linked.forEach(d -> linkedByName.putIfAbsent(d.getName(), d));
        List<ToolDefinition> definitions = new ArrayList<>();
        Set<String> listed = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> handlerNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolDefinition d : forActor(linked, config, name -> true)) {
            String edit = AgentSuggestionService.editOf(d.getName());
            String pair = edit == null ? AgentSuggestionService.suggestOf(d.getName()) : null;
            if (edit != null) {
                // 쓸 수 없는 사람에게 선 Suggest 짝 — 그 자리에 편집 도구의 정의를 세운다.
                handlerNames.add(d.getName());
                ToolDefinition editDef = linkedByName.get(edit);
                if (editDef != null && listed.add(editDef.getName())) {
                    definitions.add(mergedEdit(editDef, config.getVersionId()));
                }
            } else if (pair != null) {
                handlerNames.add(d.getName());
                handlerNames.add(pair);
                if (listed.add(d.getName())) {
                    definitions.add(mergedEdit(d, config.getVersionId()));
                }
            } else {
                handlerNames.add(d.getName());
                if (listed.add(d.getName())) {
                    definitions.add(d);
                }
            }
        }
        List<ToolHandler<? super ToolState>> handlers = buildQuviBotToolHandlers(handlerNames, config);
        return new ToolSurface<>(definitions, surfaceDispatcher(handlers, gate, config));
    }

    // 편집 도구의 정의에 Suggest 짝의 근거 인자(reason·said — 짝의 seed 행 그대로)와 suggestOnly 를 더한다. 나머지 인자는 그대로다 —
    // Suggestion 이 받지 않는 인자(권한·화면 전용)는 Suggestion 을 남길 때 서버가 거절한다.
    @SuppressWarnings("unchecked")
    private ToolDefinition mergedEdit(ToolDefinition edit, Long versionId) {
        Map<String, Object> parameters = edit.getParameters() == null ? new LinkedHashMap<>()
                : JsonMappers.DEFAULT.convertValue(edit.getParameters(), LinkedHashMap.class);
        Object props = parameters.get("properties");
        Map<String, Object> properties = props instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
        parameters.putIfAbsent("type", "object");
        parameters.put("properties", properties);
        String suggest = AgentSuggestionService.suggestOf(edit.getName());
        Map<String, Object> pairProps = suggest == null || toolService == null ? Map.of()
                : toolService.getByName(suggest, versionId)
                        .map(t -> ToolService.parameterSchema(t.getToolName(), t.getParameters()))
                        .map(schema -> schema.get("properties") instanceof Map<?, ?> m ? (Map<String, Object>) m
                                : Map.<String, Object>of())
                        .orElse(Map.of());
        for (String name : List.of("reason", "said")) {
            if (pairProps.get(name) != null) {
                properties.putIfAbsent(name, pairProps.get(name));
            }
        }
        properties.putIfAbsent(ARG_SUGGEST_ONLY, Map.of("type", "boolean", "description", "true to leave a "
                + "Suggestion instead of writing, even where you could write. Omit to let the server decide."));
        return ToolDefinition.builder()
                .name(edit.getName())
                .description((edit.getDescription() == null ? "" : edit.getDescription()) + MERGED_EDIT_NOTE)
                .parameters(parameters)
                .build();
    }

    /**
     * MCP 데이터 표면의 direct 도구 — 밖의 agent 가 질의 agent 자리에 앉아 SQL 을 직접 쓴다. 도구 정의는 그 자리(NL2SQL 의
     * SQL_AGENT step)에 link 된 것에서 {@code candidates} 만 고른다 — 이름·설명이 안의 agent 가 받는 것과 같다. 조회는 그
     * 사람에게 닫힌 표를 뺀 질의 소비자 정책으로, 실행은 DB 브라우저 편집기와 같은 관문으로 돈다.
     *
     * <p>{@code config} 는 NL2SQL 범위로 조립한 것이어야 한다. {@code ListTables} 는 질의 agent 의 도구가 아니라(표 목록은
     * 그 자리에서 prompt 로 온다) 정의 없이 handler 만 싣는다 — 정의는 부르는 쪽이 쓴다.
     */
    public ToolSurface<ExecuteSqlState> buildDataToolSurface(QuviRuntimeConfiguration config, Set<String> candidates,
                                                             ToolCallGate gate) {
        return buildDataToolSurface(config, candidates, gate, null, false);
    }

    /**
     * @param addressUniverseId 구성요소 주소를 켠 배포에서 이 사람의 Universe — 아니면 null(응답이 종전과 같다)
     * @param keepsCitations    조회가 설명의 인용 괄호를 남기는가 — 읽은 글을 편집 도구로 고쳐 쓰는 사람의 연결만 참
     */
    public ToolSurface<ExecuteSqlState> buildDataToolSurface(QuviRuntimeConfiguration config, Set<String> candidates,
                                                             ToolCallGate gate, Long addressUniverseId,
                                                             boolean keepsCitations) {
        List<ToolDefinition> toolDefinitions = AgentStepConfig.linkedToolDefinitions(
                config.getAgentSteps(), NodeType.SQL_AGENT).stream()
                .filter(d -> candidates.stream().anyMatch(c -> c.equalsIgnoreCase(d.getName())))
                .toList();
        Set<String> linked = toolDefinitions.stream().map(ToolDefinition::getName).collect(Collectors.toSet());
        QueryReadContext readContext = new QueryReadContext(quviSemanticService, sqlServiceFactory, config,
                addressUniverseId, keepsCitations);
        List<ToolHandler<? super ExecuteSqlState>> handlers = new ArrayList<>();
        handlers.add(new ListTableHandler(readContext));
        if (ToolName.GET_TABLE_SCHEMA.linkedIn(linked)) {
            handlers.add(new GetTableSchemaHandler(readContext, expressionRetrievalApplier));
        }
        if (ToolName.EXECUTE_SQL.linkedIn(linked)) {
            handlers.add(botExecuteSqlHandler(config));
        }
        if (ToolName.RETRIEVE_CODE_MAPPING.linkedIn(linked)) {
            handlers.add(new RetrieveCodeMappingHandler(() -> codeMappingService, readContext, this::shownCodeMappingValues));
        }
        return new ToolSurface<>(toolDefinitions, surfaceDispatcher(handlers, gate, config));
    }

    /**
     * node 에 배선된 도구 중 {@code config} 의 사람이 쓸 수 있는 것 — 정의를 쓸 수 없는 사람에게는 편집 도구 자리에 짝인
     * Suggest 도구를 세운다. 핸들러는 여기서 남은 이름으로만 등록되므로, 빠진 도구는 이름을 알아도 돌 자리가 없다.
     * 링크 없이 함께 서는 도구(CreateBranch, manifest 의 {@code standsWith})도 {@code keep} 이 받는 것만 선다.
     */
    private List<ToolDefinition> forActor(List<ToolDefinition> linked, QuviRuntimeConfiguration config,
                                          Predicate<String> keep) {
        Set<QuviRole> roles = rolesOf(config);
        List<ToolDefinition> out = new ArrayList<>();
        Set<String> suggests = new LinkedHashSet<>();
        for (ToolDefinition d : linked) {
            switch (ToolAccess.of(d.getName(), roles)) {
                case LOAD -> out.add(d);
                case SUGGEST -> {
                    suggests.add(AgentSuggestionService.suggestOf(d.getName()));
                    // 그 화면의 설정 영역을 저장하는 사람에게는 화면 도구도 선다 — area 없는 호출은 Suggest 짝의 길로 간다
                    // (mountSettingAreas).
                    if (ToolAccess.loadsForAreasOnly(d.getName(), roles)) {
                        out.add(d);
                    }
                }
                case HIDE -> { }
            }
        }
        for (String name : suggests) {
            suggestDefinition(name, config.getVersionId()).ifPresent(out::add);
        }
        // 함께 세울 때도 역할은 링크한 것과 같게 잰다.
        for (String name : StandingTools.standingWith(out.stream().map(ToolDefinition::getName).toList(),
                name -> keep.test(name)
                        && ToolAccess.of(name, roles) == ToolAccess.Access.LOAD)) {
            standing(name, config).ifPresent(out::add);
        }
        return out;
    }

        private Set<QuviRole> rolesOf(QuviRuntimeConfiguration config) {
        return userRoleService == null ? Set.of() : userRoleService.rolesOfUserId(config.getUserId());
    }

    /** {@link #buildBotToolSurface} 에 없는 도구가 왜 없는가. {@code standIn} 은 그 자리에 선 Suggest 도구, 없으면 null. */
    public record NotCarried(Cause cause, String standIn) {
        public enum Cause {
            /** 그 사람의 역할이 싣지 않는다 — 배선해도 이 사람에게는 서지 않는다. */
            ROLE,
            /** 이 Version 에서 agent 의 node 에 배선되지 않았고 함께 서는 짝도 없다. */
            WIRING
        }
    }

    /**
     * 계약: {@code toolName} 이 그 config 의 {@link #buildBotToolSurface} 에 없을 때만 부른다 — 있는 도구에도 답을 지어 낸다.
     * 역할을 먼저 본다: 역할이 싣지 않는 도구를 "배선하라" 고 답하면 배선한 뒤에도 그 사람에게는 서지 않는다.
     */
    public NotCarried whyNotCarried(QuviRuntimeConfiguration config, String toolName) {
        return switch (ToolAccess.of(toolName, rolesOf(config))) {
            // 편집 도구가 배선돼 있을 때만 Suggest 도구가 그 자리에 선다.
            case SUGGEST -> new NotCarried(NotCarried.Cause.ROLE,
                    mcpSurfaceToolDefinitions(config)
                            .stream().anyMatch(d -> d.getName().equalsIgnoreCase(toolName))
                            ? AgentSuggestionService.suggestOf(toolName) : null);
            case HIDE -> new NotCarried(NotCarried.Cause.ROLE, null);
            case LOAD -> new NotCarried(NotCarried.Cause.WIRING, null);
        };
    }

    private Optional<ToolDefinition> standing(String toolName, QuviRuntimeConfiguration config) {
        if (toolService == null) {
            return Optional.empty();
        }
        Long versionId = config.getVersionId();
        // 링크된 도구는 NodeConfigResolver 가 Tool Tuning 설명을 입혀 온다 — 여기서 제품 소유 설명을 그대로 쓰면 같은 Branch 에서
        // 함께 선 도구만 튜닝이 빠진다. 링크된 도구가 튜닝 없이 풀린 config 면 함께 선 도구도 그렇게 선다.
        return toolService.getByName(toolName, versionId).map(t -> ToolDefinition.builder()
                .name(t.getToolName())
                .description(toolTuningService == null || config.isWithoutToolTuning() ? t.getDescription()
                        : toolTuningService.descriptionOf(versionId, t.getToolName()).orElse(t.getDescription()))
                .parameters(ToolService.parameterSchema(t.getToolName(), t.getParameters()))
                .build());
    }

    // 답하는 agent 의 Suggest 도구와 같은 행의 parameters 를 쓰고 설명만 바꾼다 — 그 행의 설명은 질문하던 사용자의 말을 근거로
    // 쓰라고 하는데, 여기서는 대화하는 사람이 바로 그 근거다.
    private Optional<ToolDefinition> suggestDefinition(String suggestTool, Long versionId) {
        if (toolService == null) {
            return Optional.empty();
        }
        String edit = AgentSuggestionService.editOf(suggestTool);
        return toolService.getByName(suggestTool, versionId).map(t -> ToolDefinition.builder()
                .name(t.getToolName())
                .description("Proposes what " + edit + " would change — nothing is written; the call waits in this "
                        + "Universe's Suggestion queue until a Semantic Layer Editor applies it. This person cannot write "
                        + "it themselves, so " + edit + " is not available here: use this with the arguments " + edit
                        + " would take, plus reason (why it should hold) and said (this person's own words it rests on, "
                        + "verbatim). Returns the Suggestion's id — tell the person it was proposed, not made.")
                .parameters(ToolService.parameterSchema(t.getToolName(), t.getParameters()))
                .build());
    }

    /** operator tool handlers 빌드 — pipeline link 된 도구만 conditional 등록. */
    private List<ToolHandler<? super ToolState>> buildQuviBotToolHandlers(
            Set<String> allowedToolNames, QuviRuntimeConfiguration config) {
        // 원소 타입이 ? super — SL 상세 조회 핸들러는 질의 agent 와 공유해 AgentDomainState 를 받는다.
        List<ToolHandler<? super ToolState>> handlers = new ArrayList<>();
        if (ToolName.SKILL.linkedIn(allowedToolNames)) {
            handlers.add(new SkillHandler(NodeType.QUVI_BOT));
        }
        if (ToolName.ASK_USER_QUESTION.linkedIn(allowedToolNames)) {
            handlers.add(new AskUserQuestionHandler());
        }
        if (ToolName.ADD_EXPRESSION.linkedIn(allowedToolNames)) {
            handlers.add(new ExpressionAddHandler(semanticLayerService, newItemIdentity,
                    sqlServiceFactory, quviSemanticService, config));
        }
        if (ToolName.EDIT_EXPRESSION.linkedIn(allowedToolNames)) {
            handlers.add(new ExpressionEditHandler(semanticLayerService, expressionRepository,
                    sqlServiceFactory, quviSemanticService, config, evalCaseImpactService));
        }
        if (ToolName.DELETE_EXPRESSION.linkedIn(allowedToolNames)) {
            handlers.add(new ExpressionDeleteHandler(semanticLayerService, expressionRepository,
                    evalCaseImpactService));
        }
        if (ToolName.EDIT_COLUMN.linkedIn(allowedToolNames)) {
            handlers.add(new ColumnEditHandler(semanticLayerService, tableRepository, columnRepository, textStoreService,
                    evalCaseImpactService, ifAvailable(maskFormatPreviewService), ifAvailable(encPreviewService)));
        }
        if (ToolName.SET_COLUMN_VISIBILITY.linkedIn(allowedToolNames)) {
            handlers.add(new SetColumnVisibilityHandler(semanticLayerService, tableRepository, columnRepository));
        }
        if (ToolName.DELETE_COLUMN.linkedIn(allowedToolNames)) {
            handlers.add(new ColumnDeleteHandler(semanticLayerService, tableRepository, columnRepository,
                    evalCaseImpactService));
        }
        if (ToolName.LIST_COLUMN_LABELS.linkedIn(allowedToolNames)) {
            handlers.add(new ListColumnLabelsHandler(columnLabelManagementService, tableRepository, columnRepository));
        }
        if (ToolName.EDIT_COLUMN_LABEL.linkedIn(allowedToolNames)) {
            handlers.add(new EditColumnLabelHandler(columnLabelManagementService, semanticLayerService,
                    tableRepository, columnRepository, textStoreService));
        }
        // Document Query 의 view·op 는 그 컨트롤러를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는 거절된다.
        DocumentController documents = available(documentController);
        DocumentQueryService documentQueries = available(documentQueryService);
        boolean documentQueriesAvailable = documents != null && documentQueries != null;
        ListFolderPart documentQueryFolders = listFolderOnTool("Semantic Layer screen's Document tab",
                "Document Queries — id of a row of ListDocuments view documentQueries", "ListDocuments view folders",
                FolderedList.DOCUMENT_QUERY, EditDocumentHandler::folderCard);
        if (ToolName.LIST_DOCUMENTS.linkedIn(allowedToolNames)) {
            handlers.add(new ListDocumentsHandler(documentEntries, documentEntryService, quviSettingService,
                    documentQueriesAvailable
                            ? new DocumentQueryReadHandler(documents, documentQueries, quviSettingService) : null,
                    documentQueryFolders));
        }
        if (ToolName.EDIT_DOCUMENT.linkedIn(allowedToolNames)) {
            handlers.add(new EditDocumentHandler(documentEntryService, quviSettingService,
                    documentQueriesAvailable
                            ? new DocumentQueryCardHandler(documents, documentQueries, quviSettingService) : null,
                    documentQueryFolders));
        }
        if (ToolName.EDIT_TABLE.linkedIn(allowedToolNames)) {
            handlers.add(new TableEditHandler(semanticLayerService, tableRepository, evalCaseImpactService,
                    ifAvailable(accessRuleService)));
        }
        if (ToolName.DELETE_TABLE.linkedIn(allowedToolNames)) {
            handlers.add(new TableDeleteHandler(semanticLayerService, tableRepository, evalCaseImpactService));
        }
        if (ToolName.ADD_JOIN.linkedIn(allowedToolNames)) {
            handlers.add(new JoinAddHandler(semanticLayerService, newItemIdentity,
                    sqlServiceFactory, quviSemanticService, config));
        }
        if (ToolName.EDIT_JOIN.linkedIn(allowedToolNames)) {
            handlers.add(new JoinEditHandler(semanticLayerService, joinRepository,
                    sqlServiceFactory, quviSemanticService, config, evalCaseImpactService));
        }
        if (ToolName.DELETE_JOIN.linkedIn(allowedToolNames)) {
            handlers.add(new JoinDeleteHandler(semanticLayerService, joinRepository, evalCaseImpactService));
        }
        // ── semantic layer read 도구 (카탈로그 / 상세) ──
        EditingSemanticReadContext readContext =
                new EditingSemanticReadContext(quviSemanticService, sqlServiceFactory, config, true);
        if (ToolName.LIST_TABLES.linkedIn(allowedToolNames)) {
            handlers.add(new ListTableHandler(readContext));
        }
        if (ToolName.GET_TABLE_SCHEMA.linkedIn(allowedToolNames)) {
            // 질의 agent 와 같은 핸들러다. top-K 좁히기는 read context 가 질문을
            // 안 실어 꺼진다.
            handlers.add(new GetTableSchemaHandler(readContext, expressionRetrievalApplier));
        }
        if (ToolName.EXECUTE_SQL.linkedIn(allowedToolNames)) {
            handlers.add(botExecuteSqlHandler(config));
        }
        if (ToolName.RETRIEVE_CODE_MAPPING.linkedIn(allowedToolNames)) {
            ListFolderPart folders = codeMappingFolders();
            handlers.add(new RetrieveCodeMappingHandler(() -> codeMappingService, readContext, this::shownCodeMappingValues,
                    folders == null ? null : folders::placed));
        }
        if (ToolName.EDIT_EVAL.linkedIn(allowedToolNames)) {
            handlers.add(new EditEvalHandler(quviSettingService, available(evalExecutionController),
                    available(versionWriteGuard), sessionWorkspaceService));
        }
        if (ToolName.GET_LOG.linkedIn(allowedToolNames)) {
            handlers.add(new GetLogHandler(logSourceService, readBudgets.readBudget(readWindowFraction),
                    ifAvailable(slowEventReader)));
        }
        TraceController trace = ifAvailable(traceController);
        if (ToolName.GET_WORKFLOW_TRACE.linkedIn(allowedToolNames)) {
            handlers.add(new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                    readBudgets.readBudget(readWindowFraction),
                    trace == null ? null : new WorkflowTraceViews(trace, ifAvailable(chatVocController))));
        }
        if (ToolName.LIST_WORKFLOWS.linkedIn(allowedToolNames)) {
            AnalysisEvidenceController evidenceController = available(analysisEvidenceController);
            handlers.add(new ListWorkflowsHandler(traceReadService, evidenceController == null ? null
                    : new WorkflowStatistics(evidenceController, quviSettingService),
                    trace == null ? null : new WorkflowSessionViews(trace, ifAvailable(chatMessageController),
                            ifAvailable(chatVocController))));
        }
        if (ToolName.READ_AUDIT_LOG.linkedIn(allowedToolNames)) {
            handlers.add(new ReadAuditLogHandler(available(auditLogController)));
        }
        if (ToolName.READ_INQUIRY_PURPOSES.linkedIn(allowedToolNames)) {
            handlers.add(new ReadInquiryPurposesHandler(available(inquiryPurposeController)));
        }
        if (ToolName.READ_EVAL.linkedIn(allowedToolNames)) {
            EvalReadings splits = evalReadings();
            Map<String, ToolHandler<ToolState>> views = new HashMap<>();
            views.put(ReadEvalHandler.STATUS, new ReadEvalStatusHandler(
                    evalRunService, quviSettingService, quviEvalCaseRepository,
                    textStoreService, evalCaseVersionService, globalEvalSettings, evalRunComparisonService)
                    .withEvalSplits(splits));
            views.put(ReadEvalHandler.RUNS, new ReadEvalRunsHandler(evalRunService, quviSettingService)
                    .withEvalSplits(splits));
            EvalExecutionController screenReads = available(evalExecutionController);
            if (screenReads != null) {
                views.putAll(ReadEvalHandler.screenViews(screenReads, quviSettingService, splits));
            }
            handlers.add(new ReadEvalHandler(views));
        }
        SuggestAddEvalCaseHandler evalCaseCard = addEvalCaseHandler();
        SuggestEditEvalCaseHandler evalCaseEditCard = editEvalCaseHandler();
        SuggestDeleteEvalCaseHandler evalCaseDeleteCard = deleteEvalCaseHandler();
        if (ToolName.SUGGEST_ADD_EVAL_CASE.linkedIn(allowedToolNames)) {
            handlers.add(evalCaseCard);
        }
        if (ToolName.SUGGEST_EDIT_EVAL_CASE.linkedIn(allowedToolNames)) {
            handlers.add(evalCaseEditCard);
        }
        if (ToolName.SUGGEST_DELETE_EVAL_CASE.linkedIn(allowedToolNames)) {
            handlers.add(evalCaseDeleteCard);
        }
        if (ToolName.LIST_SUGGESTIONS.linkedIn(allowedToolNames)) {
            handlers.add(new ListSuggestionsHandler(suggestionReviewService, quviSettingService,
                    available(userNames)));
        }
        if (ToolName.REVIEW_SUGGESTION.linkedIn(allowedToolNames)) {
            handlers.add(reviewSuggestionHandler(evalCaseCard, evalCaseEditCard, evalCaseDeleteCard));
        }
        // ── Issue ──
        if (ToolName.SUBMIT_ANALYSIS_REVIEW.linkedIn(allowedToolNames)) {
            handlers.add(new SubmitAnalysisReviewHandler(analysisReviewService));
        }
        if (ToolName.EDIT_ISSUES.linkedIn(allowedToolNames)) {
            handlers.add(new EditIssuesHandler(issueService, quviSettingService, openQuestionCap));
        }
        if (ToolName.READ_ISSUES.linkedIn(allowedToolNames)) {
            handlers.add(new ReadIssuesHandler(issueService, quviSettingService, quFeedLookup));
        }
        // ── Branch 와 Pull Request ──
        if (ToolName.CREATE_BRANCH.linkedIn(allowedToolNames)) {
            handlers.add(new CreateBranchHandler(layerVersionRepository, issueService, quviSettingService));
        }
        if (ToolName.READ_VERSIONS.linkedIn(allowedToolNames)) {
            handlers.add(new ReadVersionsHandler(
                    slVersionController == null ? null : slVersionController.getIfAvailable(), quviSettingService,
                    available(issueController), available(semanticLayerController)));
        }
        if (ToolName.EDIT_VERSIONS.linkedIn(allowedToolNames)) {
            handlers.add(new BranchCardHandler(
                    slVersionController == null ? null : slVersionController.getIfAvailable(),
                    slReviewService == null ? null : slReviewService.getIfAvailable(), layerVersionRepository,
                    tableRepository, quviSettingService));
        }
        addDecisionTrainingHandlers(handlers, allowedToolNames);
        addUniverseHandlers(handlers, allowedToolNames);
        addSemanticLayerStructureHandlers(handlers, allowedToolNames);
        addCodeMappingOperationHandlers(handlers, allowedToolNames);
        // 설정 화면은 사이드바 묶음마다 한 쌍 — 영역은 제 묶음의 쌍에만 선다. Context 묶음의 화면은 제 도구가 영역을 받는다(아래).
        for (SettingBundle bundle : SettingBundle.values()) {
            if (bundle.hosted()) {
                continue;
            }
            if (bundle.read().linkedIn(allowedToolNames)) {
                handlers.add(new ReadSettingAreasHandler(bundle, quviSettingService,
                        settingAreas(), settingAreaParts(), null));
            }
            if (bundle.edit().linkedIn(allowedToolNames)) {
                handlers.add(new EditSettingAreasHandler(bundle, quviSettingService, settingAreas(), settingAreaParts(),
                        null));
            }
        }
        // ── admin context 편집 도구 (prompt / tool / responseFormat / rule) ──
        if (ToolName.LIST_CONTEXTS.linkedIn(allowedToolNames)) {
            handlers.add(new ListContextHandler(
                    promptRepository, toolRepository, responseFormatRepository,
                    agentCustomContextService, contextVersionResolver, nativeToolCoverage,
                    contextScopeService));
        }
        if (ToolName.GET_CONTEXT.linkedIn(allowedToolNames)) {
            handlers.add(new GetContextHandler(
                    promptRepository, toolRepository, responseFormatRepository,
                    promptContentHelper, agentCustomContextService, contextVersionResolver, seedOwnership));
        }
        if (ToolName.EDIT_CONTEXT.linkedIn(allowedToolNames)) {
            handlers.add(new EditContextHandler(
                    promptRepository, promptManagementService, promptContentHelper,
                    toolRepository, toolManagementService,
                    responseFormatRepository, responseFormatManagementService,
                    agentCustomContextService, seedOwnership));
        }
        if (ToolName.ADD_CONTEXT.linkedIn(allowedToolNames)) {
            handlers.add(new AddContextHandler(promptManagementService, agentCustomContextService,
                    contextScopeService, seedOwnership, newItemIdentity));
        }
        if (ToolName.DELETE_CONTEXT.linkedIn(allowedToolNames)) {
            handlers.add(new DeleteContextHandler(promptRepository, promptManagementService,
                    agentCustomContextService, seedOwnership));
        }
        // ── session 작업 공간 — 올린 파일과 agent 가 만든 파일 ──
        if (ToolName.BASH.linkedIn(allowedToolNames)) {
            handlers.add(new BashHandler<>(sessionWorkspaceService, workspaceExtracts,
                    readBudgets.readBudget(readWindowFraction)));
        }
        if (ToolName.WRITE_FILE.linkedIn(allowedToolNames)) {
            handlers.add(WriteFileHandler.xlsxOnly(sessionWorkspaceService));
        }
        if (allowedToolNames.stream().anyMatch(n -> AgentSuggestionService.editOf(n) != null)) {
            handlers.add(new SuggestEditHandler(agentSuggestionService, quviSettingService, allowedToolNames));
        }
        // 남은 이름만 받는다 — MCP 도구는 registry 에 있으면 이름만으로 돈다. 역할로 뺀 MCP 도구가 여기서 다시 서면 안 된다.
        McpToolHandler<ToolState> mcp = new McpToolHandler<>(mcpToolService);
        handlers.add(new ToolHandler<ToolState>() {
            @Override
            public boolean canHandle(String toolName) {
                // namespaced 이름은 대소문자를 접지 않는다 — 대소문자만 다른 두 MCP 도구가 함께 등록될 수 있어, 접으면 node 가
                // 고르지 않은 쪽이 선다.
                return allowedToolNames.contains(toolName) && mcp.canHandle(toolName);
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments)
                    throws Exception {
                return mcp.execute(state, toolName, arguments);
            }

            @Override
            public boolean concurrentSafe(String toolName) {
                return mcp.concurrentSafe(toolName);
            }
        });
        mountSettingAreas(handlers, rolesOf(config));
        return handlers;
    }

    // Context 묶음의 화면 도구에 그 화면의 설정 영역을 얹는다 — area 를 단 호출만 영역으로 간다. 그 도구가 배선에 없으면 영역도
    // 서지 않는다(설정 쌍과 같다). 영역 때문에만 실린 편집 도구는 area 없는 호출을 Suggest 짝으로 보낸다.
    private void mountSettingAreas(List<ToolHandler<? super ToolState>> handlers, Set<QuviRole> roles) {
        SuggestEditHandler suggest = handlers.stream().filter(SuggestEditHandler.class::isInstance)
                .map(SuggestEditHandler.class::cast).findFirst().orElse(null);
        for (SettingBundle bundle : SettingBundle.values()) {
            if (!bundle.hosted()) {
                continue;
            }
            for (int i = 0; i < handlers.size(); i++) {
                ToolHandler<? super ToolState> h = handlers.get(i);
                if (h.canHandle(bundle.read().wire())) {
                    handlers.set(i, new SettingAreaMount(h, new ReadSettingAreasHandler(bundle, quviSettingService,
                            settingAreas(), settingAreaParts(), null)));
                } else if (h.canHandle(bundle.edit().wire())) {
                    ToolHandler<? super ToolState> host =
                            ToolAccess.loadsForAreasOnly(bundle.edit().wire(), roles)
                                    ? SettingAreaMount.suggesting(h, suggest) : h;
                    handlers.set(i, new SettingAreaMount(host, new EditSettingAreasHandler(bundle, quviSettingService,
                            settingAreas(), settingAreaParts(), null)));
                }
            }
        }
    }

    // Decision Training·Decoding Rule — 링크된 것만 선다. service 를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는 서지 않는다.
    private void addDecisionTrainingHandlers(List<ToolHandler<? super ToolState>> handlers,
                                             Set<String> allowedToolNames) {
        DecisionTrainingSetService trainingSet = available(decisionTrainingSet);
        if (ToolName.READ_TRAINING.linkedIn(allowedToolNames)) {
            Map<String, ToolHandler<ToolState>> views = new HashMap<>();
            if (trainingSet != null) {
                views.put(ReadTrainingHandler.EXAMPLES, new ListTrainingExamplesHandler(trainingSet, quviSettingService));
            }
            DecisionTrainingController training = available(decisionTrainingController);
            if (training != null) {
                views.putAll(ReadTrainingHandler.screenViews(training));
            }
            if (!views.isEmpty()) {
                handlers.add(new ReadTrainingHandler(views));
            }
        }
        if (ToolName.EDIT_TRAINING.linkedIn(allowedToolNames)) {
            Map<String, ToolHandler<ToolState>> ops = new HashMap<>();
            if (trainingSet != null) {
                ops.put(EditTrainingHandler.SAMPLE_EXAMPLES,
                        new SampleTrainingExamplesHandler(trainingSet, quviSettingService));
                ops.put(EditTrainingHandler.EDIT_EXAMPLES, new EditTrainingExamplesHandler(trainingSet, quviSettingService));
                ops.put(EditTrainingHandler.PICK_ANSWERS,
                        new PickTrainingExampleAnswersHandler(trainingSet, quviSettingService));
            }
            if (!ops.isEmpty()) {
                handlers.add(new EditTrainingHandler(ops));
            }
        }
        DecodingRuleService decodingRules = available(decodingRuleService);
        DecodingRulePayloadSource decodingPayload = available(decodingRulePayloadSource);
        if (decodingRules != null && decodingPayload != null
                && ToolName.LIST_DECODING_RULES.linkedIn(allowedToolNames)) {
            handlers.add(new ListDecodingRulesHandler(decodingRules, decodingPayload,
                    quviSettingService, available(columnProfileQueryService), available(columnProfileController),
                    available(decodingRuleController)));
        }
        if (decodingRules != null && ToolName.EDIT_DECODING_RULES.linkedIn(allowedToolNames)) {
            handlers.add(new DecodingRuleEditHandler(decodingRules, available(columnProfileController)));
        }
    }

    // Universe — 링크된 것만 선다. 컨트롤러를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는 서지 않는다.
    private void addUniverseHandlers(List<ToolHandler<? super ToolState>> handlers,
                                     Set<String> allowedToolNames) {
        UniverseController universes = available(universeController);
        DbSourceController dbSources = available(dbSourceController);
        if (universes == null || dbSources == null) {
            return;
        }
        if (ToolName.READ_UNIVERSES.linkedIn(allowedToolNames)) {
            handlers.add(new ReadUniversesHandler(universes, dbSources, available(checkpointVersionService)));
        }
        UniverseScopeGuard scopeGuard = available(universeScopeGuard);
        UserRepository users = available(userRepository);
        if (ToolName.EDIT_UNIVERSES.linkedIn(allowedToolNames) && scopeGuard != null && users != null) {
            handlers.add(new EditUniversesHandler(universes, dbSources, scopeGuard, quviSettingService, users,
                    available(checkpointVersionController)));
        }
    }

    // Semantic Layer 구조 — 링크된 것만 선다. 컨트롤러를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는 서지 않는다.
    private void addSemanticLayerStructureHandlers(List<ToolHandler<? super ToolState>> handlers,
                                                   Set<String> allowedToolNames) {
        SemanticLayerController semanticLayer = available(semanticLayerController);
        if (semanticLayer == null) {
            return;
        }
        UniverseService universes = available(universeService);
        DbSourceService dbSources = available(dbSourceService);
        if (ToolName.IMPORT_TABLES.linkedIn(allowedToolNames) && universes != null && dbSources != null) {
            handlers.add(new ImportTablesHandler(semanticLayer, available(informationSchemaController), universes,
                    dbSources, sessionWorkspaceService, quviSettingService));
        }
    }

    // Code Mappings 화면의 수집 기록과 쓰기 — 링크된 것만 선다. 컨트롤러를 꺼내지 못하는 자리(그 bean 이 없는 시험 context)에서는
    // 서지 않는다.
    private void addCodeMappingOperationHandlers(List<ToolHandler<? super ToolState>> handlers,
                                                 Set<String> allowedToolNames) {
        CodeMappingController controller = available(codeMappingController);
        if (controller == null) {
            return;
        }
        if (ToolName.LIST_CODE_MAPPING_RUNS.linkedIn(allowedToolNames)) {
            handlers.add(new CodeMappingReadHandler(controller));
        }
        VersionWriteGuard writeGuard = available(versionWriteGuard);
        if (ToolName.EDIT_CODE_MAPPINGS.linkedIn(allowedToolNames) && writeGuard != null) {
            ListFolderPart folders = codeMappingFolders();
            CodeMappingEdits edits = codeMappingCrudService == null ? null
                    : new CodeMappingEdits(codeMappingCrudService, codeMappingService);
            handlers.add(new CodeMappingCardHandler(controller, writeGuard, sessionWorkspaceService, edits, folders));
        }
    }

    // Code Mappings 화면의 폴더 — RetrieveCodeMapping 의 목록이 읽고 EditCodeMappings 의 폴더 op 가 고친다. 폴더 문을 꺼내지 못하는
    // 자리에서는 null 이다.
    private ListFolderPart codeMappingFolders() {
        return listFolderOnTool("Code Mappings screen", "Code Mappings — a `mappings[].columnHint` from "
                + "RetrieveCodeMapping", "RetrieveCodeMapping's `mappings[].folder`", FolderedList.CODE_MAPPING,
                CodeMappingCardHandler::folderCard);
    }

    // Starter Questions 화면의 검토와 Gold case 목록 — ReadStarterQuestions 의 view 로 선다.
    private ObjectProvider<StarterQuestionAuthoringViewService> starterQuestionViewService;

    @Autowired
    public void setStarterQuestionViewService(ObjectProvider<StarterQuestionAuthoringViewService> viewService) {
        this.starterQuestionViewService = viewService;
    }

    // 설정 영역 화면의 기록과 버튼 — ReadResources 의 view, EditResources 의 op 로 선다. 그 화면의 컨트롤러를 꺼내지 못하는 자리(그 bean 이
    // 없는 시험 context, Query Guard 가 꺼진 배포)에서는 그 화면의 것만 서지 않는다.
    private List<SettingAreaPart> settingAreaParts() {
        List<SettingAreaPart> parts = new ArrayList<>();
        SlDriftWatchController drift = available(slDriftWatchController);
        if (drift != null) {
            parts.add(new DriftWatchView(drift));
        }
        GuardrailController guardrail = available(guardrailController);
        if (guardrail != null) {
            parts.add(new GuardrailEventsView(guardrail));
        }
        DetectionController detections = available(detectionController);
        if (detections != null) {
            parts.add(new DetectionViews(detections));
            DetectionService service = available(detectionService);
            if (service != null) {
                parts.add(new DetectionReview(detections, service));
            }
        }
        QueryGuardPoolController pool = available(queryGuardPoolController);
        QueryGuardSimilarityController similarity = available(queryGuardSimilarityController);
        QueryGuardScheduleController schedule = available(queryGuardScheduleController);
        if (pool != null && similarity != null && schedule != null) {
            QueryGuardGateLogController gateLogs = available(queryGuardGateLogController);
            if (gateLogs != null) {
                parts.add(new QueryGuardViews(pool, similarity, schedule, gateLogs));
            }
            QueryGuardSqlLifecycleService lifecycle = available(queryGuardLifecycle);
            UniverseScopeGuard scopeGuard = available(universeScopeGuard);
            DbSourceService dbSources = available(dbSourceService);
            if (lifecycle != null && scopeGuard != null && dbSources != null) {
                parts.add(new QueryGuardButtons(pool, similarity, schedule, lifecycle, scopeGuard, dbSources));
            }
            QueryGuardRuleController rules = available(queryGuardRuleController);
            if (rules != null && scopeGuard != null && dbSources != null) {
                parts.add(new QueryGuardRules(rules, scopeGuard, dbSources));
            }
        }
        ProspectorReadsService prospectorReads = available(prospectorReadsService);
        ProspectorSettingsService prospectorSettings = available(prospectorSettingsService);
        if (prospectorReads != null && prospectorSettings != null) {
            parts.add(new ProspectorReadsView(prospectorReads, prospectorSettings));
        }
        NotificationSettingsService notificationSettings = available(notificationSettingsService);
        if (notificationSettings != null) {
            parts.add(new RecentNotificationsView(notificationSettings));
        }
        StarterQuestionAuthoringViewService starterQuestions = available(starterQuestionViewService);
        if (starterQuestions != null) {
            parts.add(new StarterQuestionGoldCasesView(starterQuestions));
            parts.add(new StarterQuestionReviewViews(starterQuestions));
        }
        PipelineController pipelines = available(pipelineController);
        if (pipelines != null) {
            parts.add(new PipelineObjectsView(pipelines));
            parts.add(new PipelineRunViews(pipelines));
        }
        AgentNodeConfigController agentNodes = available(agentNodeConfigController);
        ContextEditController contextEdit = available(contextEditController);
        if (agentNodes != null && contextEdit != null) {
            parts.add(new AgentNodeViews(agentNodes, contextEdit));
        }
        // Semantic Layer 화면이 읽는 것 — ListTables area semanticLayer·analysisEvidence 와 ListContexts area semanticContext 의 view.
        SemanticLayerController semanticLayer = available(semanticLayerController);
        if (semanticLayer != null) {
            parts.add(new SemanticLayerViews(semanticLayer));
            parts.add(new SemanticContextViews(semanticLayer));
        }
        AnalysisEvidenceController evidence = available(analysisEvidenceController);
        if (evidence != null) {
            parts.add(new AnalysisEvidenceViews(evidence));
        }
        addListFolderParts(parts);
        addResourcesVersionParts(parts);
        return parts;
    }

    // Resources Version 의 항목은 거의 다 이미 설정 영역이다 — 그 기록과 되돌리기는 그 영역의 view·op 로 선다. Assignment Condition 은
    // 영역이 아니라 Universe 도구가 읽고 되돌린다. 모든 항목을 화면처럼 한 목록으로 읽는 것은 resourcesVersions 영역의 view 다.
    private void addResourcesVersionParts(List<SettingAreaPart> parts) {
        CheckpointVersionController controller = available(checkpointVersionController);
        CheckpointVersionService versions = available(checkpointVersionService);
        if (controller == null || versions == null) {
            return;
        }
        parts.add(new ResourcesVersionsView(controller));
        parts.add(new ResourcesVersionPart("tableOwners", "Universes screen (Semantic Layer approval)",
                Set.of(VersionItemKind.TABLE_OWNER), controller, versions));
        parts.add(new ResourcesVersionPart("dbSources", "DB Sources screen", Set.of(VersionItemKind.DB_SOURCE),
                controller, versions));
        parts.add(new ResourcesVersionPart("dbSourceExecuteAs", "DB Sources screen (Execute as subject)",
                Set.of(VersionItemKind.EXECUTE_AS), controller, versions));
        parts.add(new ResourcesVersionPart("dbSourceWrites", "DB Sources screen (Writes)",
                Set.of(VersionItemKind.WRITES), controller, versions));
        parts.add(new ResourcesVersionPart("pipelines", "Pipelines screen", Set.of(VersionItemKind.PIPELINE),
                controller, versions));
        parts.add(new ResourcesVersionPart("mcpServers", "MCP Servers screen", Set.of(VersionItemKind.MCP_SERVER),
                controller, versions));
        parts.add(new ResourcesVersionPart("mcpGatewayToolPolicies", "MCP Gateway screen (Tool Policies)",
                Set.of(VersionItemKind.TOOL_POLICY, VersionItemKind.TOOL_POLICY_DEFAULT), controller, versions));
        parts.add(new ResourcesVersionPart("mcpGuardrail", "MCP Gateway screen's Guardrail tab",
                Set.of(VersionItemKind.GUARDRAIL_RULE, VersionItemKind.GUARDRAIL_MODE), controller, versions));
        parts.add(new ResourcesVersionPart("apiKeys", "API Key screen", Set.of(VersionItemKind.API_KEY), controller,
                versions));
        parts.add(new ResourcesVersionPart("attributeMapping", "Users screen (IdP tab)",
                Set.of(VersionItemKind.ATTRIBUTE_MAPPING), controller, versions));
    }

    // 폴더를 단 목록이 화면에 있는 영역마다 view folders 와 폴더 버튼 — 붙는 영역이 꺼졌으면 그 영역의 것도 서지 않는다.
    private void addListFolderParts(List<SettingAreaPart> parts) {
        ListFolderController folders = available(listFolderController);
        if (folders != null) {
            parts.add(ListFolderPart.ofList("users", "Users screen", "accounts — userId of a row of ReadResources area "
                    + "users", FolderedList.USER, folders));
            parts.add(ListFolderPart.ofList("apiKeys", "API Key screen", "API Keys — id of a row of ReadResources area "
                    + "apiKeys", FolderedList.API_KEY, folders));
            parts.add(ListFolderPart.ofList("dbSources", "DB Sources screen", "DB Sources — id of a row of ReadResources "
                    + "area dbSources", FolderedList.DB_SOURCE, folders));
            parts.add(ListFolderPart.ofList("pipelines", SettingBundle.PIPELINES, "Pipelines screen", "Pipelines — id of "
                    + "a Pipeline from ReadPipelines", FolderedList.PIPELINE, folders));
            parts.add(ListFolderPart.ofList("mcpServers", "MCP Servers screen", "MCP Servers and Webhooks — id of a row "
                    + "of ReadResources area mcpServers", FolderedList.MCP_SERVER, folders));
        }
        McpEventController events = available(mcpEventController);
        if (events != null) {
            parts.add(ListFolderPart.ofEventConditions("eventConditions", events));
        }
        NotificationSettingsController notifications = available(notificationSettingsController);
        if (notifications != null) {
            parts.add(ListFolderPart.ofRecipients("notificationRecipients", notifications));
        }
    }

    // 설정 화면이 아닌 목록의 폴더 — 그 화면에 닿는 도구의 view·op 로 선다. 공통 문을 꺼내지 못하는 자리(시험 context)에서는 null.
    private ListFolderPart listFolderOnTool(String screen, String items, String readFrom, FolderedList list,
                                            ListFolderPart.CardArgs cardArgs) {
        ListFolderController folders = available(listFolderController);
        return folders == null ? null : ListFolderPart.onTool(screen, items, readFrom, list, folders, cardArgs);
    }

    private static <T> T available(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }
}
