package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.agent.tool.settings.SettingPlan;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a settings screen's test button is EditResources op test and runs at once, with no card, as the
 * caller and only for the roles of that button, also in a turn no person watches, while a press of a card never runs
 * one: an unknown test is refused with the area's tests, a secret or a value shaped like one is refused before anything
 * runs, and ReadResources lists each area's tests and reads one row in
 * full by id.
 *
 * Rule: UX-C3
 */
class EditSettingAreasTestOpTest {

    private static final String USER = "user1";

    private final SettingService settings = mock(SettingService.class);
    private final FakeArea area = new FakeArea();
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(settings.loadSetting(USER, 7L)).thenAnswer(inv -> Setting.builder().tableTopK(50).build());
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anEvalRunsAtOnceAndReturnsTheAreasResult() throws Exception {
        JsonNode res = runTest(Map.of("area", "fakes", "test", "ping", "id", "r1",
                "values", Map.of("host", "db.example"), "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        JsonNode data = res.path("data");
        assertThat(data.has("confirmRequired")).isFalse();
        assertThat(data.path("area").asText()).isEqualTo("fakes");
        assertThat(data.path("test").asText()).isEqualTo("ping");
        assertThat(data.path("result").path("ok").asBoolean()).isFalse();
        assertThat(data.path("result").path("why").asText()).isEqualTo("connection refused");
        assertThat(area.ran).containsExactly("ping r1 {host=db.example} as " + USER);
    }

    @Test
    void anEvalRunsInATurnNoPersonWatchesWhileTheCardOpsThereAreRefused() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode tested = runTest(Map.of("area", "fakes", "test", "ping"));
        JsonNode changed = edit(Map.of("area", "fakes", "op", "update", "id", "r1", "values", Map.of("host", "x")));

        assertThat(tested.path("success").asBoolean()).isTrue();
        assertThat(area.ran).hasSize(1);
        assertThat(changed.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void aCardPressNeverRunsATest() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = runTest(Map.of("area", "fakes", "test", "ping", "confirm", true));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void aTestNameGoesWithOpTestOnly() throws Exception {
        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1", "test", "ping",
                "values", Map.of("host", "x")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void aRoleOutsideTheTestButtonsRolesIsRefused() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode res = runTest(Map.of("area", "fakes", "test", "ping"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText()).contains("UNIVERSE_ADMIN", "SYSTEM_ADMIN",
                "Fakes screen");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void anUnknownOrMissingTestIsRefusedWithTheAreasTests() throws Exception {
        JsonNode unknown = runTest(Map.of("area", "fakes", "test", "nope"));
        JsonNode missing = edit(Map.of("area", "fakes", "op", "test"));

        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknown.path("error").path("message").asText()).contains("nope", "ping");
        assertThat(missing.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(missing.path("error").path("message").asText()).contains("ping");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void aValueShapedLikeASecretIsRefusedBeforeAnythingRuns() throws Exception {
        JsonNode res = runTest(Map.of("area", "fakes", "test", "ping",
                "values", Map.of("url", "postgresql://app:pa55word@db.example:5432/app")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("looks like a secret", "url");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void aSecretMarkerIsRefusedSinceATestUsesTheStoredSecret() throws Exception {
        JsonNode res = runTest(Map.of("area", "fakes", "test", "ping", "id", "r1",
                "values", Map.of("host", Map.of("secret", true))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("takes no secret");
        assertThat(area.ran).isEmpty();
    }

    @Test
    void getSettingsListsTestsAndReadsOneRowInFullById() throws Exception {
        ReadSettingAreasHandler get = new ReadSettingAreasHandler(settings, new SettingAreas(List.of(area)), List.of(), null);
        when(settings.loadSettingForEditor(USER, 7L)).thenReturn(Setting.builder().build());

        JsonNode listed = read(get, Map.of()).path("data");
        JsonNode body = read(get, Map.of("area", "fakes")).path("data").path("body");
        JsonNode detail = read(get, Map.of("area", "fakes", "id", "r1")).path("data").path("body");
        JsonNode unknown = read(get, Map.of("area", "fakes", "id", "r9"));

        assertThat(listed.path("areas").get(0).path("tests").path("ping").asText()).isEqualTo("Checks the fake host");
        assertThat(body.path("tests").has("ping")).isTrue();
        assertThat(body.path("ops")).extracting(JsonNode::asText).contains(SettingEdit.TEST);
        assertThat(detail.path("id").asText()).isEqualTo("r1");
        assertThat(detail.path("detail").path("history").get(0).asText()).isEqualTo("rev 1");
        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknown.path("error").path("message").asText()).contains("r9");
    }

    private JsonNode runTest(Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", SettingEdit.TEST);
        return edit(withOp);
    }

    private JsonNode edit(Map<String, Object> args) throws Exception {
        EditSettingAreasHandler handler = new EditSettingAreasHandler(settings, new SettingAreas(List.of(area)), List.of(), null);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_RESOURCES.wire(), handler.execute(state, ToolName.EDIT_RESOURCES.wire(), new HashMap<>(args))));
    }

    private JsonNode read(ReadSettingAreasHandler get, Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), get.execute(state, ToolName.READ_RESOURCES.wire(), new HashMap<>(args))));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }

    // 행 하나(r1)와 시험 하나(ping)를 가진 영역 — 시험은 부른 것을 적어 두고 실패를 결과로 돌려준다.
    private static final class FakeArea implements SettingArea {

        private final List<String> ran = new ArrayList<>();

        @Override public String name() { return "fakes"; }
        @Override public String summary() { return "Fake rows"; }
        @Override public String screen() { return "Fakes screen"; }
        @Override public Set<String> ops() { return Set.of(SettingEdit.UPDATE); }
        @Override public List<SettingField> fields() { return List.of(SettingField.of("host", "string")); }
        @Override public Map<String, String> tests() { return Map.of("ping", "Checks the fake host"); }

        @Override
        public Object read(SettingScope scope) {
            return List.of(Map.of("id", "r1", "host", "db.example"));
        }

        @Override
        public Object detail(SettingScope scope, String id) {
            if (!"r1".equals(id)) throw SettingRefusal.notFound("fake", id);
            return Map.of("id", "r1", "history", List.of("rev 1"));
        }

        @Override
        public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
            ran.add(test + " " + id + " " + values + " as " + scope.userId());
            return Map.of("ok", false, "why", "connection refused");
        }

        @Override
        public SettingPlan plan(SettingScope scope, SettingEdit edit) {
            throw SettingRefusal.invalid("not here");
        }

        @Override
        public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
            throw SettingRefusal.invalid("not here");
        }
    }
}
