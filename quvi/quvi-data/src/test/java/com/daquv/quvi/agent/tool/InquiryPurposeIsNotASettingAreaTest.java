package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the inquiry purpose settings are written on the Settings screen only: no setting area of the
 * deployment is named for them, so ReadResources does not list one and EditResources refuses the name as an unknown area,
 * even to a person who saves them on the screen.
 *
 * Rule: IP-A2
 */
class InquiryPurposeIsNotASettingAreaTest extends BaseIntegrationTest {

    private static final String AREA = "inquiryPurpose";

    @Autowired private List<SettingArea> deployed;

    private SettingAreas areas;
    private AgentState state;

    @BeforeEach
    void setUp() {
        areas = new SettingAreas(deployed);
        state = new AgentState();
        state.setUserId("ip_operator");
        state.setVersionId(1L);
        UserFixtures.setAuthentication(UserFixtures.createUser("ip_operator"), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void noDeployedAreaIsTheInquiryPurpose() {
        assertThat(deployed).isNotEmpty();
        assertThat(deployed).extracting(SettingArea::name).doesNotContain(AREA);
        assertThat(areas.names()).doesNotContain(AREA);
    }

    @Test
    void editSettingsRefusesItAsAnUnknownArea() throws Exception {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(1L);
        EditSettingAreasHandler cards = new EditSettingAreasHandler(settings, areas, List.of());
        Map<String, Object> args = new HashMap<>();
        args.put("area", AREA);
        args.put("op", "set");
        args.put("values", Map.of("enabled", true));

        JsonNode res = JsonMappers.DEFAULT.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", args)));

        assertThat(res.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(res.path("error").path("message").asText()).contains("No setting area `" + AREA + "`");
    }

    @Test
    void getSettingsRefusesItAsAnUnknownArea() throws Exception {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(1L);
        ReadSettingAreasHandler reads = new ReadSettingAreasHandler(settings, areas, List.of());

        JsonNode res = JsonMappers.DEFAULT.readTree(whenSuccess("ReadResources", reads.execute(state, "ReadResources",
                new HashMap<>(Map.of("area", AREA)))));

        assertThat(res.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(res.path("error").path("message").asText()).contains("No setting area `" + AREA + "`");
    }
}
