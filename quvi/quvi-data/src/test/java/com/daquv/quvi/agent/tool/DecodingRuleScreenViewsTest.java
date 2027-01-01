package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.controller.DecodingRuleController;
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValueDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValuePageDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Agent screen reads its Decoding Rule panel and Column Profiles through the agent's own read
 * tool: each ListDecodingRules screen view answers, as its body, the JSON the panel's own request answers on the
 * conversation's Version (the same controller call with the panel's defaults), an Auditor reads the rules and the
 * profiles but not a profile's values or an unsaved rule's column, and a missing or malformed argument, or one the
 * view does not take, is refused before the request.
 *
 * Rule: DR-C2
 */
class DecodingRuleScreenViewsTest {

    private static final long VERSION = 70L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 17, 9, 0);
    private static final DecodingRuleTargetDto TARGET = new DecodingRuleTargetDto(5L, null, "sales", "orders", "region");

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final DecodingRuleController rules = mock(DecodingRuleController.class);
    private final ColumnProfileController profiles = mock(ColumnProfileController.class);
    private final ListDecodingRulesHandler handler = new ListDecodingRulesHandler(mock(DecodingRuleService.class),
            null, null, null, profiles, rules);
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("user1");
        state.setVersionId(VERSION);
        signIn(QuviRole.SL_EDITOR);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static ColumnProfileSummaryDto profile() {
        return ColumnProfileSummaryDto.builder().ruleId(3L).target("sales.orders.region").semanticName("Region")
                .resolved(true).profileId(8L).rowCount(1000L).nullCount(2L).distinctCount(4L).valuesComplete(true)
                .valueCount(4L).lastCollectedAt(AT).lastCollectionStatus("SUCCESS").build();
    }

    @Test
    void valuesAndAnUnsavedRulesColumn_areTheScreensReads_withItsDefaults() throws Exception {
        ColumnProfileValuePageDto values = ColumnProfileValuePageDto.builder()
                .items(List.of(ColumnProfileValueDto.builder().itemValue("East").frequency(600L).build()))
                .total(1).page(0).size(100).build();
        when(profiles.values(8L, null, 0, 100)).thenReturn(ok(values));
        when(profiles.draft(VERSION, null, 5L, null, "sales", "orders", "region")).thenReturn(ok(profile()));
        Map<String, Object> target = new HashMap<>();
        target.put("universeSourceId", 5);
        target.put("dbName", "");
        target.put("schemaName", "sales");
        target.put("tableName", "orders");
        target.put("columnName", "region");

        assertThat(body("profileValuePage", Map.of("profileId", 8, "query", " "))).isEqualTo(screen(values));
        assertThat(body("draftProfile", Map.of("target", target))).isEqualTo(screen(profile()));
    }

    @Test
    void anAuditor_doesNotReadValuesOrAnUnsavedRulesColumn() throws Exception {
        signIn(QuviRole.AUDITOR);

        assertThat(code("profileValuePage", Map.of("profileId", 8))).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(code("draftProfile", Map.of("target", Map.of("universeSourceId", 5, "tableName", "orders",
                "columnName", "region")))).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(profiles);
    }

    @Test
    void aMissingOrMalformedArgument_orOneTheViewDoesNotTake_isRefusedBeforeTheRequest() throws Exception {
        assertThat(code("profileValuePage", Map.of())).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(code("profileValuePage", Map.of("profileId", 8, "limit", "all")))
                .isEqualTo(ToolResponse.ARGS_PARSE_ERROR);
        assertThat(code("draftProfile", Map.of("target", Map.of("universeSourceId", 5, "tableName", "orders"))))
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(code("draftProfile", Map.of("ruleId", "x", "target", Map.of("universeSourceId", 5,
                "tableName", "orders", "columnName", "region")))).isEqualTo(ToolResponse.ARGS_PARSE_ERROR);
        assertThat(code("ruleRows", Map.of("column", "Orders.region"))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(code("rules", Map.of("profileId", 8))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verifyNoInteractions(rules, profiles);
    }

    private JsonNode screen(Object data) throws Exception {
        return spring.readTree(spring.writeValueAsString(data));
    }

    private String code(String view, Map<String, Object> args) throws Exception {
        return read(view, args).path("error").path("code").asText();
    }

    private JsonNode body(String view, Map<String, Object> args) throws Exception {
        JsonNode out = read(view, args);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        assertThat(out.path("data").path("view").asText()).isEqualTo(view);
        return out.path("data").path("body");
    }

    private JsonNode read(String view, Map<String, Object> args) throws Exception {
        Map<String, Object> call = new HashMap<>(args);
        call.put("view", view);
        String tool = ToolName.LIST_DECODING_RULES.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(tool, handler.execute(state, tool, call)));
    }
}
