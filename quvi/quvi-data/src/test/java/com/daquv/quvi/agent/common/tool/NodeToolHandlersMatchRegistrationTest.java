package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.service.workspace.ReadBudgets;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import org.springframework.beans.factory.ObjectProvider;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.controller.DetectionController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.controller.AnalysisEvidenceController;
import com.daquv.quvi.controller.QueryGuardGateLogController;
import com.daquv.quvi.controller.QueryGuardPoolController;
import com.daquv.quvi.controller.QueryGuardScheduleController;
import com.daquv.quvi.controller.QueryGuardSimilarityController;
import com.daquv.quvi.controller.SlDriftWatchController;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.controller.InformationSchemaController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceExtracts;

/**
 * Purpose: invariant — node 편집기가 보이는 "그 node 가 처리할 수 있는 도구" 는 실제로 그 node 의 조립이
 * 핸들러를 등록하는 이름과 같다. 표가 등록보다 넓으면 골라도 부를 때마다 실패하는 도구가 선택지에 서고,
 * 좁으면 쓸 수 있는 도구가 선택지에서 사라진다. SQL agent 는 조립이 실행 경로 안에 있어 여기서 잡지 못한다.
 *
 * Rule: SBX-I1, CTX-I12
 */
class NodeToolHandlersMatchRegistrationTest {

    @Test
    void agentNode_tableMatchesFactoryRegistration() {
        ComponentFactory factory = new ComponentFactory(
                mock(NodeService.class), mock(SettingService.class),
                mock(DocumentEntries.class), mock(DocumentEntryService.class),
                mock(GlobalEvalSettingsService.class), mock(EvalRunService.class),
                mock(EvalCaseRepository.class), mock(WorkflowTraceReader.class), mock(TraceReadService.class),
                mock(SemanticLayerService.class), mock(SemanticTableRepository.class),
                mock(SemanticColumnRepository.class), mock(SemanticExpressionRepository.class),
                mock(SemanticJoinRepository.class), mock(TextStoreService.class), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL,
                ToolResponseTuner.NONE,
                mock(LogSourceService.class), mock(PromptMainRepository.class),
                mock(PromptManagementService.class), mock(ToolMainRepository.class),
                mock(ToolManagementService.class), mock(ResponseFormatMainRepository.class),
                mock(ResponseFormatManagementService.class), mock(AgentCustomContextService.class),
                mock(AgentCustomContextResolver.class),
                mock(PromptContentHelper.class), mock(ContextVersionResolver.class), new NativeToolCoverage(),
                mock(ContextScopeService.class), mock(McpToolService.class), mock(SqlServiceFactory.class),
                mock(ExpressionRetrievalApplier.class), mock(SemanticService.class),
                new SeedOwnership(),
                mock(ColumnLabelManagementService.class),
                mock(SessionWorkspaceService.class), mock(WorkspaceExtracts.class), new ReadBudgets(),
                mock(EvalCaseVersionService.class), mock(EvalCaseImpactService.class),
                mock(EvalRunComparisonService.class));
        // 모든 도구를 받는 사람으로 선다 — 역할을 모르면 아무것도 싣지 않는다.
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.rolesOfUserId(any())).thenReturn(QuviRole.expand(Set.of(QuviRole.SYSTEM_ADMIN, QuviRole.UNIVERSE_ADMIN, QuviRole.SL_MAINTAINER)));
        factory.setAccessCollaborators(roles, mock(ToolService.class));
        factory.setDecisionTrainingCollaborators(provider(DecisionTrainingSetService.class));
        factory.setDecodingRuleCollaborators(provider(DecodingRuleService.class),
                provider(DecodingRulePayloadSource.class));
        factory.setUniverseCollaborators(provider(UniverseController.class), provider(DbSourceController.class),
                provider(UniverseScopeGuard.class), provider(UserRepository.class));
        factory.setQueryGuardCollaborators(provider(QueryGuardPoolController.class),
                provider(QueryGuardSimilarityController.class), provider(QueryGuardScheduleController.class),
                provider(QueryGuardGateLogController.class), provider(QueryGuardSqlLifecycleService.class));
        factory.setCodeMappingOperationCollaborators(provider(CodeMappingController.class),
                provider(VersionWriteGuard.class));
        factory.setAnalysisEvidenceController(provider(AnalysisEvidenceController.class));
        factory.setResourcesVersionCollaborators(provider(CheckpointVersionController.class),
                provider(CheckpointVersionService.class));
        factory.setConsoleReadCollaborators(provider(ProspectorReadsService.class),
                provider(ProspectorSettingsService.class), provider(NotificationSettingsService.class));
        factory.setDetectionCollaborators(provider(DetectionController.class), provider(DetectionService.class));
        factory.setCodeMappingCrudService(mock(CodeMappingCrudService.class));
        factory.setDriftCollaborators(provider(SlDriftWatchController.class));
        factory.setDocumentQueryAndProfileCollaborators(provider(DocumentController.class),
                provider(DocumentQueryService.class), provider(ColumnProfileController.class),
                provider(ColumnProfileQueryService.class));
        factory.setSemanticLayerStructureCollaborators(provider(SemanticLayerController.class),
                provider(InformationSchemaController.class), provider(UniverseService.class),
                provider(DbSourceService.class));
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
                .botAgentSteps(List.of(everyToolLinkedIn(NodeType.QUVI_BOT)))
                .build();

        ToolDispatcher<AgentState> handler = factory.buildBotToolSurface(config).handler();

        assertThat(registered(handler)).isEqualTo(NodeToolHandlers.of(NodeType.QUVI_BOT));
    }

    /** Prospector node 에 고른 MCP 도구는 다른 node 처럼 불린다 — 싣고 부르지 못하면 호출마다 "모르는 도구" 로 끝난다. */
    /** 표 밖으로 떨어진 도구는 어느 node 의 선택지에도 서지 않는다. */
    @Test
    void everyNativeTool_isHandledBySomeNode() {
        Set<ToolName> covered = EnumSet.noneOf(ToolName.class);
        for (NodeType nt : NodeType.values()) {
            covered.addAll(NodeToolHandlers.of(nt));
        }
        assertThat(covered).containsExactlyInAnyOrder(ToolName.values());
    }

    @Test
    void onlyToolCallingNodes_handleTools() {
        for (NodeType nt : NodeType.values()) {
            if (nt == NodeType.ORCHESTRATOR) {
                continue; // 저장된 값으로만 남았다 — 도구를 쥐는 node 가 아니다
            }
            assertThat(NodeToolHandlers.of(nt).isEmpty()).as(nt.name()).isEqualTo(!nt.isToolCalling());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(Class<T> type) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        T bean = mock(type);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private static AgentStepConfig everyToolLinkedIn(NodeType nodeType) {
        List<ToolDefinition> all = Arrays.stream(ToolName.values())
                .map(t -> ToolDefinition.builder().name(t.wire()).build())
                .toList();
        return AgentStepConfig.builder()
                .nodeType(nodeType)
                .nodeAlias(nodeType.name())
                .toolDefinitions(all)
                .build();
    }

    private static Set<ToolName> registered(ToolDispatcher<?> handler) {
        Set<ToolName> out = EnumSet.noneOf(ToolName.class);
        for (ToolName t : ToolName.values()) {
            if (handler.handles(t.wire())) out.add(t);
        }
        return out;
    }
}
