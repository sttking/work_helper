package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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

import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.settings.SecretValues;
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
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — every console setting area changes only through a card a person presses, as its screen's role:
 * the agent's call writes nothing whatever confirm it passes; a secret never passes through the agent — a secret field
 * takes only a marker, a value shaped like a secret is refused in any other field, the value the person typed reaches
 * the save beside the call and never comes back in a result or a refusal, and the MCP surface cannot carry one; a
 * permission setting that is not yet an area never takes a card; and a switched-off feature's area is neither listed
 * nor taken.
 *
 * Rule: UX-C3, SEC-I8, UX-I20
 */
class SettingAreaCardTest {

    private static final String USER = "user1";
    private static final String TYPED = "s3cr3t-typed-by-the-person";

    private final SettingService settings = mock(SettingService.class);
    private final FakeArea area = new FakeArea(true);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        JsonNode data = edit(Map.of("area", "fakes", "op", "update", "id", "r1", "values", Map.of("name", "Night"),
                "confirm", true)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditResources");
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("Day");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("Night");
        assertThat(area.applied).isEmpty();
    }

    @Test
    void aSecretFieldTakesOnlyTheMarkerAndTheCardAsksThePersonForIt() throws Exception {
        JsonNode data = edit(Map.of("area", "fakes", "op", "update", "id", "r1",
                "values", Map.of("sourceKey", Map.of("secret", true)))).path("data");

        assertThat(data.path("secretFields").get(0).asText()).isEqualTo("sourceKey");
        assertThat(data.path("card").path("arguments").path("values").path("sourceKey").path("secret").asBoolean()).isTrue();
        assertThat(area.applied).isEmpty();
    }

    @Test
    void aValuePassedForASecretFieldIsRefusedAndNotUsed() throws Exception {
        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1", "values", Map.of("sourceKey", "abc")));

        assertThat(res.path("success").asBoolean()).isFalse();
        assertThat(res.path("error").path("message").asText()).contains("{\"secret\": true}").contains("exposed");
        assertThat(area.applied).isEmpty();
    }

    @Test
    void aValueShapedLikeASecretIsRefusedInAPlainField() throws Exception {
        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1",
                "values", Map.of("name", "ghp_" + "a".repeat(36))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("looks like a secret").contains("sourceKey");
    }

