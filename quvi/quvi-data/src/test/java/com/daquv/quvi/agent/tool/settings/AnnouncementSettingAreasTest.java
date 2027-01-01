package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.announcement.AnnouncementService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes Announcements and their groups only through a card a Universe Admin or System
 * Admin presses, as on the Settings screen: the agent's call writes nothing and the card carries the announcement's
 * full text, a press saves through the screen's service keeping every value it was not given, and what the service
 * would refuse (an overlapping time, taking down one that is not up, a duplicate group name) is refused before a card.
 */
class AnnouncementSettingAreasTest {

    private static final String USER = "user1";
    private static final String TEXT = "Maintenance tonight from 22:00 to 23:00 UTC; answers may be slow meanwhile.";

    private final SettingService settings = mock(SettingService.class);
    private final AnnouncementService announcements = mock(AnnouncementService.class);
    private final SettingAreas areas = new SettingAreas(List.of(new AnnouncementsSettingArea(announcements),
            new AnnouncementGroupsSettingArea(announcements)));
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private final String liveStart = now.minus(1, ChronoUnit.HOURS).toString();
    private final String liveEnd = now.plus(1, ChronoUnit.DAYS).toString();
    private final String scheduledStart = now.plus(2, ChronoUnit.DAYS).toString();
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        AnnouncementItemDto live = new AnnouncementItemDto(1L, 10L, "info", "Welcome", liveStart, liveEnd,
                liveStart, USER, liveStart, USER, null);
        AnnouncementItemDto scheduled = new AnnouncementItemDto(2L, null, "warning", "Upgrade",
                scheduledStart, now.plus(3, ChronoUnit.DAYS).toString(), liveStart, USER, liveStart, USER, null);
        when(announcements.rows()).thenReturn(List.of(new AnnouncementRowDto(scheduled, "scheduled", null),
                new AnnouncementRowDto(live, "live", "Release notes")));
        when(announcements.groups()).thenReturn(List.of(
                new AnnouncementGroupDto(10L, "Release notes", "Released: ", true, liveStart, USER)));
        when(announcements.update(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv ->
                new AnnouncementItemDto(inv.getArgument(0), null, "info", "x", liveStart, null, null, null, null, null,
                        null));
        when(announcements.end(any(), any())).thenAnswer(inv ->
                new AnnouncementItemDto(inv.getArgument(0), null, "info", "x", liveStart, null, null, null, null, null,
                        null));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardWithTheFullTextAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        String later = now.plus(5, ChronoUnit.DAYS).toString();

        JsonNode data = edit("announcements", "add", null, Map.of("message", TEXT, "startsAt", later), true)
                .path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditResources");
        assertThat(data.path("changes").get(0).path("target").asText()).isEqualTo("message");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo(TEXT);
        verify(announcements, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aPressCreatesTheAnnouncementAsTheScreenDoes() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);
        String later = now.plus(5, ChronoUnit.DAYS).toString();
        when(announcements.create(any(), any(), any(), any(), any(), any())).thenReturn(new AnnouncementItemDto(3L,
                10L, "warning", TEXT, later, null, later, USER, later, USER, null));

        JsonNode data = edit("announcements", "add", null,
                Map.of("message", TEXT, "level", "warning", "groupId", 10, "startsAt", later), true);

        assertThat(data.path("success").asBoolean()).as(data.toString()).isTrue();
        verify(announcements).create(10L, "warning", TEXT, later, null, USER);
    }

    @Test
    void anUpdateKeepsWhatItWasNotGivenAndCannotMoveTheStartOfALiveOne() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode data = edit("announcements", "update", "1", Map.of("message", TEXT), true);
        JsonNode moved = edit("announcements", "update", "1", Map.of("startsAt", scheduledStart), true);

        assertThat(data.path("success").asBoolean()).as(data.toString()).isTrue();
        verify(announcements).update(eq(1L), eq(10L), eq("info"), eq(TEXT), isNull(), eq(liveEnd), eq(USER));
        assertThat(moved.path("error").path("message").asText()).contains("start cannot change");
    }

    @Test
    void anOverlappingTimeIsRefusedNamingTheAnnouncementInTheWay() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit("announcements", "add", null,
                Map.of("message", TEXT, "endsAt", now.plus(12, ChronoUnit.HOURS).toString()), false);

        assertThat(data.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(data.path("error").path("message").asText()).contains("announcement #1");
    }

    @Test
    void disableTakesDownOnlyTheLiveOne() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode scheduled = edit("announcements", "disable", "2", Map.of(), true);
        JsonNode live = edit("announcements", "disable", "1", Map.of(), true);

        assertThat(scheduled.path("error").path("message").asText()).contains("is scheduled");
        assertThat(live.path("success").asBoolean()).as(live.toString()).isTrue();
        verify(announcements).end(1L, USER);
    }

    @Test
    void whoeverCannotOpenTheScreenCannotReadOrChangeAnnouncementsAndNoAudienceIsTaken() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        JsonNode read = get("announcements");
        JsonNode edit = edit("announcements", "delete", "2", Map.of(), false);
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        JsonNode audience = edit("announcements", "add", null, Map.of("message", TEXT, "roles", List.of("AUDITOR")),
                false);

        assertThat(read.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(edit.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(audience.path("error").path("message").asText()).contains("no field `roles`");
        verify(announcements, never()).delete(any());
    }

    @Test
    void groupsAreChangedOnPressKeepingWhatWasNotGivenAndADuplicateNameIsRefused() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);
        when(announcements.updateGroup(any(), any(), any(), anyBoolean(), any())).thenAnswer(inv ->
                new AnnouncementGroupDto(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        inv.getArgument(3), liveStart, USER));

        JsonNode renamed = edit("announcementGroups", "update", "10", Map.of("name", "Changes"), true);
        JsonNode duplicate = edit("announcementGroups", "add", null, Map.of("name", "release NOTES"), true);
        JsonNode deleted = edit("announcementGroups", "delete", "10", Map.of(), true);

        assertThat(renamed.path("success").asBoolean()).as(renamed.toString()).isTrue();
        verify(announcements).updateGroup(10L, "Changes", "Released: ", true, USER);
        assertThat(duplicate.path("error").path("message").asText()).contains("already exists");
        verify(announcements, never()).createGroup(anyString(), any(), anyBoolean(), any());
        assertThat(deleted.path("success").asBoolean()).as(deleted.toString()).isTrue();
        verify(announcements).deleteGroup(10L);
    }

    @Test
    void theReadShowsEachAnnouncementWithTheIdAnEditTakes() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode value = get("announcements").path("data").path("body").path("value");

        assertThat(value).hasSize(2);
        assertThat(value.get(1).path("id").asLong()).isEqualTo(1L);
        assertThat(value.get(1).path("status").asText()).isEqualTo("live");
        assertThat(value.get(1).path("message").asText()).isEqualTo("Welcome");
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), handler.execute(state, ToolName.READ_RESOURCES.wire(), Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values, boolean confirm)
            throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", confirm);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_RESOURCES.wire(), handler.execute(state, ToolName.EDIT_RESOURCES.wire(), args)));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
