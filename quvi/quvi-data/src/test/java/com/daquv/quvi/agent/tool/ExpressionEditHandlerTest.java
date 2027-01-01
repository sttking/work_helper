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
import com.daquv.quvi.service.sl.DescriptionCitationChecker;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `ExpressionEditHandler` 의 canonical `ToolResponse` 에러 코드 + partial update semantic
 *          (identity = `name`, 설명은 expr 안 주석).
 *            (1) `canHandle("editExpression")` case-insensitive.
 *            (2) `versionId == null` → `PRECONDITION_NOT_MET`.
 *            (3) `name` 누락 → `MISSING_ARGUMENT` ("'name' is required"). 대상 식별 키 자체가 필수다.
 *            (4) 존재하지 않는 `name` → `INVALID_ARGUMENT` ("not found"). LLM 가 addExpression 으로 fallback
 *                가능성 인식.
 *            (5) **partial update** — DTO 의 변경 *대상 필드만* set. caller 가 누락 필드를 기존 값 clear 로
 *                오해하지 않도록 보장.
 *            (6) `BusinessException(INVALID_INPUT)` → `INVALID_ARGUMENT`.
 *            (7) unexpected RuntimeException → 핸들러가 잡지 않는다 (dispatcher 가 `INTERNAL_ERROR`).
 *            (8) **주석만 고친 편집도 변경이다** — name 이 식별자라 expr 의 주석 한 글자도 같은 항목의 수정이다.
 *            (11) edit 이 닿는 값은 name·expr 과 referenceable 표시다 — 표시만 바꾼 편집도 그것만 쓴다.
 *            (12) 이름 변경과 함께 온 expr 은 rename 이 주석의 자기 인용을 새 이름으로 고쳐 저장한다 — 인용 경고와
 *                 changes 는 제출한 expr 이 아니라 저장된 expr 을 말한다. 고쳐진 옛 이름 인용을 대상 없다고 경고하면
 *                 agent 는 편집이 안 먹었다고 읽고 되풀이한다.
 *
 * Purpose: incident — 2026-06-25 case-17 no-op 무한루프. LLM 이 등록본과 동일한 값을 반복 제출하며 같은
 *          editExpression 을 무한 재호출. (9) 실질 변경 없으면 write 없이 `NO_OP_EDIT`(success:false) + 현재
 *          저장 name·expr echo. (10) newExpr 가 저장 expr 의 공백 변형이면 정규형 동일이라 no-op.
 *
 * Rule: SL-C17, MSF-C14, SL-I33
 */