    @Test
    void aPressWithoutTheTypedSecretChangesNothing() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1",
                "values", Map.of("sourceKey", Map.of("secret", true)), "confirm", true));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(area.applied).isEmpty();
    }

    @Test
    void thePressCarriesTheTypedSecretToTheSaveAndNeverBack() throws Exception {
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("sourceKey", TYPED));

        String raw = handler().execute(state, ToolName.EDIT_RESOURCES.wire(), new HashMap<>(Map.of("area", "fakes",
                "op", "update", "id", "r1", "values", Map.of("sourceKey", Map.of("secret", true)), "confirm", true)));

        assertThat(area.applied).containsExactly("update r1 token=" + TYPED);
        assertThat(raw).doesNotContain(TYPED);
    }

    @Test
    void aRefusalThatEchoesTheTypedSecretComesBackMasked() throws Exception {
        area.refuseWithEcho = true;
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("sourceKey", TYPED));

        String raw = handler().execute(state, ToolName.EDIT_RESOURCES.wire(), new HashMap<>(Map.of("area", "fakes",
                "op", "update", "id", "r1", "values", Map.of("sourceKey", Map.of("secret", true)), "confirm", true)));

        assertThat(raw).doesNotContain(TYPED).contains("***sourceKey***");
    }

    @Test
    void theMcpSurfaceRaisesTheSecretCardForThePersonToType() throws Exception {
        state.setViaMcp(true);

        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1",
                "values", Map.of("sourceKey", Map.of("secret", true))));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("secretFields")).extracting(JsonNode::asText).containsExactly("sourceKey");
    }

    @Test
    void aPermissionSettingTakesNoCard() throws Exception {
        JsonNode res = edit(Map.of("area", "secondFactor", "op", "set", "values", Map.of("x", 1)));
        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_PERMITTED");
        assertThat(SettingAreas.PERMISSION_SETTINGS).containsKeys("secondFactor")
                .doesNotContainKeys("users", "roles", "attributeMapping", "signupCodes", "apiKeys", "pipelineTools");
    }

    @Test
    void aPersonWithoutTheScreensRoleGetsNoCard() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode res = edit(Map.of("area", "fakes", "op", "update", "id", "r1", "values", Map.of("name", "Night")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText()).contains("Fakes screen");
    }

    @Test
    void anAreaOfASwitchedOffFeatureIsNeitherListedNorTaken() throws Exception {
        FakeArea off = new FakeArea(false);
        ReadSettingAreasHandler get = new ReadSettingAreasHandler(settings, new SettingAreas(List.of(off)));
        when(settings.loadSettingForEditor(USER, 7L)).thenReturn(Setting.builder().build());

        JsonNode listed = JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), get.execute(state, ToolName.READ_RESOURCES.wire(), new HashMap<>())));
        JsonNode edited = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(settings, new SettingAreas(List.of(off)))
                .execute(state, ToolName.EDIT_RESOURCES.wire(), new HashMap<>(Map.of("area", "fakes", "op", "update",
                        "id", "r1", "values", Map.of("name", "Night")))));

        assertThat(listed.path("data").path("areas")).isEmpty();
        assertThat(edited.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void anAreaReadShowsItsFieldsAndNeverASecret() throws Exception {
        ReadSettingAreasHandler get = new ReadSettingAreasHandler(settings, new SettingAreas(List.of(area)));

        JsonNode body = JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), get.execute(state, ToolName.READ_RESOURCES.wire(),
                new HashMap<>(Map.of("area", "fakes"))))).path("data").path("body");

        assertThat(body.path("fields").findValuesAsText("name")).contains("name", "sourceKey");
        assertThat(body.path("value").toString()).doesNotContain(TYPED).contains("tokenSet");
    }

    @Test
    void theShapesOfSecretsAreRecognisedAndOrdinaryValuesAreNot() {
        assertThat(SecretValues.looksSecret("0123456789abcdef0123456789abcdef0123")).isTrue();
        assertThat(SecretValues.looksSecret("sk-proj-abcdefghijklmnop")).isTrue();
        assertThat(SecretValues.looksSecret("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N")).isTrue();
        assertThat(SecretValues.looksSecret("postgresql://app:pa55word@db.example:5432/app")).isTrue();
        assertThat(SecretValues.looksSecret("jdbc:sqlserver://db.example;user=app;password=pa55")).isTrue();
        assertThat(SecretValues.looksSecret("-----BEGIN PRIVATE KEY-----\nMIIE")).isTrue();
        assertThat(SecretValues.looksSecret("QkFTRTY0RU5DT0RFRFNFQ1JFVFZBTFVFMTIz")).isTrue();
        assertThat(SecretValues.looksSecret("Qwen3-235B-A22B-Instruct-2507")).isFalse();
        assertThat(SecretValues.looksSecret("https://llm.example/v1/chat/completions")).isFalse();
        assertThat(SecretValues.looksSecret("jdbc:postgresql://db.example:5432/app")).isFalse();
        assertThat(SecretValues.looksSecret("Any late orders since yesterday, by region?")).isFalse();
        assertThat(SecretValues.looksSecret("0 0 9 * * MON-FRI")).isFalse();
        assertThat(SecretValues.looksSecret("ops-team@example.com")).isFalse();
    }

    @Test
    void aResponseFieldPathOrAnApiPathIsNotTakenForAKey() {
        assertThat(SecretValues.looksSecret("ServiceResponse.messageHeader.returnReasonCode")).isFalse();
        assertThat(SecretValues.looksSecret("/1613000/BuildingRegisterService/getTitleInfo_V2")).isFalse();
        assertThat(SecretValues.looksSecret("API24_1/medicalRecordAndEquipment_1")).isFalse();
        assertThat(SecretValues.looksSecret("QkFTRTY0/U5DT0RFRFNF/UJFVFZBTFVFMTIzNDU2")).isTrue();
        assertThat(SecretValues.looksSecret("eyAiYWxnIjoiSFMyNTYifQ.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N")).isTrue();
    }

    @Test
    void aSecretWrittenWithSpacesIsStillRecognisedAndOrdinaryTextIsNot() {
        assertThat(SecretValues.looksSecret("Server=db.example;Database=app;User Id=app;Password=pa55")).isTrue();
        assertThat(SecretValues.looksSecret("Data Source=db.example; User ID=app; PWD = pa55")).isTrue();
        assertThat(SecretValues.looksSecret(
                "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N")).isTrue();
        assertThat(SecretValues.looksSecret("Authorization: Bearer 3f9aK2mZ7qLx0pR4tW8v")).isTrue();
        assertThat(SecretValues.looksSecret("the key is sk-proj-4fQ9aZ7mK2xL0pR8tW")).isTrue();
        assertThat(SecretValues.looksSecret("SELECT sk_customer_key, amount FROM t")).isFalse();
        assertThat(SecretValues.looksSecret("connect with postgresql://app:pa55word@db.example:5432/app")).isTrue();
        assertThat(SecretValues.looksSecret("SELECT id FROM sessions WHERE token = :token AND status = 'LATE';")).isFalse();
        assertThat(SecretValues.looksSecret("Release 0123456789abcdef0123456789abcdef01234567 is out tonight")).isFalse();
        assertThat(SecretValues.looksSecret("The gateway internal-api.production.company-name is back")).isFalse();
        assertThat(SecretValues.looksSecret("Bearer authentication-required on every call")).isFalse();
        assertThat(SecretValues.looksSecret("Sales & Marketing; token budget per team")).isFalse();
    }

    @Test
    void aSecretWrittenInJsonTextIsRecognisedLikeTheSameSecretOnItsOwn() {
        assertThat(SecretValues.looksSecret(
                "{\"token\":\"xoxb-1234567890-ABCdef123456\",\"text\":\"{{notification.text}}\"}")).isTrue();
        assertThat(SecretValues.looksSecret(
                "{\"token\": \"xoxb-1234567890-ABCdef123456\", \"text\": \"{{notification.text}}\"}")).isTrue();
        assertThat(SecretValues.looksSecret(
                "{ \"name\": \"X-Api-Key\", \"value\": \"sk-proj-AbC123dEf456GhI789\" }")).isTrue();
        assertThat(SecretValues.looksSecret("{\"headers\":{\"X-Api-Key\":\"sk-proj-AbC123dEf456GhI789\"}}")).isTrue();
        assertThat(SecretValues.looksSecret(
                "{\"text\": \"{{notification.text}}\", \"token\": \"{{notification.token}}\"}")).isFalse();
        assertThat(SecretValues.looksSecret(
                "{\"headers\":[{\"name\":\"Authorization\",\"value\":\"Bearer {token}\"}]}")).isFalse();
        assertThat(SecretValues.looksSecret("{\"sk_customer_key\": \"region\", \"channel\": \"#ops\"}")).isFalse();
    }

    private EditSettingAreasHandler handler() {
        return new EditSettingAreasHandler(settings, new SettingAreas(List.of(area)));
    }

    private JsonNode edit(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(handler().execute(state, ToolName.EDIT_RESOURCES.wire(),
                new HashMap<>(args)));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }

    // 행 하나(r1, 이름 Day)를 가진 영역 — 저장은 받은 것을 적어 둘 뿐이다.
    private static final class FakeArea implements SettingArea {

        private final boolean enabled;
        private final List<String> applied = new ArrayList<>();
        private boolean refuseWithEcho;

        FakeArea(boolean enabled) {
            this.enabled = enabled;
        }

        @Override public String name() { return "fakes"; }
        @Override public String summary() { return "Fake rows"; }
        @Override public String screen() { return "Fakes screen"; }
        @Override public boolean enabled() { return enabled; }
        @Override public Set<String> ops() { return Set.of(SettingEdit.UPDATE); }

        @Override
        public List<SettingField> fields() {
            return List.of(SettingField.of("name", "string"), SettingField.secret("sourceKey"));
        }

        @Override
        public Object read(SettingScope scope) {
            return List.of(Map.of("id", "r1", "name", "Day", "tokenSet", true));
        }

        @Override
        public SettingPlan plan(SettingScope scope, SettingEdit edit) {
            if (!"r1".equals(edit.id())) throw SettingRefusal.notFound("fake", edit.id());
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            if (edit.has("name")) changes.add(ConfirmRequiredData.Change.of("name", "Day", edit.text("name")));
            return SettingPlan.of("Day", changes).lead(Said.data("Changes Day."));
        }

        @Override
        public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
            if (refuseWithEcho) throw SettingRefusal.invalid("the service refused token " + secrets.get("sourceKey"));
            applied.add(edit.op() + " " + edit.id() + (secrets.containsKey("sourceKey") ? " token=" + secrets.get("sourceKey") : ""));
            return Map.of("id", "r1", "tokenSet", true);
        }
    }
}
