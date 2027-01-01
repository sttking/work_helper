package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.sl.DescriptionCitationChecker;
import com.daquv.quvi.service.sl.DescriptionCitationChecker.FindingKind;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlTextStoreKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — `EditColumn` 은 설명만 고치고 노출 여부는 건드리지 않는다.
 *          잠그는 주장 셋:
 *            (1) 설명 변경은 changes 에 before/after 로 실려 돌아온다 (LLM 이 "먹었나" 를 응답만 보고 판단).
 *            (2) EXCLUDED 컬럼은 고치지 않는다 — agent prompt 에 닿지 않는 컬럼이라 고쳐도 의미가 없고,
 *                거절할 때 아무것도 저장하지 않는다.
 *            (3) DEPRECATED 도 이 도구가 다루지 않는다.
 *            (4) 가산성만 고치는 호출은 설명을 건드리지 않고, 모르는 값은 거절한다.
 *            (5) 이름 변경은 확인 뒤에만 cascade 한다 — 다시 쓰일 목록이 오면 저장 없이 확인 카드를 세우고,
 *                카드를 누른 호출(confirm=true)이면 새 이름을 cascade 와 함께 넘긴다.
 *            (6) before 는 저장돼 있던 설명이다 — 설명은 versionId 가 붙은 키로 읽는다. 아래 stub 이 그 키에만
 *                답하므로, 옛 키(columnId 만)로 읽으면 before 가 빈 값이 되어 before 를 보는 test 가 깨진다.
 *            (7) 인용 경고는 설명이 바뀐 호출에만 붙고, 그 컬럼 자신을 검사의 주인으로 넘긴다.
 *            (8) 바뀌는 것이 없는 호출은 저장 없이 `NO_OP_EDIT`(success:false) 로 거부하고 저장된 이름·설명을
 *                echo 한다 — 같은 설명을 되풀이해 보내는 루프를 끊는다.
 *            (9) Display Type 만 고치는 호출은 설명을 건드리지 않고, 빈 값은 지우고, 어휘 밖의 값은 거절하며,
 *                저장본과 같으면 쓰지 않고 지금 값을 echo 한다.
 *            (10) 저장 뒤 인용 검사가 실패해도 응답은 저장 성공이다 — 경고만 빠진다. 실패로 돌리면 agent 는 저장된
 *                 편집을 실패라 전하거나 되풀이한다.
 *            (11) 이름 변경과 함께 온 설명은 rename 이 자기 인용을 새 이름으로 고쳐 저장한다 — 경고와 changes 는
 *                 제출한 글이 아니라 저장된 글을 말한다.
 *            (12) columns 목록은 항목마다 단건과 같은 규칙으로 따로 검증해 되는 것만 쓰고, 안 된 것은 이름·까닭으로 알린다.
 *                 이름 바꾸기·Masking·키 이름과는 섞이지 않고, 한 번에 상한까지만 받으며, "전부" 요청은 컬럼 수가 아니라
 *                 상한만큼의 호출로 끝난다.
 *
 * Rule: SL-C16, SL-I40, MSF-C14, MSF-C16
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ColumnEditHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long MODEL_ID = 200L;
    private static final Long ELEMENT_ID = 300L;
    private static final String DESCRIPTION_KEY = SlTextStoreKey.of(VERSION_ID, ELEMENT_ID);

    @Mock
    private SemanticLayerService semanticLayerService;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;
    @Mock
    private TextStoreService textStoreService;

    private ColumnEditHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new ColumnEditHandler(semanticLayerService, tableRepository, columnRepository,
                textStoreService, null);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(VERSION_ID);
    }

    /** "PrjInfo.reg_dt" 를 주어진 종류의 element 로 해석되게 세팅. */
    private SemanticColumn givenColumn(ColumnVisibility type) {
        SemanticTable model = mock(SemanticTable.class);
        when(model.getTableId()).thenReturn(MODEL_ID);
        when(model.getName()).thenReturn("PrjInfo");
        when(model.getTableName()).thenReturn("prj_info");
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "PrjInfo"))
                .thenReturn(Optional.of(model));

        SemanticColumn element = mock(SemanticColumn.class);
        when(element.getColumnId()).thenReturn(ELEMENT_ID);
        when(element.getVersionId()).thenReturn(VERSION_ID);
        when(element.getVisibility()).thenReturn(type);
        when(element.getName()).thenReturn("regDt");
        when(element.getColumn()).thenReturn("reg_dt");
        when(element.getType()).thenReturn("date");
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, "reg_dt"))
                .thenReturn(Optional.of(element));
        return element;
    }

    private SlColumnDto capturedDto() {
        ArgumentCaptor<SlColumnDto> captor = ArgumentCaptor.forClass(SlColumnDto.class);
        verify(semanticLayerService).updateColumn(anyLong(), eq(ELEMENT_ID), captor.capture(), eq(false));
        return captor.getValue();
    }

    @Test
    public void testCanHandle_editColumn_ReturnsTrue() {
        assertThat(handler.canHandle("editColumn")).isTrue();
        assertThat(handler.canHandle("EditColumn")).isTrue();
        assertThat(handler.canHandle("SetColumnStatus")).isFalse();
    }

    @Test
    public void testExecute_renameWithDependents_WithoutConfirm_AsksForConfirmation() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(semanticLayerService.updateColumn(anyLong(), eq(ELEMENT_ID), any(SlColumnDto.class), eq(false)))
                .thenReturn(new SemanticLayerService.ColumnCascadePreview(CascadeDeletePreviewDto.builder()
                        .hasDependencies(true)
                        .expressions(List.of(CascadeDeletePreviewDto.DependentEntity.builder()
                                .name("MAX(PrjInfo.regDt)").build()))
                        .joins(List.of()).build()));

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn",
                Map.of("columnName", "PrjInfo.reg_dt", "newName", "registeredAt")));

        assertThat(result).contains("\"confirmRequired\":true").contains("MAX(PrjInfo.regDt)");
        assertThat(result).doesNotContain("updated successfully");
        // 카드가 다시 실행할 호출은 이 호출의 인자 그대로다 — confirm 은 적용 경로가 붙인다
        JsonNode card = JsonMappers.DEFAULT.readTree(result).at("/data/card");
        assertThat(card.get("tool").asText()).isEqualTo("EditColumn");
        JsonNode repeat = card.get("arguments");
        assertThat(repeat.get("columnName").asText()).isEqualTo("PrjInfo.reg_dt");
        assertThat(repeat.get("newName").asText()).isEqualTo("registeredAt");
        assertThat(repeat.has("confirm")).isFalse();
        assertThat(repeat.has("description")).isFalse();
    }

    @Test
    public void testExecute_renameConfirmed_SendsNewNameWithCascade() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        agentState.setConfirmCardApply(true);

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn",
                Map.of("columnName", "PrjInfo.reg_dt", "newName", "registeredAt", "confirm", true)));

        assertThat(result).contains("updated successfully").contains("registeredAt");
        ArgumentCaptor<SlColumnDto> captor = ArgumentCaptor.forClass(SlColumnDto.class);
        verify(semanticLayerService).updateColumn(anyLong(), eq(ELEMENT_ID), captor.capture(), eq(true));
        assertThat(captor.getValue().getName()).isEqualTo("registeredAt");
        assertThat(captor.getValue().getColumn()).isEqualTo("reg_dt");
    }

    @Test
    public void testExecute_descriptionChange_ReportsBeforeAndAfter() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "등록일시. 집계 기준일로 쓴다");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("updated successfully");
        assertThat(result).contains("이전 설명").contains("집계 기준일로 쓴다");
        assertThat(result).doesNotContain("visibility");
        SlColumnDto dto = capturedDto();
        assertThat(dto.getDescription()).isEqualTo("등록일시. 집계 기준일로 쓴다");
        assertThat(dto.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    public void testExecute_excludedColumn_IsNotEditable() throws Exception {
        givenColumn(ColumnVisibility.EXCLUDED);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "새 설명");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("Column cannot be edited");
        assertThat(result).contains("EXCLUDED");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    public void testExecute_deprecatedColumn_IsNotEditableHere() throws Exception {
        givenColumn(ColumnVisibility.DEPRECATED);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "새 설명");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("Column cannot be edited");
        assertThat(result).contains("DEPRECATED");
    }

    @Test
    public void testExecute_missingDescription_IsRejected() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    public void testExecute_additivityOnly_KeepsDescriptionAndReportsChange() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("기존 설명");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("additivity", "semi_additive");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"field\":\"additivity\"").contains("SEMI_ADDITIVE");
        assertThat(result).doesNotContain("\"field\":\"description\"");
        SlColumnDto dto = capturedDto();
        assertThat(dto.getDescription()).isEqualTo("기존 설명");
        assertThat(dto.getAdditivity()).isEqualTo(ColumnAdditivity.SEMI_ADDITIVE.name());
    }

    @Test
    public void testExecute_unknownAdditivity_IsRejected() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("additivity", "SOMETIMES");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    public void testExecute_displayTypeOnly_KeepsDescriptionAndReportsChange() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("기존 설명");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("displayType", "VARCHAR");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"field\":\"displayType\"").contains("varchar");
        assertThat(result).doesNotContain("\"field\":\"description\"");
        SlColumnDto dto = capturedDto();
        assertThat(dto.getDescription()).isEqualTo("기존 설명");
        assertThat(dto.getDisplayType()).isEqualTo("varchar");
    }

    @Test
    public void testExecute_emptyDisplayType_ClearsTheDeclaredValue() throws Exception {
        SemanticColumn element = givenColumn(ColumnVisibility.INCLUDED);
        when(element.getDisplayType()).thenReturn("varchar");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("displayType", "");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":true").contains("\"field\":\"displayType\"");
        assertThat(capturedDto().getDisplayType()).isEmpty();
    }

    @Test
    public void testExecute_unknownDisplayType_IsRejected() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("displayType", "string");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false").contains(ToolResponse.INVALID_ARGUMENT);
        verify(semanticLayerService, never()).updateColumn(any(), any(), any(), anyBoolean());
    }

    @Test
    public void testExecute_sameDisplayType_IsRejectedAsNoOp() throws Exception {
        SemanticColumn element = givenColumn(ColumnVisibility.INCLUDED);
        when(element.getDisplayType()).thenReturn("varchar");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("displayType", "varchar");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).contains("--- current displayType ---\\nvarchar");
        verify(semanticLayerService, never()).updateColumn(any(), any(), any(), anyBoolean());
    }

    /** Purpose: incident — 2026-06-25 case-17, 저장본과 같은 설명을 재제출하는 무한루프. */
    @Test
    public void testExecute_sameDescription_IsRejectedAsNoOpWithStoredValues() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("같은 설명");

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "같은 설명");

        when(semanticLayerService.checkDescriptionCitations(any(), any(), any())).thenReturn(List.of(
                new DescriptionCitationChecker.Finding(FindingKind.UNCITED, "reg_dt", List.of("[[PrjInfo.reg_dt]]"))));

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).contains("--- current name ---\\nregDt").contains("--- current description ---\\n같은 설명");
        assertThat(result).doesNotContain("descriptionWarnings");
        verify(semanticLayerService, never()).updateColumn(any(), any(), any(), anyBoolean());
    }

    @Test
    public void testExecute_sameNameAndAdditivity_IsRejectedAsNoOp() throws Exception {
        SemanticColumn element = givenColumn(ColumnVisibility.INCLUDED);
        when(element.getAdditivity()).thenReturn(ColumnAdditivity.SEMI_ADDITIVE);

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("newName", "regDt");
        args.put("additivity", ColumnAdditivity.SEMI_ADDITIVE.name());

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains(ToolResponse.NO_OP_EDIT);
        assertThat(result).contains("--- current additivity ---\\nSEMI_ADDITIVE");
        verify(semanticLayerService, never()).updateColumn(any(), any(), any(), anyBoolean());
    }

    @Test
    public void testExecute_changedDescription_WarnsAsTheColumnsOwnDescription() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");
        when(semanticLayerService.checkDescriptionCitations(any(), eq("새 설명 TB_X"), eq(ELEMENT_ID)))
                .thenReturn(List.of(
                        new DescriptionCitationChecker.Finding(FindingKind.UNCITED, "TB_X", List.of("[[TB_X]]"))));

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "새 설명 TB_X");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("Column updated successfully");
        assertThat(result).contains("descriptionWarnings").contains("Name 'TB_X' is written without a citation");
    }

    @Test
    public void testExecute_citationCheckFailsAfterSave_StillReportsTheSavedEdit() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");
        when(semanticLayerService.checkDescriptionCitations(any(), any(), any())).thenReturn(List.of(
                new DescriptionCitationChecker.Finding(FindingKind.BROKEN, "없는이름", List.of())));
        when(semanticLayerService.getSemanticContextMemoryTitles(any()))
                .thenThrow(new IllegalStateException("repository read failed"));

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("description", "새 설명 [[없는이름]]");

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("\"success\":true").contains("Column updated successfully");
        assertThat(result).contains("새 설명 [[없는이름]]");
        assertThat(result).doesNotContain("descriptionWarnings").doesNotContain(ToolResponse.INTERNAL_ERROR);
    }

    @Test
    public void testExecute_renameWithDescriptionCitingOldName_WarnsOnTheSavedText() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");
        // service 는 rename 때 dto 설명의 자기 인용을 새 이름으로 고쳐 저장한다
        when(semanticLayerService.updateColumn(anyLong(), eq(ELEMENT_ID), any(SlColumnDto.class), eq(true)))
                .thenAnswer(inv -> {
                    SlColumnDto dto = inv.getArgument(2);
                    dto.setDescription(dto.getDescription().replace("[[PrjInfo.regDt]]", "[[PrjInfo.registeredAt]]"));
                    return null;
                });
        when(semanticLayerService.checkDescriptionCitations(any(), eq("[[PrjInfo.regDt]] 기준일"), eq(ELEMENT_ID)))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(FindingKind.BROKEN, "PrjInfo.regDt",
                        List.of())));
        when(semanticLayerService.checkDescriptionCitations(any(), eq("[[PrjInfo.registeredAt]] 기준일"),
                eq(ELEMENT_ID))).thenReturn(List.of());

        Map<String, Object> args = new HashMap<>();
        args.put("columnName", "PrjInfo.reg_dt");
        args.put("newName", "registeredAt");
        args.put("description", "[[PrjInfo.regDt]] 기준일");
        args.put("confirm", true);
        agentState.setConfirmCardApply(true);

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn", args));

        assertThat(result).contains("Column updated successfully");
        assertThat(result).doesNotContain("descriptionWarnings");
        assertThat(result).contains("[[PrjInfo.registeredAt]] 기준일").doesNotContain("[[PrjInfo.regDt]]");
    }

    private SemanticColumn listed(String physical, long id, ColumnVisibility visibility) {
        SemanticColumn element = mock(SemanticColumn.class);
        when(element.getColumnId()).thenReturn(id);
        when(element.getVersionId()).thenReturn(VERSION_ID);
        when(element.getVisibility()).thenReturn(visibility);
        when(element.getName()).thenReturn("c_" + physical);
        when(element.getColumn()).thenReturn(physical);
        when(element.getType()).thenReturn("varchar");
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, physical))
                .thenReturn(Optional.of(element));
        return element;
    }

    private static Map<String, Object> entry(String column, String key, String value) {
        Map<String, Object> entry = new HashMap<>();
        entry.put("column", column);
        entry.put(key, value);
        return entry;
    }

    private JsonNode callColumns(List<Map<String, Object>> columns) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("editColumn",
                handler.execute(agentState, "editColumn", new HashMap<>(Map.of("columns", columns)))));
    }

    private static JsonNode item(JsonNode res, String column) {
        for (JsonNode i : res.at("/data/items")) {
            if (column.equals(i.get("column").asText())) {
                return i;
            }
        }
        throw new AssertionError("no item for " + column + " in " + res);
    }

    @Test
    public void testColumnsList_WritesThePassingEntriesAndNamesEachOneThatDidNot() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");
        SemanticColumn same = listed("same_cd", 301L, ColumnVisibility.INCLUDED);
        when(same.getDisplayType()).thenReturn("varchar");
        listed("old_cd", 302L, ColumnVisibility.EXCLUDED);
        listed("bad_cd", 303L, ColumnVisibility.INCLUDED);

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "description", "새 설명"),
                entry("PrjInfo.same_cd", "displayType", "varchar"), entry("PrjInfo.old_cd", "description", "설명"),
                entry("PrjInfo.nope", "description", "설명"), entry("PrjInfo.bad_cd", "additivity", "SUMMABLE"),
                entry("PrjInfo.reg_dt", "description", "다시")));

        assertThat(res.at("/data/changed").asInt()).isEqualTo(1);
        assertThat(res.at("/data/unchanged").asInt()).isEqualTo(1);
        assertThat(res.at("/data/notWritten").asInt()).isEqualTo(4);
        assertThat(res.at("/data/items/0/outcome").asText()).isEqualTo("CHANGED");
        assertThat(res.at("/data/items/0/fields").get(0).asText()).isEqualTo("description");
        assertThat(item(res, "PrjInfo.c_same_cd").get("outcome").asText()).isEqualTo("ALREADY_SET");
        assertThat(item(res, "PrjInfo.c_old_cd").get("reason").asText()).contains("EXCLUDED");
        assertThat(item(res, "PrjInfo.nope").get("outcome").asText()).isEqualTo("NOT_FOUND");
        assertThat(item(res, "PrjInfo.c_bad_cd").get("reason").asText()).contains("Unknown additivity");
        assertThat(res.at("/data/items/5/reason").asText()).contains("more than once");
        // 설명의 before·after 는 싣지 않는다 — 컬럼마다 실으면 "전부" 요청의 응답이 설명의 두 배가 된다
        assertThat(res.toString()).doesNotContain("이전 설명").doesNotContain("새 설명");
        assertThat(capturedDto().getDescription()).isEqualTo("새 설명");
        verify(semanticLayerService, times(1)).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    public void testColumnsList_AnEntryThatKeepsTheDescriptionRewritesTheSavedOne() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(textStoreService.read(any(), eq(DESCRIPTION_KEY), eq("description"))).thenReturn("이전 설명");

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "notation", "####-##")));

        assertThat(res.at("/data/items/0/fields").toString()).isEqualTo("[\"notation\"]");
        SlColumnDto dto = capturedDto();
        assertThat(dto.getDescription()).isEqualTo("이전 설명");
        assertThat(dto.getNotation()).isEqualTo("####-##");
        assertThat(dto.getName()).isEqualTo("regDt");
    }

    @Test
    public void testColumnsList_CarriesCitationWarningsPerItemAndAffectedTestsOnce() throws Exception {
        EvalCaseImpactService impact = mock(EvalCaseImpactService.class);
        handler = new ColumnEditHandler(semanticLayerService, tableRepository, columnRepository, textStoreService,
                impact);
        givenColumn(ColumnVisibility.INCLUDED);
        listed("b_cd", 301L, ColumnVisibility.INCLUDED);
        when(semanticLayerService.checkDescriptionCitations(any(), eq("[[없는이름]] 기준"), eq(ELEMENT_ID)))
                .thenReturn(List.of(new DescriptionCitationChecker.Finding(FindingKind.BROKEN, "없는이름", List.of())));
        when(impact.ofColumns(eq(VERSION_ID), any(), any()))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("PrjInfo.regDt"), List.of(3, 7))));

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "description", "[[없는이름]] 기준"),
                entry("PrjInfo.b_cd", "description", "다른 설명")));

        assertThat(res.at("/data/items/0/descriptionWarnings/0").asText()).contains("없는이름");
        assertThat(res.at("/data/items/1").has("descriptionWarnings")).isFalse();
        assertThat(res.at("/data/affectedTests/evalCaseIds").toString()).isEqualTo("[3,7]");
        verify(impact, times(1)).ofColumns(eq(VERSION_ID), eq(List.of(ELEMENT_ID, 301L)), any());
        verify(impact, never()).ofColumn(any(), any(), any());
    }

    @Test
    public void testColumnsList_IsExclusiveWithTheSingleForm_AndHasACap() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        List<Map<String, Object>> one = List.of(entry("PrjInfo.reg_dt", "description", "설명"));
        for (Map<String, Object> extra : List.of(Map.<String, Object>of("columnName", "PrjInfo.reg_dt"),
                Map.<String, Object>of("newName", "x"), Map.<String, Object>of("maskLevel", "NONE"),
                Map.<String, Object>of("description", "설명"), Map.<String, Object>of("confirm", true))) {
            Map<String, Object> mixed = new HashMap<>(extra);
            mixed.put("columns", one);
            JsonNode res = JsonMappers.DEFAULT.readTree(whenSuccess("editColumn",
                    handler.execute(agentState, "editColumn", mixed)));
            assertThat(res.at("/error/code").asText()).as(extra.toString()).isEqualTo("INVALID_ARGUMENT");
        }
        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i <= ColumnEditHandler.MAX_COLUMNS; i++) {
            tooMany.add(entry("PrjInfo.c" + i, "description", "설명" + i));
        }

        JsonNode capped = callColumns(tooMany);
        JsonNode empty = callColumns(List.of());

        assertThat(capped.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(empty.at("/error/code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    public void testColumnsList_AFieldTheListDoesNotTakeFailsTheCall_NotSilentlyDropped() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);

        String result = whenSuccess("editColumn", handler.execute(agentState, "editColumn",
                new HashMap<>(Map.of("columns", List.of(entry("PrjInfo.reg_dt", "newName", "registeredAt"))))));

        assertThat(result).contains(ToolResponse.ARGS_PARSE_ERROR);
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    public void testColumnsList_WithNothingToWrite_SaysSoAndWritesNothing() throws Exception {
        SemanticColumn element = givenColumn(ColumnVisibility.INCLUDED);
        when(element.getDisplayType()).thenReturn("varchar");

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "displayType", "varchar"),
                new HashMap<>(Map.of("column", "PrjInfo.reg_dt"))));

        assertThat(res.at("/data/changed").asInt()).isZero();
        assertThat(res.at("/data/message").asText()).startsWith("No change applied");
        assertThat(res.at("/data/items/1/outcome").asText()).isEqualTo("REFUSED");
        assertThat(res.at("/data").has("affectedTests")).isFalse();
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    public void testColumnsList_ARefusalThatIsTheCallsNotTheItems_FailsTheWholeCall() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        when(semanticLayerService.updateColumn(anyLong(), anyLong(), any(SlColumnDto.class), eq(false)))
                .thenThrow(new BusinessException(HttpStatus.FORBIDDEN, "no Semantic Layer role"));

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "description", "설명")));

        assertThat(res.at("/error/code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    public void testColumnsList_AFailureOfOneItemIsThatItemsReason() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        listed("b_cd", 301L, ColumnVisibility.INCLUDED);
        when(semanticLayerService.updateColumn(anyLong(), eq(ELEMENT_ID), any(SlColumnDto.class), eq(false)))
                .thenThrow(new IllegalStateException("설명이 너무 깁니다"));

        JsonNode res = callColumns(List.of(entry("PrjInfo.reg_dt", "description", "설명"),
                entry("PrjInfo.b_cd", "description", "설명")));

        assertThat(res.at("/data/changed").asInt()).isEqualTo(1);
        assertThat(res.at("/data/items/0/outcome").asText()).isEqualTo("REFUSED");
        assertThat(res.at("/data/items/0/reason").asText()).contains("설명이 너무 깁니다");
        assertThat(res.at("/data/items/1/outcome").asText()).isEqualTo("CHANGED");
    }

    @Test
    public void testColumnsList_DescribingEveryColumn_TakesCallsByTheCap_NotOnePerColumn() throws Exception {
        givenColumn(ColumnVisibility.INCLUDED);
        int total = 450;
        List<Map<String, Object>> all = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            listed("col_" + i, 1000L + i, ColumnVisibility.INCLUDED);
            all.add(entry("PrjInfo.col_" + i, "description", "설명 " + i));
        }

        int calls = 0;
        int changed = 0;
        for (int from = 0; from < total; from += ColumnEditHandler.MAX_COLUMNS) {
            JsonNode res = callColumns(all.subList(from, Math.min(total, from + ColumnEditHandler.MAX_COLUMNS)));
            calls++;
            changed += res.at("/data/changed").asInt();
        }

        assertThat(calls).isEqualTo(3);
        assertThat(changed).isEqualTo(total);
        verify(semanticLayerService, times(total)).updateColumn(anyLong(), anyLong(), any(), eq(false));
    }
}
