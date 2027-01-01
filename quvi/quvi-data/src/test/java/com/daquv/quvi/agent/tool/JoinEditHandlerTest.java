package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticJoinRepository;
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
 * Purpose: invariant — `JoinEditHandler` 의 canonical `ToolResponse` 에러 코드 + partial update(identity = `name`,
 *          설명은 expr 안 주석).
 *            (1) `canHandle("editJoin")` case-insensitive.
 *            (2) `versionId == null` → `PRECONDITION_NOT_MET`.
 *            (3) `name` 누락 → `MISSING_ARGUMENT` (identity 키 필수).
 *            (4) 존재하지 않는 `name` → `INVALID_ARGUMENT` ("not found").
 *            (5) **partial update** — `newExpr` 만 주면 DTO 의 name 은 null, `newName` 만 주면 expr 은 null.
 *            (6) 주석만 고친 `newExpr` 도 변경이다.
 *            (7) `BusinessException(INVALID_INPUT)` → `INVALID_ARGUMENT`, unexpected RuntimeException → 핸들러가
 *                잡지 않는다 (dispatcher 가 `INTERNAL_ERROR`).
 *            (8) 이름 변경과 함께 온 expr 은 rename 이 주석의 자기 인용을 새 이름으로 고쳐 저장한다 — 인용 경고와
 *                changes 는 제출한 expr 이 아니라 저장된 expr 을 말한다.
 *
 * Purpose: incident — 2026-06-25 no-op 무한루프 (ExpressionEditHandler 와 동형). 실질 변경이 없으면 write 없이
 *          `NO_OP_EDIT`(success:false) + 현재 저장 name·expr echo.
 *
 * Rule: SL-C17, MSF-C14, SL-I33
 */
