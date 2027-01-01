package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 핸들러 안의 업무 예외는 INVALID_ARGUMENT, 역할 거절은 NOT_AUTHORIZED, Version 상태 거절은
 * PRECONDITION_NOT_MET, 서버 쪽 업무 예외와 그 밖의 예외는 INTERNAL_ERROR 응답으로 모델에 닿고 예외로 닿지 않는다. 없는 id 처럼
 * 모델이 인자를 고쳐 풀 수 있는 실패가 tool 고장으로 읽히면 모델은 고치지 않고 포기하고, 인자로 풀리지 않는 실패가 인자 탓으로
 * 읽히면 멀쩡한 인자를 고쳐 같은 거절을 되풀이한다.
 *
 * Rule: MSF-C12
 */
@ExtendWith(MockitoExtension.class)
class HandlerBusinessExceptionIsInvalidArgumentTest {

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;
    @Mock private TraceReadService traceReadService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private NewItemIdentity newItemIdentity;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private SemanticService semanticService;
    @Mock private QuviRuntimeConfiguration runtimeConfig;
    @Mock private EvalExecutionController evalExecutionController;
    @Mock private VersionWriteGuard versionWriteGuard;

    @TempDir
    Path tmp;

    @Test
    void anUnknownRunIdIsAnInvalidArgument_notAnInternalError() throws Exception {
        given(evalRunService.getRun(404L))
                .willThrow(new BusinessException(ExceptionMessage.NOT_FOUND, "EvalRun not found: 404"));

        JsonNode error = error(call(testStatus(), "ReadEval", Map.of("runId", 404L)));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(error.path("message").asText()).contains("404");
    }

    // 5xx 로 만든 업무 예외도 인자를 고쳐 풀리지 않는다 — INVALID_ARGUMENT 로 보내면 모델이 멀쩡한 인자를 고친다.
    @Test
    void aServerSideFailureIsAnInternalError() throws Exception {
        given(evalRunService.getRun(9L)).willThrow(new IllegalStateException("db down"));
        given(evalRunService.getRun(10L))
                .willThrow(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Result handling failed"));
        ReadEvalStatusHandler handler = testStatus();

        JsonNode unexpected = error(call(handler, "ReadEval", Map.of("runId", 9L)));
        JsonNode serverSide = error(call(handler, "ReadEval", Map.of("runId", 10L)));

        assertThat(unexpected.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
        assertThat(unexpected.path("message").asText()).isEqualTo("db down");
        assertThat(serverSide.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
    }

    // 쓰는 핸들러도 같다 — 저장 중 SQL 분석 서비스에 닿지 못한 실패를 INVALID_ARGUMENT 로 보내면 모델이 이미 맞는
    // expression 을 고쳐 쓴다.
    @Test
    void anEditHandlerSendsAServerSideFailureAsAnInternalError_andARefusalAsAnInvalidArgument() throws Exception {
        ExpressionAddHandler handler = new ExpressionAddHandler(semanticLayerService, newItemIdentity,
                sqlServiceFactory, semanticService, runtimeConfig);
        given(semanticLayerService.createExpression(eq(5L), any(), any()))
                .willThrow(new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR))
                .willThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "unknown column amt"));
        Map<String, Object> args = Map.of("name", "revenue", "expr", "SUM(amt)");

        JsonNode serverSide = error(call(handler, "AddExpression", args));
        JsonNode refused = error(call(handler, "AddExpression", args));

        assertThat(serverSide.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
        assertThat(refused.path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(refused.path("message").asText()).contains("amt");
    }

    // 역할 거절과 Version 상태 거절은 인자를 바꿔서는 풀리지 않는다 — 같은 4xx 라도 이름 중복은 인자로 풀린다.
    @Test
    void aRoleOrVersionStateRefusalIsNotAnInvalidArgument() throws Exception {
        ExpressionAddHandler handler = new ExpressionAddHandler(semanticLayerService, newItemIdentity,
                sqlServiceFactory, semanticService, runtimeConfig);
        given(semanticLayerService.createExpression(eq(5L), any(), any()))
                .willThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "needs Semantic Layer Editor"))
                .willThrow(new BusinessException(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE))
                .willThrow(new BusinessException(ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE))
                .willThrow(new MainVersionNotWritableException(7L, 5L))
                .willThrow(new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE, "revenue exists"));
        Map<String, Object> args = Map.of("name", "revenue", "expr", "SUM(amt)");

