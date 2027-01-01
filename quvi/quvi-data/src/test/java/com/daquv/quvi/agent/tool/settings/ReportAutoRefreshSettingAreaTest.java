package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.daquv.quvi.dto.report.ReportAutoRefreshEntry;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.report.ReportAutoRefreshSettingsService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent stops another owner's report auto-refresh only as a card a Universe Admin or System
 * Admin presses, through the Settings screen's own stop, and only for a report the operator list shows as on; stopping
 * keeps the schedule; the list and the stop are not reached by any other role or in a deployment without the browser
 * channel.
 *
 * Rule: TUI-I6-S
 */
class ReportAutoRefreshSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final ReportAutoRefreshSettingsService service = mock(ReportAutoRefreshSettingsService.class);
    private SettingAreas areas = new SettingAreas(List.of(new ReportAutoRefreshSettingArea(service, true)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(service.listEnabled(USER)).thenReturn(List.of(
                new ReportAutoRefreshEntry("user2", "Owner A", view(7L, "Daily sales", true, null)),
                new ReportAutoRefreshEntry("user3", "Owner B", view(8L, "Stock", true, "suspended after failures"))));
        when(service.stop(7L, USER, true)).thenReturn(view(7L, "Daily sales", false, null));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardThatKeepsTheScheduleAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit("7", Map.of()).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("on (every 10 minutes)");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("off");
        assertThat(data.toString()).contains("kept");
        verify(service, never()).stop(anyLong(), anyString(), anyBoolean());
    }

    @Test
    void thePressStopsThroughTheScreensStopAsAnOperator() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("7", Map.of());

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        assertThat(res.path("data").path("result").path("autoRefresh").asText()).isEqualTo("off");
        assertThat(res.path("data").path("result").path("schedule").asText()).isEqualTo("every 10 minutes");
    }

    @Test
    void theOperatorListShowsEveryOwnersReportWithItsStatus() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode rows = get().path("data").path("body").path("value").path("reports");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).path("id").asText()).isEqualTo("7");
        assertThat(rows.get(0).path("owner").asText()).isEqualTo("Owner A");
        assertThat(rows.get(0).path("status").asText()).isEqualTo("running");
        assertThat(rows.get(1).path("status").asText()).isEqualTo("suspended");
    }

    @Test
    void aReportNotOnTheListOrAScheduleChangeIsNotTaken() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode unknown = edit("99", Map.of());
        JsonNode schedule = edit("7", Map.of("intervalMinutes", 5));

        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(schedule.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).stop(anyLong(), anyString(), anyBoolean());
    }

    @Test
    void noOtherRoleReadsOrStopsItAndNoBrowserChannelMeansNoArea() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode stop = edit("7", Map.of());
        JsonNode read = get();
        areas = new SettingAreas(List.of(new ReportAutoRefreshSettingArea(service, false)));
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        JsonNode off = edit("7", Map.of());

        assertThat(stop.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(read.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(off.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).stop(anyLong(), anyString(), anyBoolean());
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), handler.execute(state, ToolName.READ_RESOURCES.wire(),
                Map.of("area", "reportAutoRefresh"))));
    }

    private JsonNode edit(String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "reportAutoRefresh");
        args.put("op", "disable");
        args.put("id", id);
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_RESOURCES.wire(), handler.execute(state, ToolName.EDIT_RESOURCES.wire(), args)));
    }

    private static ReportAutoRefreshView view(Long reportId, String title, boolean enabled, String suspendedReason) {
        return new ReportAutoRefreshView(reportId, title, enabled, "INTERVAL", 10, null, null, null, null, 600, 300,
                List.of("sales.orders"), List.of(), "2026-12-01 09:00", "2026-12-01 09:00", suspendedReason,
                "00:00-24:00", true, suspendedReason);
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
