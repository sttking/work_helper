package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.DescriptionCitationChecker;
import com.daquv.quvi.service.sl.SemanticLayerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `TableEditHandler` 의 canonical `ToolResponse` 에러 + table identity
 *          (`tableName` = semantic model 이름) + **누락 필드 보존 semantic**:
 *            (1) `canHandle("editTable")` case-insensitive.
 *            (2) `versionId == null` → `PRECONDITION_NOT_MET`.
 *            (3) `tableName` 누락 또는 blank → `MISSING_ARGUMENT`.
 *            (4) 존재하지 않는 tableName → `INVALID_ARGUMENT` ("Table not found" + 이름 echo —
 *                LLM 가 typo 인지 다른 이름인지 판단 가능)
 *            (5) **누락 필드 보존**: description 만 전달해도 `name` / `dbName` / `schemaName` /
 *                `tableName` 는 기존 entity 값으로 채워서 DTO 빌드 — `updateTable` 은 DTO 를 통째로
 *                쓰므로 비운 필드는 silent 하게 지워진다 (data loss).
 *            (6) description 미전달 또는 blank → 기존 description 보존 (clear 아님) — EditColumn 과 같은 인자 계약이라,
 *                EditColumn 에서 익힌 대로 `""` 를 보낸 agent 가 테이블 설명을 지우지 않는다.
 *            (7) `BusinessException(INVALID_INPUT)` → `INVALID_ARGUMENT`.
 *            (8) unexpected RuntimeException → 핸들러가 잡지 않는다 (dispatcher 가 `INTERNAL_ERROR`).
 *            (9) **이름 변경은 사람이 확인 카드를 누른 뒤에만 cascade 한다**: agent 의 호출은 `confirm=true` 를
 *                넘겨도 `updateTable` 에 cascade=false 로 넘기고, service 가 다시 쓰일 목록(preview)을 돌려주면 저장 없이
 *                그 목록과 확인 카드를 답한다. 카드를 누른 호출(`confirm=true`)이면 cascade=true 로 넘겨 새 이름이 저장된다.
 *            (10) 저장한 description 의 인용 경고는 응답의 `descriptionWarnings` 로 간다 — 인용 없이 쓴 이름은
 *                바꿔 쓸 인용과 함께, 경고가 없으면 그 칸 자체가 없다.
 *                memory 이름을 인용한 것은 memory 는 인용할 수 없다고, 대상이 없는 인용과 질의 표면에 없는 컬럼의
 *                인용도 모두 이미 저장했다고 말한다.
 *            (11) 바뀌는 것이 없는 호출은 저장 없이 `NO_OP_EDIT`(success:false) 로 거부하고 저장된 이름·설명을
 *                echo 한다 — 경고도 다시 싣지 않는다(같은 경고를 다시 받은 agent 는 같은 호출을 되풀이한다).
 *            (12) 이름 변경과 함께 온 설명은 rename 이 자기 인용을 새 이름으로 고쳐 저장한다 — 경고와 changes 는
 *                제출한 글이 아니라 저장된 글을 말한다. 고쳐진 옛 이름 인용을 대상 없다고 경고하면 agent 는
 *                편집이 안 먹었다고 읽고 되풀이한다.
 *
 * Rule: SL-I40, MSF-C14, SL-I33
 */