        JsonNode role = error(call(handler, "AddExpression", args));
        JsonNode prOpen = error(call(handler, "AddExpression", args));
        JsonNode closed = error(call(handler, "AddExpression", args));
        JsonNode main = error(call(handler, "AddExpression", args));
        JsonNode duplicate = error(call(handler, "AddExpression", args));

        assertThat(role.path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(role.path("message").asText()).contains("Semantic Layer Editor");
        assertThat(prOpen.path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(closed.path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(main.path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(duplicate.path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    // 목록 범위 판정만 권한 거절이다 — 업무 예외를 모두 권한 거절로 뭉치면 고칠 수 있는 인자를 권한 탓으로 읽는다.
    @Test
    void listWorkflowsKeepsTheScopeRefusal_butOtherBusinessExceptionsAreInvalidArguments() throws Exception {
        ListWorkflowsHandler handler = new ListWorkflowsHandler(traceReadService);
        given(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .willThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .willThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        JsonNode refused = error(call(handler, "ListWorkflows", Map.of()));
        JsonNode invalid = error(call(handler, "ListWorkflows", Map.of()));

        assertThat(refused.path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(invalid.path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    // Eval Case 파일 반입 카드도 같은 판정을 따른다 — 거절을 모두 Version 상태로 보내면 모델이 역할·범위·서버 실패를 Branch 탓으로
    // 읽고 Branch 를 바꿔 같은 반입을 되풀이한다.
    @Test
    void theEvalCaseImportCardSortsRefusalsLikeEveryHandler() throws Exception {
        given(quviSettingService.universeIdOf("u1")).willReturn(7L);
        SessionWorkspaceService workspace = SessionWorkspaceService.at(tmp, 10L * 1024 * 1024, 7);
        workspace.put("u1", "s-1", "cases.csv", "question,goldSql\r\nMonthly sales,SELECT 1\r\n"
                .getBytes(StandardCharsets.UTF_8));
        EditEvalHandler handler = new EditEvalHandler(quviSettingService, evalExecutionController, versionWriteGuard,
                workspace);
        willThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "needs Semantic Layer Editor"))
                .willThrow(new BusinessException(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE))
                .willDoNothing()
                .given(versionWriteGuard).checkWritable(5L);
        given(evalExecutionController.planEvalCaseImport(anyString(), any(), anyLong(), anyLong(), any()))
                .willThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Universe 7 is not yours"))
                .willThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "unknown column goldSq"))
                .willThrow(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Result handling failed"));
        Map<String, Object> args = Map.of("op", "import", "file", "cases.csv");

        JsonNode role = error(call(handler, "EditEval", args, "s-1"));
        JsonNode prOpen = error(call(handler, "EditEval", args, "s-1"));
        JsonNode scope = error(call(handler, "EditEval", args, "s-1"));
        JsonNode file = error(call(handler, "EditEval", args, "s-1"));
        JsonNode serverSide = error(call(handler, "EditEval", args, "s-1"));

        assertThat(role.path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(prOpen.path("code").asText()).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(scope.path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(file.path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(file.path("message").asText()).contains("goldSq");
        assertThat(serverSide.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
    }

    private ReadEvalStatusHandler testStatus() {
        given(quviSettingService.universeIdOf(any())).willReturn(7L);
        return new ReadEvalStatusHandler(evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                EvalCaseVersionFixtures.oneVersion(5L, List.of()), evalExecutionService, evalRunComparisonService);
    }

    // dispatcher 를 지나게 부른다 — 모델이 받는 것은 핸들러가 던진 것이 아니라 dispatcher 가 돌려준 응답이다.
    private static String call(ToolHandler<ToolState> handler, String tool,
                               Map<String, Object> arguments) {
        return call(handler, tool, arguments, null);
    }

    private static String call(ToolHandler<ToolState> handler, String tool,
                               Map<String, Object> arguments, String sessionId) {
        ToolDispatcher<AgentState> dispatcher =
                new ToolDispatcher<>(List.of(handler), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
        AgentState state = state();
        state.setSessionId(sessionId);
        return dispatcher.executeTool(state, ToolCall.builder().id("tc-1").name(tool).arguments(arguments).build());
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("u1");
        state.setVersionId(5L);
        return state;
    }

    private static JsonNode error(String response) throws Exception {
        JsonNode node = JsonMappers.DEFAULT.readTree(response);
        assertThat(node.path("success").asBoolean(true)).isFalse();
        return node.path("error");
    }
}
