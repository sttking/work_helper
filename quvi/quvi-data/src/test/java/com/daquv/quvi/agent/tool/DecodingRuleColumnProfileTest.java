package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decoding.DecodingRuleCandidateColumnDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — collecting a Column Profile now from the agent (EditDecodingRules op collectColumnProfile) only
 * raises a card: the agent's call queries nothing
 * and a confirm it passes does not count as a press, a person who could not press Collect now on the screen gets no
 * card, and the press collects through the screen's controller under the rule's Operator when a rule names the
 * column, or as a draft under the person when none does. On protected main the collection card still goes up — a Column
 * Profile is no Version's row — while add, edit and delete, which write the Branch, are refused until a Branch is open.
 *
 * Rule: UX-I20, CP-C1, MSF-C16
 */
class DecodingRuleColumnProfileTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long VERSION = 7L;
    private static final DecodingRuleTargetDto STATUS = new DecodingRuleTargetDto(3L, null, "sales", "orders", "status");
    private static final DecodingRuleTargetDto REGION = new DecodingRuleTargetDto(3L, null, "sales", "orders", "region");

    private final ColumnProfileController profiles = mock(ColumnProfileController.class);
    private final DecodingRuleService rules = mock(DecodingRuleService.class);
    private DecodingRuleEditHandler edit;
    private ListDecodingRulesHandler list;
    private AgentState state;

    @BeforeEach
    void setUp() {
        edit = new DecodingRuleEditHandler(rules, profiles);
        list = new ListDecodingRulesHandler(rules, null, null, null, profiles);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(VERSION);
        when(rules.list(VERSION)).thenReturn(List.of(DecodingRuleDto.builder().id(21L).target(STATUS)
                .targetKey("3|sales|orders|status").semanticName("Orders.status").physicalName("sales.orders.status")
                .params(Map.of("operator", "user2")).build()));
        when(rules.candidateColumns(VERSION)).thenReturn(List.of(
                new DecodingRuleCandidateColumnDto(STATUS, "sales.orders.status", "Orders.status", null, null, null, null),
                new DecodingRuleCandidateColumnDto(REGION, "sales.orders.region", "Orders.region", null, null, null, null)));
        when(profiles.list(isNull(), eq(VERSION))).thenReturn(ok(List.of(ColumnProfileSummaryDto.builder()
                .ruleId(21L).target("sales.orders.status").profileId(5L).lastCollectionStatus("SUCCESS")
                .valueCount(4L).build())));
        when(profiles.draft(VERSION, null, 3L, null, "sales", "orders", "region"))
                .thenReturn(ok(ColumnProfileSummaryDto.builder().target("sales.orders.region").build()));
        signIn(QuviRole.SL_MAINTAINER);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void collectingRaisesACardUnderTheRulesOperatorAndQueriesNothing() throws Exception {
        JsonNode res = collect(Map.of("column", "Orders.status", "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("message").asText()).contains("user2");
        verify(profiles, never()).collect(anyLong());
        verify(profiles, never()).collectDraft(any(), any(), any());
    }

    @Test
    void someoneWhoCannotCollectOnTheScreenGetsNoCard() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        JsonNode res = collect(Map.of("column", "Orders.status"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void aColumnNoRuleOrSemanticColumnNamesGetsNoCard() throws Exception {
        JsonNode res = collect(Map.of("column", "Orders.unknown"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void aPressCollectsTheRulesProfileThroughTheScreensController() throws Exception {
        when(profiles.collect(21L)).thenReturn(ok(ColumnProfileSummaryDto.builder().ruleId(21L)
                .lastCollectionStatus("SUCCESS").build()));
        state.setConfirmCardApply(true);

        JsonNode res = collect(Map.of("column", "Orders.status", "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        verify(profiles).collect(21L);
    }

    @Test
    void aPressOnAColumnWithNoRuleCollectsADraftUnderThePerson() throws Exception {
        when(profiles.collectDraft(VERSION, null, REGION)).thenReturn(ok(ColumnProfileSummaryDto.builder()
                .lastCollectionStatus("SUCCESS").build()));
        state.setConfirmCardApply(true);

        collect(Map.of("column", "Orders.region", "confirm", true));

        verify(profiles).collectDraft(VERSION, null, REGION);
        verify(profiles, never()).collect(anyLong());
    }

    @Test
    void onProtectedMainTheCollectionCardGoesUpButRuleWritesWaitForABranch() throws Exception {
        state.setBranchOpener((name, description) -> 8L);

        JsonNode collected = collect(Map.of("column", "Orders.status"));
        JsonNode added = call("add", Map.of("column", "Orders.region", "strength", 3));
        JsonNode edited = call("edit", Map.of("column", "Orders.status", "strength", 3));
        JsonNode deleted = call("delete", Map.of("column", "Orders.status"));

        assertThat(collected.path("data").path("confirmRequired").asBoolean()).as(collected.toString()).isTrue();
        for (JsonNode refused : List.of(added, edited, deleted)) {
            assertThat(refused.path("error").path("code").asText()).as(refused.toString())
                    .isEqualTo("PRECONDITION_NOT_MET");
        }
        assertThat(state.getVersionId()).isEqualTo(VERSION);
        verify(rules, never()).create(any(), any(), anyLong());
        verify(rules, never()).update(any(), anyLong(), any());
        verify(rules, never()).delete(anyLong());
    }

    @Test
    void valuesOfAColumnNeverCollectedPointAtTheCollectCard() throws Exception {
        JsonNode res = values(Map.of("column", "Orders.region"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(res.path("error").path("message").asText()).contains("collectColumnProfile");
    }

    private JsonNode collect(Map<String, Object> args) throws Exception {
        return call("collectColumnProfile", args);
    }

    private JsonNode call(String op, Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", op);
        return MAPPER.readTree(whenSuccess("EditDecodingRules", edit.execute(state, "EditDecodingRules", withOp)));
    }

    private JsonNode values(Map<String, Object> args) throws Exception {
        Map<String, Object> withView = new HashMap<>(args);
        withView.put("view", "columnProfileValues");
        return MAPPER.readTree(whenSuccess("ListDecodingRules", list.execute(state, "ListDecodingRules", withView)));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static void signIn(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId("user1").build(),
                QuviRole.expand(Set.of(role)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