@ExtendWith(MockitoExtension.class)
public class ExpressionEditHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final Long EXPRESSION_ID = 100L;
    private static final String NAME = "총금액";
    private static final String EXPR = "/* 금액 합계 */ SUM(amount)";
    /** GetTableSchema 가 그 항목에 실어 줄 값과 같은 재료다. */

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticExpressionRepository expressionRepository;

    @Mock
    private SqlServiceFactory sqlServiceFactory;

    @Mock
    private SemanticService semanticService;

    // @Value(final) 라 mock 불가 — 실제 builder 인스턴스. handler 는 mock 된 sqlServiceFactory 에
    // 그대로 넘기기만 하므로 내용은 무관.
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
            .userId("user-1").semanticDialect("postgres").build();

    private ExpressionEditHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new ExpressionEditHandler(semanticLayerService, expressionRepository,
                sqlServiceFactory, semanticService, config, null);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testCanHandle_editExpression_ReturnsTrue() {
        assertThat(handler.canHandle("editExpression")).isTrue();
        assertThat(handler.canHandle("EDITEXPRESSION")).isTrue();
        assertThat(handler.canHandle("EditExpression")).isTrue();
    }

    @Test
    public void testCanHandle_otherTool_ReturnsFalse() {
        assertThat(handler.canHandle("addExpression")).isFalse();
        assertThat(handler.canHandle("runTest")).isFalse();
    }

    @Test
    public void testExecute_nullWorkingVersionId_ReturnsError() throws Exception {
        agentState.setVersionId(null);

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(result).contains("versionId is not set");
    }

    @Test
    public void testExecute_missingName_ReturnsError() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("newExpr", "SUM(other)");

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
        assertThat(result).contains("'name' is required");
    }

    @Test
    public void testExecute_nameUnknown_ReturnsMatchHint() throws Exception {
        // 넘긴 name 이 등록 현황에 없다. 다시 읽으라고 하면 LLM 이 동일 조회를 무한 재호출하므로
        // "not found + name/newName 으로 교정" 으로 안내한다.
        when(expressionRepository.findByVersionIdAndName(WORKING_VERSION_ID, "총 금액"))
                .thenReturn(Optional.empty());

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression",
                Map.of("name", "총 금액", "newExpr", "SUM(x)")));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
        assertThat(result).contains("not found").contains("newName");
    }

    @Test
    public void testExecute_commentOnlyChange_IsAChange() throws Exception {
        // name 이 식별자라 주석만 고친 편집도 같은 항목의 수정이다 — no-op 으로 거부되면 안 된다.
        stubSave(stubExisting(NAME, EXPR));

        Map<String, Object> args = new HashMap<>();
        args.put("name", NAME);
        args.put("newExpr", "/* 고친 설명 */ SUM(amount)");

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", args));

        assertThat(result).contains("\"success\":true");
        ArgumentCaptor<SlExpressionDto> captor = ArgumentCaptor.forClass(SlExpressionDto.class);
        verify(semanticLayerService).updateExpression(anyLong(), eq(EXPRESSION_ID), captor.capture(), any());
        assertThat(captor.getValue().getExpr()).isEqualTo("/* 고친 설명 */ SUM(amount)");
        assertThat(captor.getValue().getName()).isNull();
    }

    @Test
    public void testExecute_rename_OnlySetsName() throws Exception {
        stubExisting(NAME, EXPR);

        Map<String, Object> args = new HashMap<>();
        args.put("name", NAME);
        args.put("newName", "합계금액");

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", args));

        assertThat(result).contains("\"success\":true");
        ArgumentCaptor<SlExpressionDto> captor = ArgumentCaptor.forClass(SlExpressionDto.class);
        verify(semanticLayerService).updateExpression(anyLong(), eq(EXPRESSION_ID), captor.capture(), any());
        assertThat(captor.getValue().getName()).isEqualTo("합계금액");
        assertThat(captor.getValue().getExpr()).isNull();
    }

    @Test
    public void testExecute_referenceableOnly_SetsOnlyTheMark() throws Exception {
        // edit 이 닿는 셋째 값 — 표시만 켠 편집은 no-op 이 아니고, name·expr 은 건드리지 않는다.
        stubExisting(NAME, EXPR);

        Map<String, Object> args = new HashMap<>();
        args.put("name", NAME);
        args.put("referenceable", true);

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", args));

        assertThat(result).contains("\"success\":true");
        ArgumentCaptor<SlExpressionDto> captor = ArgumentCaptor.forClass(SlExpressionDto.class);
        verify(semanticLayerService).updateExpression(anyLong(), eq(EXPRESSION_ID), captor.capture(), any());
        assertThat(captor.getValue().getReferenceable()).isTrue();
        assertThat(captor.getValue().getName()).isNull();
        assertThat(captor.getValue().getExpr()).isNull();
    }

    @Test
    public void testExecute_businessException_ReturnsInvalidArgument() throws Exception {
        stubExisting(NAME, EXPR);
        when(semanticLayerService.updateExpression(anyLong(), eq(EXPRESSION_ID), any(SlExpressionDto.class), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression",
                Map.of("name", NAME, "newExpr", "SUM(other)")));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    public void testExecute_unexpectedException_isLeftToTheDispatcher() throws Exception {
        stubExisting(NAME, EXPR);
        when(semanticLayerService.updateExpression(anyLong(), eq(EXPRESSION_ID), any(SlExpressionDto.class), any()))
                .thenThrow(new RuntimeException("db error"));

        assertThatThrownBy(() -> handler.execute(agentState, "editExpression",
                Map.of("name", NAME, "newExpr", "SUM(other)")))
                .hasMessage("db error");
    }

    /**
     * Purpose: incident — 2026-06-25 case-17 no-op 무한루프. 저장본과 동일한 값을 재제출하던 핵심 패턴. write 없이
     * NO_OP_EDIT + 현재 값을 echo 해 "내 제출 == 저장본"을 LLM 이 확인할 수 있게 해야 루프가 끊긴다.
     */
    @Test
    public void testExecute_identicalNewExpr_ReturnsNoOpWithCurrentState() throws Exception {
        stubExisting(NAME, EXPR);

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression",
                Map.of("name", NAME, "newExpr", EXPR)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        // 현재 저장 name·expr 을 echo — LLM 이 제출값과 대조 가능해야 함
        assertThat(result).contains(NAME).contains("금액 합계");
        verify(semanticLayerService, never()).updateExpression(any(), any(), any(), any());
    }

    /**
     * Purpose: incident — 2026-06-25 no-op. newExpr 가 저장 expr 의 리터럴 밖 공백 변형이면 정규형이
     * 동일하므로 실질 변경 아님 → write 없이 NO_OP_EDIT (불필요한 whitespace churn write 방지).
     */
    @Test
    public void testExecute_newExprWhitespaceVariant_ReturnsNoOpNoWrite() throws Exception {
        stubExisting(NAME, EXPR);

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression",
                Map.of("name", NAME, "newExpr", "/* 금액 합계 */ SUM( amount )")));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        verify(semanticLayerService, never()).updateExpression(any(), any(), any(), any());
    }

    /**
     * Purpose: incident — 2026-06-25 no-op. name(identity)만 제출하고 newName·newExpr 이 없으면 바꿀 게 없음
     * → NO_OP_EDIT (변경 없는 호출이 success 로 위장되지 않게).
     */
    @Test
    public void testExecute_identityOnly_ReturnsNoOp() throws Exception {
        stubExisting(NAME, EXPR);

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        verify(semanticLayerService, never()).updateExpression(any(), any(), any(), any());
    }

    @Test
    public void testExecute_renameWithExprCitingOldName_WarnsOnTheSavedComments() throws Exception {
        SemanticExpression existing = stubExisting(NAME, EXPR);
        // service 는 rename 때 이 expr 주석의 자기 인용도 새 이름으로 고쳐 저장한다
        when(semanticLayerService.updateExpression(anyLong(), eq(EXPRESSION_ID), any(SlExpressionDto.class), any()))
                .thenAnswer(inv -> {
                    SlExpressionDto dto = inv.getArgument(2);
                    existing.update(dto.getName(), dto.getExpr().replace("[[총금액]]", "[[합계금액]]"));
                    return existing;
                });
        lenient().when(semanticLayerService.checkDescriptionCitations(any(),
                        argThat(text -> text != null && text.contains("[[총금액]]")), isNull()))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(
                        DescriptionCitationChecker.FindingKind.BROKEN, "총금액", List.of())));

        String result = whenSuccess("EditExpression", handler.execute(agentState, "editExpression", Map.of("name", NAME,
                "newName", "합계금액", "newExpr", "/* [[총금액]] 의 합계 */ SUM(amount)")));

        assertThat(result).contains("\"success\":true");
        assertThat(result).doesNotContain("descriptionWarnings");
        assertThat(result).contains("[[합계금액]] 의 합계").doesNotContain("[[총금액]]");
    }

    private SemanticExpression stubExisting(String name, String expr) {
        SemanticExpression e = SemanticExpression.builder().versionId(WORKING_VERSION_ID).name(NAME).expr(expr).build();
        ReflectionTestUtils.setField(e, "expressionId", EXPRESSION_ID);
        when(expressionRepository.findByVersionIdAndName(WORKING_VERSION_ID, name)).thenReturn(Optional.of(e));
        return e;
    }

    // service 는 저장한 행을 돌려준다 — handler 는 그 expr 로 보고한다
    private void stubSave(SemanticExpression existing) {
        when(semanticLayerService.updateExpression(anyLong(), eq(EXPRESSION_ID), any(SlExpressionDto.class), any()))
                .thenAnswer(inv -> {
                    SlExpressionDto dto = inv.getArgument(2);
                    existing.update(dto.getName(), dto.getExpr());
                    return existing;
                });
    }
}
