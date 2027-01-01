package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.mcpevent.McpEventConditionService;
import com.daquv.quvi.service.mcpevent.McpEventRecipientSubscriptions;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the agent changes MCP Event conditions and recipient subscriptions only through a card a Universe
 * Admin presses, on the screen's own request and approval path: the agent's call writes nothing, a condition started
 * from a Saved SQL carries a copy of its text, a pending request is never approved by its requester, only an approved
 * condition turns on, a recipient subscription's subscriber is the person who pressed and its card says the rows go out
 * unfiltered by the Access Rules of whoever receives them, a preview or a test run of a condition writes nothing and
 * runs the screen's own check as the caller (a run shows the row count and columns, a failure is a result), and with
 * the feature off neither area exists.
 *
 * Rule: MEV-C2, MEV-I4
 */
class McpEventSettingAreaTest {

    private static final String REQUESTER = "user1";
    private static final String OTHER = "user2";

    private final SettingService settings = mock(SettingService.class);
    private final McpEventConditionService conditions = mock(McpEventConditionService.class);
    private final McpEventRecipientSubscriptions recipients = mock(McpEventRecipientSubscriptions.class);
    private final SavedSqlService savedSql = mock(SavedSqlService.class);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(REQUESTER);
        state.setVersionId(7L);
        when(settings.universeIdOf(anyString())).thenReturn(1L);
        when(conditions.list(anyString())).thenAnswer(inv -> view());
        when(conditions.preview(any())).thenAnswer(inv -> JsonMappers.DEFAULT.createObjectNode());
        when(conditions.subscriptions(anyString())).thenAnswer(inv -> JsonMappers.DEFAULT.createArrayNode());
        when(conditions.requestRegister(any(), anyString())).thenAnswer(inv -> JsonMappers.DEFAULT.createObjectNode()
                .put("id", "new"));
        when(conditions.approve(anyString(), anyInt(), anyString()))
                .thenAnswer(inv -> JsonMappers.DEFAULT.createObjectNode().put("id", "c2"));
        when(savedSql.list(anyString())).thenReturn(List.of(new SavedSqlResponse(5L, "Late orders",
                "SELECT id FROM orders WHERE late = 1", 12L, true, false, "user3", null, null)));
        ArrayNode recipientRows = JsonMappers.DEFAULT.createArrayNode();
        recipientRows.addObject().put("name", "ops-team").put("channel", "mail");
        when(recipients.recipients(anyString())).thenReturn(recipientRows);
        when(recipients.subscribe(anyString(), anyString(), any(), anyString())).thenReturn("s1");
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesARequestCardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);

        JsonNode data = edit("eventConditions", "add", null, Map.of("name", "orders.new",
                "description", "New orders", "sql", "SELECT id FROM orders"), true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditQuFeed");
        assertThat(data.toString()).contains("registration request");
        verify(conditions, never()).requestRegister(any(), anyString());
    }

    @Test
    void aConditionStartedFromASavedSqlCarriesACopyOfItsTextSourceAndTitle() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("eventConditions", "add", null, Map.of("name", "orders.late2", "fromSavedSql", 5), true);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        ArgumentCaptor<McpEventConditionRequest> sent = ArgumentCaptor.forClass(McpEventConditionRequest.class);
        verify(conditions).requestRegister(sent.capture(), eq(REQUESTER));
        assertThat(sent.getValue().sql()).isEqualTo("SELECT id FROM orders WHERE late = 1");
        assertThat(sent.getValue().description()).isEqualTo("Late orders");
        assertThat(sent.getValue().universeSourceId()).isEqualTo(12L);
        assertThat(sent.getValue().everyMinutes()).isEqualTo(10);
    }

    @Test
    void theRequesterCannotApproveTheirOwnRequestButAnotherAdminCan() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);
        state.setConfirmCardApply(true);

        JsonNode own = edit("eventConditions", "approve", "c2", Map.of("revision", 1), true);

        assertThat(own.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(conditions, never()).approve(anyString(), anyInt(), anyString());

        authenticateAs(QuviRole.UNIVERSE_ADMIN, OTHER);
        state.setUserId(OTHER);
        JsonNode other = edit("eventConditions", "approve", "c2", Map.of("revision", 1), true);

        assertThat(other.path("success").asBoolean()).as(other.toString()).isTrue();
        verify(conditions).approve("c2", 1, OTHER);
    }

    @Test
    void onlyAnApprovedConditionTurnsOn() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, OTHER);
        state.setUserId(OTHER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("eventConditions", "enable", "c2", Map.of(), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("after its registration is approved");
        verify(conditions, never()).setEnabled(anyString(), anyBoolean(), anyString());
    }

    @Test
    void anEditCannotSwitchTheConditionOnOutsideItsOwnOp() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("eventConditions", "update", "c1", Map.of("enabled", false), true);

        assertThat(res.path("error").path("message").asText()).contains("op enable or disable");
        verify(conditions, never()).requestUpdate(anyString(), any(), anyString());
    }

    @Test
    void aRecipientSubscriptionIsMadeByThePersonWhoPresses() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, OTHER);
        Map<String, Object> values = Map.of("conditionId", "c1", "arguments", Map.of("days", 5),
                "recipient", "ops-team");

        JsonNode card = edit("eventSubscriptions", "add", null, values, true).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        // 받는 사람이 볼 수 없는 행이 나갈 수 있다는 것은 누르기 전에 읽혀야 한다.
        assertThat(card.toString()).contains("Access Rule");
        verify(recipients, never()).subscribe(anyString(), anyString(), any(), anyString());

        state.setUserId(OTHER);
        state.setConfirmCardApply(true);
        JsonNode res = edit("eventSubscriptions", "add", null, values, true);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        ArgumentCaptor<JsonNode> args = ArgumentCaptor.forClass(JsonNode.class);
        verify(recipients).subscribe(eq(OTHER), eq("c1"), args.capture(), eq("ops-team"));
        assertThat(args.getValue().path("days").asInt()).isEqualTo(5);
    }

    @Test
    void aSubscriptionGoesOnlyToARecipientOfTheUniverse() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("eventSubscriptions", "add", null, Map.of("conditionId", "c1",
                "recipient", "https://hooks.example/x"), true);

        assertThat(res.path("error").path("message").asText()).contains("not a Notification recipient", "ops-team");
        verify(recipients, never()).subscribe(anyString(), anyString(), any(), anyString());
    }

    @Test
    void theScreensRoleIsRequiredToReadAndToChange() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR, REQUESTER);
        state.setConfirmCardApply(true);

        assertThat(get("eventConditions").path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        JsonNode res = edit("eventSubscriptions", "delete", "s1", Map.of(), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(conditions, never()).cut(anyString(), anyString());
    }

    @Test
    void anAdminReadsTheConditionsWithTheSavedSqlTheyCanCopy() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, REQUESTER);

        JsonNode value = get("eventConditions").path("data").path("body").path("value");

        assertThat(value.path("conditions").size()).isEqualTo(2);
        assertThat(value.path("savedSql").get(0).path("id").asLong()).isEqualTo(5L);
        assertThat(value.path("sources").get(1).path("universeSourceId").asLong()).isEqualTo(12L);
    }

    @Test
    void withTheFeatureOffNeitherAreaExists() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN, REQUESTER);
        state.setConfirmCardApply(true);

        JsonNode res = edit(areas(false), "eventSubscriptions", "delete", "s1", Map.of(), true);

        assertThat(res.path("error").path("message").asText()).contains("No setting area `eventSubscriptions`");
        assertThat(get(areas(false), "eventConditions").path("error").path("code").asText())
                .isEqualTo("INVALID_ARGUMENT");
        verify(conditions, never()).cut(anyString(), anyString());
    }

    @Test
    void anEvalRunTriesTheGivenFieldsOverTheStoredConditionAsTheCallerAndWritesNothing() {
        ObjectNode ran = JsonMappers.DEFAULT.createObjectNode().put("rowCount", 2).put("truncated", false)
                .put("elapsedMs", 14);
        ran.putArray("columns").add("id");
        when(conditions.test(any(), eq(REQUESTER))).thenReturn(ran);

        JsonNode out = (JsonNode) area().test(scope(), "query", "c1",
                Map.of("universeSourceId", 12));

        ArgumentCaptor<McpEventConditionRequest> sent = ArgumentCaptor.forClass(McpEventConditionRequest.class);
        verify(conditions).test(sent.capture(), eq(REQUESTER));
        assertThat(sent.getValue().sql()).isEqualTo("SELECT id FROM orders WHERE late > :days");
        assertThat(sent.getValue().universeSourceId()).isEqualTo(12L);
        // the screen's Test always runs with empty arguments, so slots take their defaultValue
        assertThat(sent.getValue().arguments()).isEmpty();
        assertThat(out.path("ran").asBoolean()).isTrue();
        assertThat(out.path("rowCount").asInt()).isEqualTo(2);
        assertThat(out.path("columns").get(0).asText()).isEqualTo("id");
        verify(conditions, never()).requestUpdate(anyString(), any(), anyString());
    }

    @Test
    void aRunThatFailsIsAResultAndAMissingKeyColumnIsWarnedAsOnTheScreen() {
        when(conditions.test(any(), eq(REQUESTER))).thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT,
                "relation orders does not exist"));

        JsonNode failed = (JsonNode) area().test(scope(), "query", "c1", Map.of());

        assertThat(failed.path("ran").asBoolean()).isFalse();
        assertThat(failed.path("failure").asText()).contains("relation orders does not exist");

        ObjectNode ran = JsonMappers.DEFAULT.createObjectNode().put("rowCount", 1);
        ran.putArray("columns").add("id");
        when(conditions.test(any(), eq(REQUESTER))).thenReturn(ran);
        JsonNode warned = (JsonNode) area().test(scope(), "query", "c1",
                Map.of("notifyOn", "NEW_ROWS", "keyColumn", "order_id"));

        assertThat(warned.path("warning").asText()).contains("order_id");
    }

    @Test
    void aPreviewOfANewConditionStartsFromTheScreensFormAndRunsNothing() {
        ObjectNode preview = JsonMappers.DEFAULT.createObjectNode().put("problem", "name is taken");
        when(conditions.preview(any())).thenReturn(preview);

        JsonNode out = (JsonNode) area().test(scope(), "preview", null, Map.of("name", "orders.new",
                "description", "New orders", "sql", "SELECT id FROM orders"));

        ArgumentCaptor<McpEventConditionRequest> sent = ArgumentCaptor.forClass(McpEventConditionRequest.class);
        verify(conditions).preview(sent.capture());
        assertThat(sent.getValue().universeSourceId()).isEqualTo(11L);
        assertThat(sent.getValue().everyMinutes()).isEqualTo(10);
        assertThat(out.path("problem").asText()).isEqualTo("name is taken");
        verify(conditions, never()).test(any(), anyString());
    }

    @Test
    void aTestTakesOnlyTheDefinitionFields() {
        assertThatThrownBy(() -> area().test(scope(), "preview", "c1", Map.of("arguments", Map.of())))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area().test(scope(), "query", "c1", Map.of("memo", "x")))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area().test(scope(), "query", "c1", Map.of("arguments", Map.of("days", 5))))
                .isInstanceOf(SettingRefusal.class);
        verify(conditions, never()).test(any(), anyString());
    }

    private McpEventConditionSettingArea area() {
        return new McpEventConditionSettingArea(conditions, savedSql, true);
    }

    private static SettingScope scope() {
        return new SettingScope(REQUESTER, 1L, 7L);
    }

    private static ObjectNode view() {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("approvalRequired", true);
        ArrayNode rows = out.putArray("conditions");
        ObjectNode live = rows.addObject();
        live.put("id", "c1").put("name", "orders.late").put("description", "Late orders")
                .put("sql", "SELECT id FROM orders WHERE late > :days").put("universeSourceId", 11)
                .put("everyMinutes", 10).put("notifyOn", "BECOMES_MET").put("payload", "COUNT")
                .put("enabled", true).put("state", "ACTIVE").put("subscriptions", 0);
        live.putArray("parameters").addObject().put("name", "days").put("type", "NUMBER").put("defaultValue", "3");
        ObjectNode waiting = rows.addObject();
        waiting.put("id", "c2").put("name", "stock.low").put("description", "Low stock")
                .put("sql", "SELECT id FROM stock WHERE qty < 5").put("universeSourceId", 11).put("everyMinutes", 10)
                .put("notifyOn", "BECOMES_MET").put("payload", "COUNT").put("enabled", false)
                .put("state", "PENDING_REGISTRATION").put("subscriptions", 0);
        waiting.putArray("parameters");
        ObjectNode pending = waiting.putObject("pending");
        pending.put("revision", 1).put("kind", "REGISTER").put("requestedBy", REQUESTER);
        pending.set("definition", waiting.deepCopy().without(List.of("pending", "state", "subscriptions")));
        ArrayNode sources = out.putArray("sources");
        sources.addObject().put("universeSourceId", 11).put("label", "Main").put("active", true);
        sources.addObject().put("universeSourceId", 12).put("label", "Archive").put("active", true);
        out.put("defaultSourceId", 11);
        return out;
    }

    private SettingAreas areas(boolean on) {
        return new SettingAreas(List.of(new McpEventConditionSettingArea(conditions, savedSql, on),
                new McpEventSubscriptionSettingArea(conditions, recipients, on)));
    }

    private JsonNode get(String area) throws Exception {
        return get(areas(true), area);
    }

    private JsonNode get(SettingAreas areas, String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.QU_FEED,
                settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_QU_FEED.wire(), handler.execute(state, ToolName.READ_QU_FEED.wire(), Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values, boolean confirm)
            throws Exception {
        return edit(areas(true), area, op, id, values, confirm);
    }

    private JsonNode edit(SettingAreas areas, String area, String op, String id, Map<String, Object> values,
                          boolean confirm) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) args.put("id", id);
        args.put("values", values);
        args.put("confirm", confirm);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.QU_FEED, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_QU_FEED.wire(), handler.execute(state, ToolName.EDIT_QU_FEED.wire(), args)));
    }

    private static void authenticateAs(QuviRole role, String userId) {
        User user = User.builder().userId(userId).userPwd("x").userNm(userId).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