@ExtendWith(MockitoExtension.class)
public class TableEditHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final Long MODEL_ID = 200L;

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticTableRepository tableRepository;

    private TableEditHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new TableEditHandler(semanticLayerService, tableRepository, null);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testCanHandle_editTable_ReturnsTrue() {
        assertThat(handler.canHandle("editTable")).isTrue();
        assertThat(handler.canHandle("EDITTABLE")).isTrue();
        assertThat(handler.canHandle("EditTable")).isTrue();
    }

    @Test
    public void testCanHandle_otherTool_ReturnsFalse() {
        assertThat(handler.canHandle("editColumn")).isFalse();
        assertThat(handler.canHandle("editExpression")).isFalse();
        assertThat(handler.canHandle("runTest")).isFalse();
    }

    @Test
    public void testExecute_nullWorkingVersionId_ReturnsError() throws Exception {
        agentState.setVersionId(null);
        Map<String, Object> args = Map.of("tableName", "PrjInfo");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(result).contains("versionId is not set");
    }

    @Test
    public void testExecute_missingTableName_ReturnsError() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("description", "new desc");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
        assertThat(result).contains("'tableName' is required");
    }

    @Test
    public void testExecute_blankTableName_ReturnsError() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "   ");
        args.put("description", "new desc");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    public void testExecute_tableNotFound_ReturnsError() throws Exception {
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "Nonexistent"))
                .thenReturn(Optional.empty());

        Map<String, Object> args = Map.of("tableName", "Nonexistent");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
        assertThat(result).contains("Table not found");
        assertThat(result).contains("Nonexistent");
    }

    @Test
    public void testExecute_success_UpdatesDescriptionAndPreservesOtherFields() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("PrjRndFund");
        when(existing.getDescription()).thenReturn("이전 설명");
        when(existing.getDbName()).thenReturn("warehouse");
        when(existing.getSchemaName()).thenReturn("public");
        when(existing.getTableName()).thenReturn("prj_rnd_fund");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjRndFund"))
                .thenReturn(Optional.of(existing));

        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjRndFund");
        args.put("description", "재원별 통계는 PrjInfo와 함께 선택");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("updated successfully");
        assertThat(result).contains("description");
        assertThat(result).contains("이전 설명");
        assertThat(result).contains("재원별 통계는 PrjInfo와 함께 선택");

        ArgumentCaptor<SlTableDto> captor = ArgumentCaptor.forClass(SlTableDto.class);
        verify(semanticLayerService).updateTable(anyLong(), eq(MODEL_ID), captor.capture(), eq(false));
        assertThat(captor.getValue().getName()).isEqualTo("PrjRndFund");
        assertThat(captor.getValue().getDescription()).isEqualTo("재원별 통계는 PrjInfo와 함께 선택");
        assertThat(captor.getValue().getDbName()).isEqualTo("warehouse");
        assertThat(captor.getValue().getSchemaName()).isEqualTo("public");
        assertThat(captor.getValue().getTableName()).isEqualTo("prj_rnd_fund");
    }

    @Test
    public void testExecute_descriptionNull_KeepsExistingDescription() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("기존 설명");
        when(existing.getDbName()).thenReturn("warehouse");
        when(existing.getSchemaName()).thenReturn("public");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));

        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjInfo");
        args.put("newName", "ProjectInfo");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":true");

        ArgumentCaptor<SlTableDto> captor = ArgumentCaptor.forClass(SlTableDto.class);
        verify(semanticLayerService).updateTable(anyLong(), eq(MODEL_ID), captor.capture(), eq(false));
        assertThat(captor.getValue().getDescription()).isEqualTo("기존 설명");
    }

    @Test
    public void testExecute_blankDescriptionWithRename_KeepsExistingDescription() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("기존 설명");
        when(existing.getDbName()).thenReturn("warehouse");
        when(existing.getSchemaName()).thenReturn("public");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));

        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjInfo");
        args.put("newName", "ProjectInfo");
        args.put("description", "");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":true");
        assertThat(result).doesNotContain("\"field\":\"description\"");

        ArgumentCaptor<SlTableDto> captor = ArgumentCaptor.forClass(SlTableDto.class);
        verify(semanticLayerService).updateTable(anyLong(), eq(MODEL_ID), captor.capture(), eq(false));
        assertThat(captor.getValue().getDescription()).isEqualTo("기존 설명");
    }

    @Test
    public void testExecute_blankDescriptionOnly_IsRejectedAsNoOp() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("기존 설명");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));

        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjInfo");
        args.put("description", "  ");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        verify(semanticLayerService, never()).updateTable(any(), any(), any(), anyBoolean());
    }

    /**
     * Purpose: incident — 2026-06-16 editTable no-op 동일 인자 무한 재호출 루프 재발 방지.
     * 제출 description 이 기존값과 동일한데 success 로 답해 LLM 이 같은 인자를 반복 호출했다.
     */
    @Test
    public void testExecute_noChange_IsRejectedAsNoOpWithStoredValues() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("동일한 설명");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));

        Map<String, Object> args = new HashMap<>();
        args.put("tableName", "PrjInfo");
        args.put("description", "동일한 설명");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).contains("--- current name ---\\nPrjInfo").contains("--- current description ---\\n동일한 설명");
        verify(semanticLayerService, never()).updateTable(any(), any(), any(), anyBoolean());
    }

    @Test
    public void testExecute_renameWithDependents_WithoutConfirm_ReturnsListAndAppliesNothing() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_ADW_MVP009S");
        when(existing.getDescription()).thenReturn("old");
        when(existing.getTableName()).thenReturn("TB_ADW_MVP009S");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_ADW_MVP009S"))
                .thenReturn(Optional.of(existing));
        when(semanticLayerService.updateTable(anyLong(), eq(MODEL_ID), any(SlTableDto.class), eq(false)))
                .thenReturn(CascadeDeletePreviewDto.builder().hasDependencies(true)
                        .expressions(List.of(CascadeDeletePreviewDto.DependentEntity.builder()
                                .name("SUM(TB_ADW_MVP009S.BAL)").build()))
                        .joins(List.of()).build());

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_ADW_MVP009S", "newName", "DepositBalance")));

        assertThat(result).contains("\"confirmRequired\":true");
        assertThat(result).contains("SUM(TB_ADW_MVP009S.BAL)");
        assertThat(result).contains("Not applied");
        assertThat(result).doesNotContain("updated successfully");
    }

    @Test
    public void testExecute_renameConfirmed_SavesNewNameWithCascade() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_ADW_MVP009S");
        when(existing.getDescription()).thenReturn("old");
        when(existing.getTableName()).thenReturn("TB_ADW_MVP009S");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_ADW_MVP009S"))
                .thenReturn(Optional.of(existing));
        agentState.setConfirmCardApply(true);

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_ADW_MVP009S", "newName", "DepositBalance", "confirm", true)));

        assertThat(result).contains("updated successfully");
        assertThat(result).contains("DepositBalance");
        ArgumentCaptor<SlTableDto> captor = ArgumentCaptor.forClass(SlTableDto.class);
        verify(semanticLayerService).updateTable(anyLong(), eq(MODEL_ID), captor.capture(), eq(true));
        assertThat(captor.getValue().getName()).isEqualTo("DepositBalance");
        assertThat(captor.getValue().getTableName()).isEqualTo("TB_ADW_MVP009S");
        assertThat(captor.getValue().getDescription()).isEqualTo("old");
    }

    @Test
    public void testExecute_businessException_ReturnsInvalidArgument() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("old");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));
        when(semanticLayerService.updateTable(anyLong(), eq(MODEL_ID), any(SlTableDto.class), eq(false)))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        Map<String, Object> args = Map.of("tableName", "PrjInfo", "description", "new");

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    public void testExecute_unexpectedException_isLeftToTheDispatcher() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("PrjInfo");
        when(existing.getDescription()).thenReturn("old");
        when(existing.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(existing));
        when(semanticLayerService.updateTable(anyLong(), eq(MODEL_ID), any(SlTableDto.class), eq(false)))
                .thenThrow(new RuntimeException("db error"));

        Map<String, Object> args = Map.of("tableName", "PrjInfo", "description", "new");

        assertThatThrownBy(() -> handler.execute(agentState, "editTable", args)).hasMessage("db error");
    }

    @Test
    public void testExecute_descriptionWithUncitedName_ReturnsWarnings() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_A");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_A")).thenReturn(Optional.of(existing));
        when(semanticLayerService.checkDescriptionCitations(any(), eq("TB_B 와 EDPS_CSN 으로 잇는다"), isNull()))
                .thenReturn(List.of(
                        new DescriptionCitationChecker.Finding(DescriptionCitationChecker.FindingKind.UNCITED,
                                "TB_B", List.of("[[TB_B]]")),
                        new DescriptionCitationChecker.Finding(DescriptionCitationChecker.FindingKind.UNCITED,
                                "EDPS_CSN", List.of("[[TB_A.EDPS_CSN]]", "[[TB_B.EDPS_CSN]]", "[[TB_C.EDPS_CSN]]",
                                        "[[TB_D.EDPS_CSN]]"))));

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_A", "description", "TB_B 와 EDPS_CSN 으로 잇는다")));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("descriptionWarnings");
        assertThat(result).contains("Name 'TB_B' is written without a citation. The text is already saved");
        assertThat(result).contains("saving it again as [[TB_B]] lets a rename update it");
        assertThat(result).contains("leave it as is");
        assertThat(result).contains(
                "saving it again as one of [[TB_A.EDPS_CSN]], [[TB_B.EDPS_CSN]], [[TB_C.EDPS_CSN]] (1 more)");
    }

    @Test
    public void testExecute_descriptionWithBrokenCitations_SaysMemoryCannotBeCitedAndTextIsSaved() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_A");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_A")).thenReturn(Optional.of(existing));
        String description = "[[월마감 규칙]] 을 따르고 [[없는이름]] 과 [[TB_A.RNN]] 을 본다";
        when(semanticLayerService.checkDescriptionCitations(any(), eq(description), isNull()))
                .thenReturn(List.of(
                        new DescriptionCitationChecker.Finding(DescriptionCitationChecker.FindingKind.BROKEN,
                                "월마감 규칙", List.of()),
                        new DescriptionCitationChecker.Finding(DescriptionCitationChecker.FindingKind.BROKEN,
                                "없는이름", List.of()),
                        new DescriptionCitationChecker.Finding(DescriptionCitationChecker.FindingKind.INACTIVE,
                                "TB_A.RNN", List.of())));
        when(semanticLayerService.getSemanticContextMemoryTitles(any())).thenReturn(Set.of("월마감 규칙"));

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_A", "description", description)));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("Citation [[월마감 규칙]] names a Semantic Context memory, and a memory cannot "
                + "be cited — of Semantic Context, only a Skill can. The text is already saved.");
        assertThat(result).contains("Citation [[없는이름]] points to no table, column, Expression, Join or Semantic "
                + "Context Skill in this version. The text is already saved.");
        assertThat(result).contains("Citation [[TB_A.RNN]] points to a column that is off the query surface "
                + "(EXCLUDED or DEPRECATED). The text is already saved.");
    }

    @Test
    public void testExecute_unchangedDescription_IsRejectedWithoutWarnings() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getName()).thenReturn("TB_A");
        when(existing.getDescription()).thenReturn("TB_B 와 잇는다");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_A")).thenReturn(Optional.of(existing));
        lenient().when(semanticLayerService.checkDescriptionCitations(any(), eq("TB_B 와 잇는다"), isNull()))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(
                        DescriptionCitationChecker.FindingKind.UNCITED, "TB_B", List.of("[[TB_B]]"))));

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_A", "description", "TB_B 와 잇는다")));

        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).doesNotContain("descriptionWarnings");
    }

    @Test
    public void testExecute_descriptionWithoutFindings_OmitsWarnings() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_A");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_A")).thenReturn(Optional.of(existing));

        String result = whenSuccess("editTable", handler.execute(agentState, "editTable",
                Map.of("tableName", "TB_A", "description", "[[TB_B]] 와 잇는다")));

        assertThat(result).contains("\"success\":true");
        assertThat(result).doesNotContain("descriptionWarnings");
    }

    @Test
    public void testExecute_renameWithDescriptionCitingOldName_WarnsOnTheSavedText() throws Exception {
        SemanticTable existing = mock(SemanticTable.class);
        when(existing.getTableId()).thenReturn(MODEL_ID);
        when(existing.getName()).thenReturn("TB_A");
        when(existing.getDescription()).thenReturn("old");
        when(tableRepository.findByVersionIdAndName(WORKING_VERSION_ID, "TB_A")).thenReturn(Optional.of(existing));
        // service 는 rename 때 dto 설명의 자기 인용을 새 이름으로 고쳐 저장한다
        when(semanticLayerService.updateTable(anyLong(), eq(MODEL_ID), any(SlTableDto.class), eq(true)))
                .thenAnswer(inv -> {
                    SlTableDto dto = inv.getArgument(2);
                    dto.setDescription(dto.getDescription().replace("[[TB_A]]", "[[Balance]]"));
                    return existing;
                });
        lenient().when(semanticLayerService.checkDescriptionCitations(any(), eq("[[TB_A]] 의 잔액"), isNull()))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(
                        DescriptionCitationChecker.FindingKind.BROKEN, "TB_A", List.of())));
        when(semanticLayerService.checkDescriptionCitations(any(), eq("[[Balance]] 의 잔액"), isNull()))
                .thenReturn(List.of());

        agentState.setConfirmCardApply(true);
        String result = whenSuccess("editTable", handler.execute(agentState, "editTable", Map.of("tableName", "TB_A",
                "newName", "Balance", "description", "[[TB_A]] 의 잔액", "confirm", true)));

        assertThat(result).contains("\"success\":true");
        assertThat(result).doesNotContain("descriptionWarnings");
        assertThat(result).contains("[[Balance]] 의 잔액").doesNotContain("[[TB_A]]");
    }
}
