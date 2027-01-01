package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a table's Access Rules change only when a person presses the card, and the press runs the
 * Access Rule screen's own save. The agent's call writes nothing, whatever it passes, and its card shows each changed
 * rule with the new rules' shaping of the Gold SQLs that read the table; a list the save would refuse raises no card.
 *
 * Rule: MSF-C16
 */
class AccessRulesWaitForAPressTest {

    private static final Long BRANCH = 7L;
    private static final Long TABLE_ID = 3L;

    private final SemanticAccessRuleService accessRules = mock(SemanticAccessRuleService.class);
    private final SemanticLayerService semanticLayerService = mock(SemanticLayerService.class);
    private TableEditHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        SemanticTable table = SemanticTable.builder().versionId(BRANCH).name("orders").tableName("orders").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        SemanticTableRepository tables = mock(SemanticTableRepository.class);
        when(tables.findByVersionIdAndName(BRANCH, "orders")).thenReturn(Optional.of(table));
        when(accessRules.getConfig(BRANCH, TABLE_ID))
                .thenReturn(SlAccessRuleDto.builder().tableId(TABLE_ID).rules(List.of()).build());
        when(accessRules.preview(eq(BRANCH), eq(TABLE_ID), anyList(), isNull())).thenReturn(Map.of(
                "valid", true, "matchedCount", 1, "cases", List.of(Map.of(
                        "evalCaseId", 4, "originalSql", "SELECT amount FROM orders",
                        "shapedSql", "SELECT amount FROM (SELECT * FROM orders WHERE region = 'east') orders",
                        "applied", true, "rejected", false))));
        handler = new TableEditHandler(semanticLayerService, tables, null, accessRules);
        state = new AgentState();
        state.setUserId("editor-1");
        state.setVersionId(BRANCH);
    }

    @Test
    void theAgentsCallSavesNothingAndItsCardShowsTheRuleAndItsShaping() throws Exception {
        // agent 가 confirm 을 넘겨도 카드의 누름이 아니면 쓰지 않는다
        JsonNode data = call(Map.of("confirm", true)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("applied").asBoolean()).isFalse();
        JsonNode change = data.path("changes").get(0);
        assertThat(change.has("from")).isFalse();
        assertThat(change.path("to").asText()).isEqualTo("where mandatory: region = {{region}}");
        JsonNode row = data.path("previews").get(0).path("rows").get(0);
        assertThat(row.path("target").asText()).isEqualTo("Eval Case #4");
        assertThat(row.path("to").asText()).contains("WHERE region = 'east'");
        verify(accessRules, never()).saveConfig(any(), any(), any());
        verifyNoInteractions(semanticLayerService);
    }

    @Test
    void thePressSavesThroughTheAccessRuleScreensSave() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode response = call(Map.of("confirm", true));

        assertThat(response.path("success").asBoolean()).as(response.toString()).isTrue();
        ArgumentCaptor<SlAccessRuleDto> saved = ArgumentCaptor.forClass(SlAccessRuleDto.class);
        verify(accessRules).saveConfig(eq(BRANCH), eq(TABLE_ID), saved.capture());
        assertThat(saved.getValue().getRules()).singleElement()
                .satisfies(r -> assertThat(r.getExpression()).isEqualTo("region = {{region}}"));
    }

    @Test
    void aListTheSaveWouldRefuseRaisesNoCard() throws Exception {
        when(accessRules.saveRejection(eq(BRANCH), eq(TABLE_ID), any()))
                .thenReturn("Access Rule 의 행 제한에 이 Semantic Table 에 없는 컬럼이 있습니다: regoin");

        JsonNode response = call(Map.of());

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("regoin").doesNotContain("confirmRequired");
        verify(accessRules, never()).saveConfig(any(), any(), any());
    }

    private JsonNode call(Map<String, Object> extra) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("tableName", "orders");
        args.put("accessRules", List.of(Map.of("type", "where", "expression", "region = {{region}}")));
        args.putAll(extra);
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditTable", handler.execute(state, "EditTable", args)));
    }
}
