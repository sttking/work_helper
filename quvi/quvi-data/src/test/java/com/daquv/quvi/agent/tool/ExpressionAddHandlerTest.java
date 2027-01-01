package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `ExpressionAddHandler` 의 canonical `ToolResponse` 에러 코드 + identity 정책(identity = `name`,
 *          설명은 expr 안 주석). LLM 이 응답 코드를 보고 다음 action 을 결정하므로 코드명이 바뀌면 prompt
 *          template 와 정합 깨짐.
 *            (1) `canHandle("addExpression")` — case-insensitive.
 *            (2) `versionId == null` → `PRECONDITION_NOT_MET` ("versionId is not set").
 *            (3) `name`·`expr` 인자 누락 → `MISSING_ARGUMENT`. LLM 이 자동 보완 인지.
 *            (4) 같은 versionId 안에 같은 `name` 존재 → `DUPLICATE_NAME` + "editExpression" 안내. LLM 가 다른 tool 로
 *                fallback 하도록 명시 안내.
 *            (5) 성공 → Dto 로 service 에 위임하고 응답이 name 을 싣는다.
 *            (6) `BusinessException(INVALID_INPUT)` → `INVALID_ARGUMENT` (의미 매핑)
 *            (7) unexpected RuntimeException → 핸들러가 잡지 않는다 (dispatcher 가 `INTERNAL_ERROR`)
 */
@ExtendWith(MockitoExtension.class)
public class ExpressionAddHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final String NAME = "총금액";
    private static final String EXPR = "price * quantity";

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticExpressionRepository repository;

    @Mock
    private SqlServiceFactory sqlServiceFactory;

    @Mock
    private SemanticService semanticService;

    // @Value(final) 라 mock 불가 — 실제 builder 인스턴스. handler 는 mock 된 sqlServiceFactory 에
    // 그대로 넘기기만 하므로 내용은 무관.
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
            .userId("user-1").semanticDialect("postgres").build();

    private ExpressionAddHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new ExpressionAddHandler(semanticLayerService,
                new NewItemIdentity(new SemanticNamespace(repository, mock(SemanticJoinRepository.class),
                        mock(SemanticTableRepository.class), mock(SemanticContexts.class)), null, null, null, null, null),
                sqlServiceFactory, semanticService, config);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testCanHandle_ReturnsTrue() {
        assertThat(handler.canHandle("addExpression")).isTrue();
        assertThat(handler.canHandle("ADDEXPRESSION")).isTrue();
    }

    @Test
    public void testCanHandle_otherTool_ReturnsFalse() {
        assertThat(handler.canHandle("editExpression")).isFalse();
        assertThat(handler.canHandle("runTest")).isFalse();
    }

    @Test
    public void testExecute_nullWorkingVersionId_ReturnsError() throws Exception {
        agentState.setVersionId(null);

        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", EXPR)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(result).contains("versionId is not set");
    }

    @Test
    public void testExecute_missingName_ReturnsError() throws Exception {
        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("expr", EXPR)));

        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
        assertThat(result).contains("'name' is required");
    }

    @Test
    public void testExecute_missingExpr_ReturnsError() throws Exception {
        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
        assertThat(result).contains("'expr' is required");
    }

    @Test
    public void testExecute_duplicateName_ReturnsError() throws Exception {
        when(repository.findByVersionIdAndName(WORKING_VERSION_ID, NAME))
                .thenReturn(Optional.of(SemanticExpression.builder().versionId(WORKING_VERSION_ID).name(NAME).expr("x").build()));

        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", EXPR)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.DUPLICATE_NAME);
        assertThat(result).contains("already exists");
        assertThat(result).contains("editExpression");
    }

    @Test
    public void testExecute_success_ReturnsSuccessResponse() throws Exception {
        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", EXPR)));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("created successfully");

        ArgumentCaptor<SlExpressionDto> captor = ArgumentCaptor.forClass(SlExpressionDto.class);
        verify(semanticLayerService).createExpression(eq(WORKING_VERSION_ID), captor.capture(), any());
        assertThat(captor.getValue().getName()).isEqualTo(NAME);
        assertThat(captor.getValue().getExpr()).isEqualTo(EXPR);
    }

    @Test
    public void testExecute_commentCitationWithoutTarget_ReturnsWarningsButSaves() throws Exception {
        // 설명은 expr 안 주석이다 — 인용 점검은 그 주석을 본다. 경고는 저장을 막지 않는다.
        String commented = "/* [[없는이름]] 참고 */ " + EXPR;

        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", commented)));

        assertThat(result).contains("\"success\":true");
        verify(semanticLayerService).checkDescriptionCitations(eq(WORKING_VERSION_ID), eq("[[없는이름]] 참고"), isNull());
    }

    @Test
    public void testExecute_businessException_ReturnsInvalidArgument() throws Exception {
        when(semanticLayerService.createExpression(eq(WORKING_VERSION_ID), any(SlExpressionDto.class), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        String result = whenSuccess("AddExpression", handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", EXPR)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    public void testExecute_unexpectedException_isLeftToTheDispatcher() throws Exception {
        when(semanticLayerService.createExpression(eq(WORKING_VERSION_ID), any(SlExpressionDto.class), any()))
                .thenThrow(new RuntimeException("unexpected"));

        assertThatThrownBy(() -> handler.execute(agentState, "addExpression", Map.of("name", NAME, "expr", EXPR)))
                .hasMessage("unexpected");
    }
}
