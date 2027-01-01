package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a confirmed Access Rules save on a semantic table and a confirmed Masking save on a semantic
 * column carry the Eval Cases that step on that table or column, like every other saved table and column edit; the
 * field is left out only when computing them fails.
 *
 * Rule: SL-C18
 */
class AccessRulesAndMaskingSavesCarryTouchedEvalCasesTest {

    private static final Long BRANCH = 7L;
    private static final Long TABLE_ID = 3L;
    private static final Long COLUMN_ID = 11L;

    private final SemanticAccessRuleService accessRules = mock(SemanticAccessRuleService.class);
    private final SemanticLayerService semanticLayerService = mock(SemanticLayerService.class);
    private final EvalCaseImpactService impact = mock(EvalCaseImpactService.class);
    private TableEditHandler tableHandler;
    private ColumnEditHandler columnHandler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        SemanticTable table = SemanticTable.builder().versionId(BRANCH).name("orders").tableName("orders").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        SemanticColumn column = SemanticColumn.builder().versionId(BRANCH).tableId(TABLE_ID).name("region")
                .column("region").visibility(ColumnVisibility.INCLUDED).build();
        ReflectionTestUtils.setField(column, "columnId", COLUMN_ID);
        SemanticTableRepository tables = mock(SemanticTableRepository.class);
        SemanticColumnRepository columns = mock(SemanticColumnRepository.class);
        when(tables.findByVersionIdAndName(BRANCH, "orders")).thenReturn(Optional.of(table));
        when(columns.findByVersionIdAndTableIdAndColumnIgnoreCase(BRANCH, TABLE_ID, "region"))
                .thenReturn(Optional.of(column));
        when(accessRules.getConfig(BRANCH, TABLE_ID))
                .thenReturn(SlAccessRuleDto.builder().tableId(TABLE_ID).rules(List.of()).build());

        tableHandler = new TableEditHandler(semanticLayerService, tables, impact, accessRules);
        columnHandler = new ColumnEditHandler(semanticLayerService, tables, columns, mock(TextStoreService.class),
                impact, null, null);
        state = new AgentState();
        state.setUserId("editor-1");
        state.setVersionId(BRANCH);
        state.setConfirmCardApply(true);
    }

    @Test
    void aSavedAccessRulesEditCarriesTheEvalCasesThatStepOnTheTable() throws Exception {
        when(impact.ofTable(BRANCH, TABLE_ID, "editor-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("orders"), List.of(4, 9))));

        JsonNode data = editAccessRules().path("data");

        assertThat(data.path("affectedTests").path("evalCaseIds").toString()).isEqualTo("[4,9]");
        assertThat(data.path("affectedTests").path("matchedOn").toString()).contains("orders");
    }

    @Test
    void aSavedMaskingEditCarriesTheEvalCasesThatStepOnTheColumn() throws Exception {
        when(impact.ofColumn(BRANCH, COLUMN_ID, "editor-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("orders.region"), List.of(2))));

        JsonNode data = editMasking().path("data");

        assertThat(data.path("affectedTests").path("evalCaseIds").toString()).isEqualTo("[2]");
    }

    @Test
    void touchingNoEvalCaseIsAnEmptyListNotAMissingField() throws Exception {
        when(impact.ofTable(BRANCH, TABLE_ID, "editor-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("orders"), List.of())));

        JsonNode data = editAccessRules().path("data");

        assertThat(data.has("affectedTests")).isTrue();
        assertThat(data.path("affectedTests").path("evalCaseIds").size()).isZero();
    }

    @Test
    void whenComputingFailsTheSaveStillAnswersWithoutTheField() throws Exception {
        when(impact.ofColumn(BRANCH, COLUMN_ID, "editor-1")).thenThrow(new IllegalStateException("boom"));

        JsonNode response = editMasking();

        assertThat(response.path("success").asBoolean()).as(response.toString()).isTrue();
        assertThat(response.path("data").has("affectedTests")).isFalse();
    }

    private JsonNode editAccessRules() throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("tableName", "orders");
        args.put("accessRules", List.of(Map.of("type", "where", "expression", "region = {{region}}")));
        args.put("confirm", true);
        JsonNode response = JsonMappers.DEFAULT.readTree(whenSuccess("EditTable", tableHandler.execute(state, "EditTable", args)));
        assertThat(response.path("success").asBoolean()).as(response.toString()).isTrue();
        return response;
    }

    private JsonNode editMasking() throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("columnName", "orders.region");
        args.put("maskLevel", "HIDE_ON_SCREENS");
        args.put("maskFormat", "LAST4");
        args.put("confirm", true);
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditColumn", columnHandler.execute(state, "EditColumn", args)));
    }
}
