package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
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
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.BranchAutoCloseRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes the rule that closes idle Branches only as a card a Universe Admin or System
 * Admin presses, through the version screen's own save; the card shows which Branches the new number of days would
 * close now, and an empty value removes the rule; anyone who opens the version screen reads it.
 *
 * Rule: UX-C3, SV-I25
 */
class BranchAutoCloseSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final SlVersionController versions = mock(SlVersionController.class);
    private SettingAreas areas;
    private AgentState state;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<SlVersionController> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(versions);
        areas = new SettingAreas(List.of(new BranchAutoCloseSettingArea(provider)));
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("idleDays", 30);
        rule.put("lastSweptAt", "2026-12-01T00:00:00");
        rule.put("intervalMs", 86_400_000L);
        rule.put("nextSweepInMinutes", 90L);
        rule.put("canEdit", true);
        doReturn(ResponseEntity.ok(SuccessResponse.success(rule))).when(versions).getAutoCloseRule(UNIVERSE);
        Map<String, Object> idle = new LinkedHashMap<>();
        idle.put("versionId", 42L);
        idle.put("branchName", "old-experiment");
        idle.put("lastActivityAt", "2026-11-01T00:00:00");
        doReturn(ResponseEntity.ok(SuccessResponse.success(List.of(idle)))).when(versions)
                .previewAutoClose(UNIVERSE, 14);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallShowsWhichBranchesWouldCloseAndSavesNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit(14, false).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("30 days");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("14 days");
        assertThat(data.toString()).contains("old-experiment").contains("90 minutes");
        verify(versions, never()).saveAutoCloseRule(any());
    }

    @Test
    void thePressSavesThroughTheScreensSaveAndNullRemovesTheRule() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode set = edit(14, true);
        JsonNode removed = edit(null, true);

        assertThat(set.path("error").isMissingNode()).as(set.toString()).isTrue();
        assertThat(removed.path("error").isMissingNode()).as(removed.toString()).isTrue();
        verify(versions).saveAutoCloseRule(argThat((BranchAutoCloseRequest r) ->
                UNIVERSE.equals(r.getUniverseId()) && Integer.valueOf(14).equals(r.getIdleDays())));
        verify(versions).saveAutoCloseRule(argThat((BranchAutoCloseRequest r) ->
                UNIVERSE.equals(r.getUniverseId()) && r.getIdleDays() == null));
    }

    @Test
    void onlyTheOperatorChangesItWhileAnyoneWhoOpensTheVersionScreenReadsIt() throws Exception {
        authenticateAs(QuviRole.SL_MAINTAINER);
        state.setConfirmCardApply(true);

        JsonNode res = edit(14, true);
        JsonNode read = get().path("data").path("body");

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(versions, never()).saveAutoCloseRule(any());
        verify(versions, never()).previewAutoClose(anyLong(), anyInt());
        assertThat(read.path("editable").asBoolean()).isFalse();
        assertThat(read.path("value").path("idleDays").asInt()).isEqualTo(30);
        assertThat(read.path("value").path("nextSweepInMinutes").asLong()).isEqualTo(90L);
    }

    @Test
    void aNumberOfDaysBelowOneIsRefused() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit(0, true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(versions, never()).saveAutoCloseRule(any());
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.VERSIONS, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_VERSIONS.wire(), handler.execute(state, ToolName.READ_VERSIONS.wire(),
                Map.of("area", "branchAutoClose"))));
    }

    private JsonNode edit(Integer days, boolean confirm) throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("idleDays", days);
        Map<String, Object> args = new HashMap<>();
        args.put("area", "branchAutoClose");
        args.put("op", "set");
        args.put("values", values);
        args.put("confirm", confirm);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.VERSIONS, settings, areas);
        String result = handler.execute(state, ToolName.EDIT_VERSIONS.wire(), args);
        // 카드의 [적용]을 흉내 낸 호출의 결과는 MCP 에서 사람이 정한 뒤의 결과 안에만 실린다
        return JsonMappers.DEFAULT.readTree(confirm ? result : whenSuccess(ToolName.EDIT_VERSIONS.wire(), result));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