@ExtendWith(MockitoExtension.class)
public class JoinEditHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final Long JOIN_ID = 200L;
    private static final String NAME = "주문_상품";
    private static final String EXPR = "/* 주문 → 상품 */ LEFT JOIN products ON orders.product_id = products.id";
    private static final String NEW_EXPR = "/* 주문 → 추천 상품 */ LEFT JOIN products ON orders.recommended_id = products.id";

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticJoinRepository joinRepository;

    @Mock
    private SqlServiceFactory sqlServiceFactory;

    @Mock
    private SemanticService semanticService;

    // @Value(final) 라 mock 불가 — 실제 builder 인스턴스. handler 는 mock 된 sqlServiceFactory 에
    // 그대로 넘기기만 하므로 내용은 무관.
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
            .userId("user-1").semanticDialect("postgres").build();

    private JoinEditHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new JoinEditHandler(semanticLayerService, joinRepository,
                sqlServiceFactory, semanticService, config, null);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testCanHandle_editJoin_ReturnsTrue() {
        assertThat(handler.canHandle("editJoin")).isTrue();
        assertThat(handler.canHandle("EDITJOIN")).isTrue();
        assertThat(handler.canHandle("EditJoin")).isTrue();
    }

    @Test
    public void testCanHandle_otherTool_ReturnsFalse() {
        assertThat(handler.canHandle("addJoin")).isFalse();
        assertThat(handler.canHandle("deleteJoin")).isFalse();
    }

    @Test
    public void testExecute_nullWorkingVersionId_ReturnsError() throws Exception {
        agentState.setVersionId(null);

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.PRECONDITION_NOT_MET);
    }

    @Test
    public void testExecute_missingName_ReturnsError() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("newExpr", NEW_EXPR);

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin", args));

        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT).contains("'name' is required");
    }

    @Test
    public void testExecute_nameUnknown_ReturnsError() throws Exception {
        when(joinRepository.findByVersionIdAndName(WORKING_VERSION_ID, "없는이름")).thenReturn(Optional.empty());

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", "없는이름", "newExpr", NEW_EXPR)));

        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT).contains("not found");
    }

    @Test
    public void testExecute_newExpr_SetsOnlyExpr() throws Exception {
        stubSave(stubExisting(EXPR));

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", NAME, "newExpr", NEW_EXPR)));

        assertThat(result).contains("\"success\":true");
        ArgumentCaptor<SlJoinDto> captor = ArgumentCaptor.forClass(SlJoinDto.class);
        verify(semanticLayerService).updateJoin(anyLong(), eq(JOIN_ID), captor.capture(), any());
        assertThat(captor.getValue().getExpr()).isEqualTo(NEW_EXPR);
        assertThat(captor.getValue().getName()).isNull();
    }

    @Test
    public void testExecute_commentOnlyChange_IsAChange() throws Exception {
        stubSave(stubExisting(EXPR));

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", NAME,
                        "newExpr", "/* 고친 설명 */ LEFT JOIN products ON orders.product_id = products.id")));

        assertThat(result).contains("\"success\":true");
        verify(semanticLayerService).updateJoin(anyLong(), eq(JOIN_ID), any(SlJoinDto.class), any());
    }

    @Test
    public void testExecute_rename_SetsOnlyName() throws Exception {
        stubExisting(EXPR);

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", NAME, "newName", "주문_추천상품")));

        assertThat(result).contains("\"success\":true");
        ArgumentCaptor<SlJoinDto> captor = ArgumentCaptor.forClass(SlJoinDto.class);
        verify(semanticLayerService).updateJoin(anyLong(), eq(JOIN_ID), captor.capture(), any());
        assertThat(captor.getValue().getName()).isEqualTo("주문_추천상품");
        assertThat(captor.getValue().getExpr()).isNull();
    }

    @Test
    public void testExecute_businessException_ReturnsInvalidArgument() throws Exception {
        stubExisting(EXPR);
        when(semanticLayerService.updateJoin(anyLong(), eq(JOIN_ID), any(SlJoinDto.class), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", NAME, "newExpr", NEW_EXPR)));

        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    public void testExecute_unexpectedException_isLeftToTheDispatcher() throws Exception {
        stubExisting(EXPR);
        when(semanticLayerService.updateJoin(anyLong(), eq(JOIN_ID), any(SlJoinDto.class), any()))
                .thenThrow(new RuntimeException("db error"));

        assertThatThrownBy(() -> handler.execute(agentState, "editJoin",
                Map.of("name", NAME, "newExpr", NEW_EXPR)))
                .hasMessage("db error");
    }

    /** Purpose: incident — 2026-06-25 no-op 무한루프. 저장본과 같은 값을 재제출하면 write 없이 현재 값을 echo 한다. */
    @Test
    public void testExecute_identicalNewExpr_ReturnsNoOpWithCurrentState() throws Exception {
        stubExisting(EXPR);

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin",
                Map.of("name", NAME, "newExpr", EXPR)));

        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).contains(NAME).contains("주문 → 상품");
        verify(semanticLayerService, never()).updateJoin(any(), any(), any(), any());
    }

    @Test
    public void testExecute_identityOnly_ReturnsNoOp() throws Exception {
        stubExisting(EXPR);

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin", Map.of("name", NAME)));

        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        verify(semanticLayerService, never()).updateJoin(any(), any(), any(), any());
    }

    @Test
    public void testExecute_renameWithExprCitingOldName_WarnsOnTheSavedComments() throws Exception {
        SemanticJoin existing = stubExisting(EXPR);
        // service 는 rename 때 이 expr 주석의 자기 인용도 새 이름으로 고쳐 저장한다
        when(semanticLayerService.updateJoin(anyLong(), eq(JOIN_ID), any(SlJoinDto.class), any()))
                .thenAnswer(inv -> {
                    SlJoinDto dto = inv.getArgument(2);
                    existing.update(dto.getName(), dto.getExpr().replace("[[주문_상품]]", "[[주문_추천상품]]"));
                    return existing;
                });
        lenient().when(semanticLayerService.checkDescriptionCitations(any(),
                        argThat(text -> text != null && text.contains("[[주문_상품]]")), isNull()))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(
                        DescriptionCitationChecker.FindingKind.BROKEN, "주문_상품", List.of())));

        String result = whenSuccess("EditJoin", handler.execute(agentState, "editJoin", Map.of("name", NAME, "newName", "주문_추천상품",
                "newExpr", "/* [[주문_상품]] 의 추천 */ LEFT JOIN products ON orders.recommended_id = products.id")));

        assertThat(result).contains("\"success\":true");
        assertThat(result).doesNotContain("descriptionWarnings");
        assertThat(result).contains("[[주문_추천상품]] 의 추천").doesNotContain("[[주문_상품]]");
    }

    private SemanticJoin stubExisting(String expr) {
        SemanticJoin join = SemanticJoin.builder().versionId(WORKING_VERSION_ID).name(NAME).expr(expr).build();
        ReflectionTestUtils.setField(join, "joinId", JOIN_ID);
        when(joinRepository.findByVersionIdAndName(WORKING_VERSION_ID, NAME)).thenReturn(Optional.of(join));
        return join;
    }

    // service 는 저장한 행을 돌려준다 — handler 는 그 expr 로 보고한다
    private void stubSave(SemanticJoin existing) {
        when(semanticLayerService.updateJoin(anyLong(), eq(JOIN_ID), any(SlJoinDto.class), any()))
                .thenAnswer(inv -> {
                    SlJoinDto dto = inv.getArgument(2);
                    existing.update(dto.getName(), dto.getExpr());
                    return existing;
                });
    }
}
