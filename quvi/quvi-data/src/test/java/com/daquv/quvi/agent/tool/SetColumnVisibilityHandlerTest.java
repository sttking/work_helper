package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 컬럼 노출 일괄 전환은 통째로 반영되거나 통째로 거절된다, agent 경로에서도.
 *          잠그는 주장:
 *            (1) 이름 하나라도 그 table 에 없으면 정본 경로를 부르지 않고 거절한다 — 일부만 처리한 뒤
 *                성공을 돌려주면 응답 뒤에 처리되지 않은 선택이 남는다.
 *            (2) invert 는 "이 컬럼들만 남기고 나머지" 다 — 나머지 중 INCLUDED/EXCLUDED 가 아닌 컬럼은
 *                대상에서 빠지되 skipped 로 드러난다.
 *            (3) 목표는 INCLUDED/EXCLUDED 뿐이다.
 *            (4) 정본 경로의 거절(다른 종류 섞임 등)은 도구 에러로 그대로 전달된다.
 *            (5) 내려가는 컬럼을 참조하는 파생 정의가 있거나 그 컬럼을 인용한 설명만 있어도 agent 의 호출은 실행하지
 *                않고 목록과 확인 카드만 돌려주며, 카드를 누른 호출(confirm=true)일 때만 cascade 로 실행한다 — 화면의
 *                삭제 모달과 같은 자리.
 *            (6) 응답은 semantic table 이름으로 보고하고, 열을 못 찾은 거절은 physical table 이름을 함께 알린다 —
 *                열 이름이 semantic 이름으로도 physical 이름으로도 빗나갔다는 뜻이다.
 *            (7) 옛 이름 SetColumnStatus 로 불러도 같은 핸들러가 받는다 — 배포 DB 의 행·node 링크와 외부
 *                MCP client 가 아직 그 이름이다.
 *            (8) 대상이 모두 이미 목표 상태면 정본 경로를 부르지 않고 NO_OP_EDIT 로 거절하며 지금 상태를 알린다 —
 *                success 로 돌리면 "진전 없음" 신호가 없다. invert 형태도 같다.
 *
 * Rule: SL-I48, MSF-C14, MSF-C16, SL-I49
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetColumnVisibilityHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long MODEL_ID = 200L;

    @Mock
    private SemanticLayerService semanticLayerService;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;

    private SetColumnVisibilityHandler handler;
    private AgentState agentState;

    @BeforeEach
    void setUp() {
        handler = new SetColumnVisibilityHandler(semanticLayerService, tableRepository, columnRepository);
        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(VERSION_ID);

        SemanticTable model = mock(SemanticTable.class);
        when(model.getTableId()).thenReturn(MODEL_ID);
        when(model.getName()).thenReturn("PrjInfo");
        when(model.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "PrjInfo")).thenReturn(Optional.of(model));

        SemanticColumn id = column(301L, "prj_id", ColumnVisibility.INCLUDED);
        SemanticColumn nm = column(302L, "prj_nm", ColumnVisibility.INCLUDED);
        SemanticColumn regDt = column(303L, "reg_dt", ColumnVisibility.INCLUDED);
        SemanticColumn memo = column(304L, "memo", ColumnVisibility.DEPRECATED);
        SemanticColumn old = column(305L, "old_flag", ColumnVisibility.EXCLUDED);
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID))
                .thenReturn(List.of(memo, old, id, nm, regDt));
    }

    private SemanticColumn column(Long columnId, String columnName, ColumnVisibility type) {
        SemanticColumn e = mock(SemanticColumn.class);
        when(e.getColumnId()).thenReturn(columnId);
        when(e.getName()).thenReturn(columnName);
        when(e.getColumn()).thenReturn(columnName);
        when(e.getVisibility()).thenReturn(type);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, columnName))
                .thenReturn(Optional.of(e));
        return e;
    }

    private Map<String, Object> args(List<String> columns, String type, Boolean invert) {
        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjInfo");
        args.put("columnNames", columns);
        args.put("visibility", type);
        if (invert != null) args.put("invert", invert);
        return args;
    }

    @SuppressWarnings("unchecked")
    private List<Long> capturedIds() {
        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(semanticLayerService).setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), captor.capture(), any(), anyBoolean(), anyBoolean());
        return captor.getValue();
    }

    @Test
    void listedColumns_areHandedToBulkPath_asIds() throws Exception {
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), anyBoolean(), eq(true)))
                .thenReturn(new SlBulkColumnStatusResultDto(2, 0));

        // "PrjInfo.reg_dt" 처럼 table 접두가 붙어 와도 같은 컬럼이다 — GetTableSchema 출력을 그대로 복사한 호출.
        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt", "PrjInfo.prj_nm"), "excluded", null)));

        assertThat(result).contains("\"success\":true").contains("\"changed\":2");
        assertThat(capturedIds()).containsExactlyInAnyOrder(303L, 302L);
    }

    @Test
    void unknownColumn_rejectsWhole_withoutTouchingBulkPath() throws Exception {
        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt", "no_such_col"), "EXCLUDED", null)));

        assertThat(result).contains("\"success\":false").contains("no_such_col");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void invert_targetsTheRest_andReportsIneligibleAsSkipped() throws Exception {
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), anyBoolean(), eq(true)))
                .thenReturn(new SlBulkColumnStatusResultDto(1, 1));

        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("prj_id", "prj_nm"), "EXCLUDED", true)));

        assertThat(result).contains("\"success\":true");
        // 나머지 = reg_dt(INCLUDED) + old_flag(EXCLUDED, 이미 목표 상태). memo 는 DEPRECATED 라 대상 밖.
        assertThat(capturedIds()).containsExactlyInAnyOrder(303L, 305L);
        assertThat(result).contains("\"skipped\":[\"memo(DEPRECATED)\"]");
        assertThat(result).contains("\"changed\":1").contains("\"unchanged\":1");
    }

    @Test
    void allTargetsAlreadyInTargetState_rejectsNoOp_withoutTouchingBulkPath() throws Exception {
        String listed = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("prj_id", "prj_nm"), "INCLUDED", null)));
        // 나머지 = old_flag(이미 EXCLUDED) 뿐, memo 는 DEPRECATED 라 대상 밖.
        String inverted = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("prj_id", "prj_nm", "reg_dt"), "EXCLUDED", true)));

        assertThat(listed).contains("\"success\":false").contains(ToolResponse.NO_OP_EDIT)
                .contains("already INCLUDED").contains("prj_id").contains("prj_nm");
        assertThat(inverted).contains("\"success\":false").contains(ToolResponse.NO_OP_EDIT)
                .contains("already EXCLUDED").contains("old_flag");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void deprecatedTarget_isRejected() throws Exception {
        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt"), "DEPRECATED", null)));

        assertThat(result).contains("\"success\":false").contains(ToolResponse.INVALID_ARGUMENT)
                .contains("INCLUDED or EXCLUDED");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void bulkPathRejection_isSurfacedAsToolError() throws Exception {
        when(semanticLayerService.setColumnStatuses(any(), any(), anyList(), any(), anyBoolean(), eq(true)))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "INCLUDED/EXCLUDED 가 아닌 Semantic Column 은 일괄 전환 대상이 아닙니다: [memo(DEPRECATED)]"));

        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("memo"), "EXCLUDED", null)));

        assertThat(result).contains("\"success\":false").contains("memo(DEPRECATED)");
    }

    private static CascadeDeletePreviewDto previewWith(String exprName) {
        CascadeDeletePreviewDto p = new CascadeDeletePreviewDto();
        p.setHasDependencies(true);
        CascadeDeletePreviewDto.DependentEntity e = new CascadeDeletePreviewDto.DependentEntity();
        e.setId(1L);
        e.setName(exprName);
        p.setExpressions(List.of(e));
        p.setJoins(List.of());
        return p;
    }

    @Test
    void dependents_withoutConfirm_returnsListAndDoesNotApply() throws Exception {
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(false), eq(true)))
                .thenReturn(previewWith("SUM(prj_info.reg_dt)"));

        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt"), "EXCLUDED", null)));

        assertThat(result).contains("\"success\":true").contains("\"confirmRequired\":true")
                .contains("SUM(prj_info.reg_dt)").contains("\"card\"");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), eq(true), anyBoolean());
    }

    @Test
    void accessRuleUsingTheColumn_isListedInImpact_andNotApplied() throws Exception {
        CascadeDeletePreviewDto preview = new CascadeDeletePreviewDto();
        preview.setHasDependencies(true);
        preview.setExpressions(List.of());
        preview.setJoins(List.of());
        preview.setAccessRules(List.of(CascadeDeletePreviewDto.AffectedAccessRule.builder()
                .id(1L).type("where").enforcement("mandatory").expression("reg_dt >= '2020-01-01'").build()));
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(false), eq(true)))
                .thenReturn(preview);

        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt"), "EXCLUDED", null)));

        assertThat(result).contains("\"confirmRequired\":true").contains("\"accessRules\"")
                .contains("where mandatory: reg_dt >= '2020-01-01'").contains("rule defect")
                .doesNotContain("\"deleted\"");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), eq(true), anyBoolean());
    }

    @Test
    void citingDescriptionsOnly_withoutConfirm_returnsKeptAndDoesNotApply() throws Exception {
        CascadeDeletePreviewDto preview = new CascadeDeletePreviewDto();
        preview.setHasDependencies(true);
        preview.setExpressions(List.of());
        preview.setJoins(List.of());
        CascadeDeletePreviewDto.DependentEntity citing = new CascadeDeletePreviewDto.DependentEntity();
        citing.setId(1L);
        citing.setKind("TABLE");
        citing.setName("Customer");
        preview.setDescriptions(List.of(citing));
        // 인용 설명만으로 멈추는 판정은 정본 경로가 stopOnCitations=true 일 때만 한다 — 그 값으로 불렸을 때만 preview 가 온다.
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(false), eq(true)))
                .thenReturn(preview);

        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                args(List.of("reg_dt"), "EXCLUDED", null)));

        assertThat(result).contains("\"confirmRequired\":true").contains("\"kept\"").contains("TABLE Customer")
                .contains("\"card\"").doesNotContain("\"deleted\"");
        verify(semanticLayerService, never()).setColumnStatuses(any(), any(), anyList(), any(), eq(true), anyBoolean());
    }

    @Test
    void dependents_withConfirm_appliesWithCascade() throws Exception {
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(true), eq(true)))
                .thenReturn(new SlBulkColumnStatusResultDto(1, 0));

        Map<String, Object> a = args(List.of("reg_dt"), "EXCLUDED", null);
        a.put("confirm", true);
        agentState.setConfirmCardApply(true);
        String result = whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility", a));

        assertThat(result).contains("\"success\":true").contains("\"changed\":1").doesNotContain("confirmRequired");
    }

    @Test
    void responses_reportSemanticTableName() throws Exception {
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(false), eq(true)))
                .thenReturn(previewWith("SUM(PrjInfo.reg_dt)"));
        when(semanticLayerService.setColumnStatuses(eq(VERSION_ID), eq(MODEL_ID), anyList(), eq(ColumnVisibility.EXCLUDED), eq(true), eq(true)))
                .thenReturn(new SlBulkColumnStatusResultDto(1, 0));

        Map<String, Object> confirmed = args(List.of("reg_dt"), "EXCLUDED", null);
        confirmed.put("confirm", true);

        List<String> responses = List.of(
                whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility", args(List.of("no_such_col"), "EXCLUDED", null))),
                whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility", args(List.of("reg_dt"), "EXCLUDED", null))),
                whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility", confirmed)),
                whenSuccess("SetColumnVisibility", handler.execute(agentState, "SetColumnVisibility",
                        args(List.of("prj_id", "prj_nm", "reg_dt", "memo", "old_flag"), "EXCLUDED", true))));

        assertThat(responses).allSatisfy(r -> assertThat(r).contains("PrjInfo"));
        assertThat(responses.get(0)).contains("physical table prj_info");
        assertThat(responses.subList(1, responses.size())).allSatisfy(r -> assertThat(r).doesNotContain("prj_info"));
    }
}
