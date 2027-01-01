package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.VersionResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — ReadResources area license answers the status path's license values (the same view, the same JSON)
 * and the days left until the last day, every field without a value left out; it is read by a System Admin alone, and
 * EditResources refuses it as read only.
 *
 * Rule: DEP-C7
 */
class LicenseSettingAreaTest {

    private static final String USER = "admin";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static PublicKey key;
    private static String acme;

    private final SettingService settings = mock(SettingService.class);
    private AgentState state;

    @BeforeAll
    static void fixture() throws Exception {
        key = KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(
                Base64.getDecoder().decode(read("license/test-mldsa65.pub"))));
        acme = read("license/acme-2027-12-31.license");
    }

    @BeforeEach
    void setUp() {
        when(settings.universeIdOf(USER)).thenReturn(7L);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(70L);
        actAs(QuviRole.SYSTEM_ADMIN);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aLicenseInForce_isTheStatusPathsValues_withTheDaysLeft() throws Exception {
        JsonNode value = assertAnswersAsTheStatusPath(new DeploymentLicense(acme, () -> key, false, at(2027, 12, 1)));

        assertThat(value.path("status").asText()).isEqualTo("valid");
        assertThat(value.path("deployment").asText()).isEqualTo("Acme 본사 운영");
        assertThat(value.path("expires").asText()).isEqualTo("2027-12-31");
        assertThat(value.path("id").asText()).isEqualTo("3f0c2b9e-6d1a-4c55-9a43-0d2f7b1e8c11");
        assertThat(value.path("note").isTextual()).isTrue();
        assertThat(value.path("daysLeft").asLong()).isEqualTo(30L);

        JsonNode lastDay = assertAnswersAsTheStatusPath(new DeploymentLicense(acme, () -> key, false, at(2027, 12, 31)));
        assertThat(lastDay.path("daysLeft").asLong()).isZero();
    }

    @Test
    void withoutALicense_onlyTheStatusIsThere() throws Exception {
        JsonNode development = assertAnswersAsTheStatusPath(new DeploymentLicense(null, () -> key, true, at(2027, 12, 1)));
        assertThat(development.fieldNames()).toIterable().containsExactly("status");
        assertThat(development.path("status").asText()).isEqualTo("development");

        JsonNode invalid = assertAnswersAsTheStatusPath(new DeploymentLicense("QVL1.x.y", () -> key, true, at(2027, 12, 1)));
        assertThat(invalid.fieldNames()).toIterable().containsExactly("status");
        assertThat(invalid.path("status").asText()).isEqualTo("invalid");
    }

    @Test
    void pastItsLastDay_theDaysLeftGoBelowZero() throws Exception {
        JsonNode expired = assertAnswersAsTheStatusPath(new DeploymentLicense(acme, () -> key, false, at(2028, 1, 2)));
        assertThat(expired.path("status").asText()).isEqualTo("expired");
        assertThat(expired.path("daysLeft").asLong()).isEqualTo(-2L);
    }

    @Test
    void readBySystemAdminAlone() throws Exception {
        SettingAreas areas = areasOf(new DeploymentLicense(acme, () -> key, false, at(2027, 12, 1)));
        for (QuviRole other : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR,
                QuviRole.SL_EDITOR)) {
            actAs(other);
            JsonNode res = read(areas);
            assertThat(res.path("error").path("code").asText()).as(other.name()).isEqualTo("NOT_AUTHORIZED");
        }
    }

    @Test
    void theCardToolRefusesItAsReadOnly() throws Exception {
        SettingAreas areas = areasOf(new DeploymentLicense(acme, () -> key, false, at(2027, 12, 1)));

        JsonNode edit = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(settings, areas).execute(state,
                "EditResources", new HashMap<>(Map.of("area", LicenseSettingArea.NAME, "op", "update"))));

        assertThat(edit.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(edit.path("error").path("message").asText()).contains("read only");
    }

    private JsonNode assertAnswersAsTheStatusPath(DeploymentLicense license) throws Exception {
        JsonNode res = read(areasOf(license));
        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        JsonNode value = res.path("data").path("body").path("value");

        ObjectNode expected = JsonMappers.DEFAULT.valueToTree(VersionResponse.LicenseView.of(license));
        license.daysLeft().ifPresent(days -> expected.put("daysLeft", days));
        // 도구의 답은 JSON 글을 거쳐 온다 — 기대값도 글을 거쳐야 수의 node 형(long·int)이 같아진다.
        assertThat(value).isEqualTo(JsonMappers.DEFAULT.readTree(JsonMappers.DEFAULT.writeValueAsString(expected)));
        return value;
    }

    private static SettingAreas areasOf(DeploymentLicense license) {
        return new SettingAreas(List.of(new LicenseSettingArea(license)));
    }

    private JsonNode read(SettingAreas areas) throws Exception {
        return JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(settings, areas).execute(state, "ReadResources",
                new HashMap<>(Map.of("area", LicenseSettingArea.NAME))));
    }

    private static void actAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails principal = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
    }

    private static Clock at(int year, int month, int day) {
        return Clock.fixed(LocalDateTime.of(year, month, day, 9, 0).atZone(SEOUL).toInstant(), SEOUL);
    }

    private static String read(String path) throws IOException {
        try (InputStream in = LicenseSettingAreaTest.class.getClassLoader().getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
    }
}
