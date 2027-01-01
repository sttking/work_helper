package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.ResourcesVersionsSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Page;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.PointItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — ReadResources area resourcesVersions answers what the Resources Version screen's own requests
 * answer (the same controller call with the screen's defaults, the same JSON): read, its first page; view history, the
 * log with the screen's filters, sort and pages, or the shapes at a time wrapped under items. It is open to System
 * Admin, Universe Admin, Access Admin and Auditor and no one else, no filter picks a Universe, a malformed date or
 * moment and an unknown group are refused before the request, and EditResources refuses it as read only.
 *
 * Rule: RV-C9, UX-C3
 */
class ResourcesVersionsAreaTest {

    private static final String USER = "user1";
    private static final String AREA = ResourcesVersionsSettingArea.NAME;
    private static final String AT = "2026-12-16T00:00:00.123Z";

    private final SettingService settings = mock(SettingService.class);
    private final CheckpointVersionController versions = mock(CheckpointVersionController.class);
    private SettingAreas areas;
    private List<SettingAreaPart> parts;
    private AgentState state;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        ObjectProvider<CheckpointVersionController> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(versions);
        areas = new SettingAreas(List.of(new ResourcesVersionsSettingArea(provider)));
        parts = List.of(new ResourcesVersionsView(versions));
        when(settings.universeIdOf(USER)).thenReturn(7L);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(70L);
        actAs(QuviRole.UNIVERSE_ADMIN);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theHistoryViewIsTheScreensPage_withItsFiltersSortAndPages() throws Exception {
        Page rows = page(2, 20, "actor,asc");
        when(versions.resources("dbSource", "ware", "user1", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 16),
                "actor,asc", 2, 20)).thenReturn(ok(rows));

        JsonNode data = history(Map.of("group", "dbSource", "text", "ware", "actor", "user1", "from", "2026-12-01",
                "to", "2026-12-16", "sort", "actor,asc", "page", 2, "size", 20));

        assertThat(data.path("view").asText()).isEqualTo("history");
        assertThat(data.path("body")).isEqualTo(asJson(rows));
    }

    @Test
    void blankFilters_reachTheRequestAsAbsent_withTheScreensDefaults() throws Exception {
        Page rows = page(0, 50, "time,desc");
        when(versions.resources(null, null, null, null, null, null, 0, 50)).thenReturn(ok(rows));

        JsonNode data = history(Map.of("group", "", "text", " ", "actor", "", "from", "", "sort", ""));

        assertThat(data.path("body")).isEqualTo(asJson(rows));
    }

    @Test
    void readingTheArea_isTheScreensFirstPage() throws Exception {
        Page rows = page(0, 50, "time,desc");
        when(versions.resources(null, null, null, null, null, null, 0, 50)).thenReturn(ok(rows));

        JsonNode body = read(Map.of("area", AREA)).path("data").path("body");

        assertThat(body.path("value")).isEqualTo(asJson(rows));
        assertThat(body.path("ops")).isEmpty();
        assertThat(body.path("editable").asBoolean(true)).isFalse();
    }

    @Test
    void atIsTheScreensPointView_wrappedUnderItems() throws Exception {
        List<PointItem> items = List.of(
                new PointItem(VersionItemKind.DB_SOURCE, "dbSource", "db:12", "warehouse",
                        Map.of("name", "warehouse", "options", Map.of("readOnly", true)), false, "v12", AT),
                new PointItem(VersionItemKind.MCP_SERVER, "mcpServer", "mcp:3", "files", null, true, "v9", null));
        when(versions.resourcesAt(Instant.parse(AT), "dbSource")).thenReturn(ok(items));
        when(versions.resourcesAt(Instant.parse(AT), null)).thenReturn(ok(items));
        JsonNode expected = asJson(Map.of("items", items));

        assertThat(history(Map.of("at", AT, "group", "dbSource")).path("body")).isEqualTo(expected);
        assertThat(history(Map.of("at", AT, "group", "")).path("body")).isEqualTo(expected);
    }

    @Test
    void aMalformedDateOrMoment_orAnUnknownGroup_isRefusedBeforeTheRequest() throws Exception {
        assertRefused(Map.of("from", "12/01"), "from");
        assertRefused(Map.of("at", "2026-12-16 09:00"), "at");
        assertRefused(Map.of("at", AT, "page", 1), "at");
        assertRefused(Map.of("group", "warehouse"), "group");
        verifyNoInteractions(versions);
    }

    @Test
    void openToTheScreensReadersAlone() throws Exception {
        Page rows = page(0, 50, "time,desc");
        when(versions.resources(null, null, null, null, null, null, 0, 50)).thenReturn(ok(rows));
        for (QuviRole reader : Set.of(QuviRole.SYSTEM_ADMIN, QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN,
                QuviRole.AUDITOR)) {
            actAs(reader);
            assertThat(history(Map.of()).path("body")).as(reader.name()).isEqualTo(asJson(rows));
        }

        actAs(QuviRole.SL_EDITOR);
        JsonNode refused = read(Map.of("area", AREA, "view", "history"));

        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void noFilterPicksAUniverse() {
        assertThat(parts.get(0).views()).singleElement().satisfies(view -> assertThat(view.takes())
                .noneMatch(field -> field.name().toLowerCase().contains("universe")));
    }

    @Test
    void theCardToolRefusesItAsReadOnly() throws Exception {
        actAs(QuviRole.SYSTEM_ADMIN);

        JsonNode edit = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(settings, areas, parts).execute(state,
                "EditResources", new HashMap<>(Map.of("area", AREA, "op", "update", "id", "e-1"))));

        assertThat(edit.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(edit.path("error").path("message").asText()).contains("read only");
    }

    private void assertRefused(Map<String, Object> filters, String naming) throws Exception {
        JsonNode res = read(Map.of("area", AREA, "view", "history", "filters", filters));
        assertThat(res.path("success").asBoolean(true)).as(res.toString()).isFalse();
        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains(naming);
    }

    private JsonNode history(Map<String, Object> filters) throws Exception {
        JsonNode res = read(Map.of("area", AREA, "view", "history", "filters", filters));
        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        return res.path("data");
    }

    private JsonNode read(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(settings, areas, parts).execute(state, "ReadResources", new HashMap<>(args)));
    }

    private static void actAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails principal = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
    }

    // 도구의 답은 JSON 글을 거쳐 온다 — 기대값도 글을 거쳐야 수의 node 형(long·int)이 같아진다.
    private static JsonNode asJson(Object value) throws Exception {
        return JsonMappers.DEFAULT.readTree(JsonMappers.DEFAULT.writeValueAsString(value));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static Page page(int page, int size, String sort) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("name", "warehouse");
        after.put("options", Map.of("readOnly", true, "poolSize", 4));
        Entry created = new Entry("20261216000000123-a1", AT, "user1", VersionItemKind.DB_SOURCE, "db:12", "warehouse",
                null, Op.CREATE, null, after, List.of("password"), null, null);
        Entry lifecycle = new Entry("20261216000000124-b2", AT, "user2", VersionItemKind.UNIVERSE, "universe:7", "Sales",
                7L, Op.UPDATE, Map.of("name", "Sales old"), Map.of("name", "Sales"), List.of(), null, "renamed");
        return new Page(2, page, size, List.of(
                new EntryView(created, "v12", "dbSource", true, null, null),
                new EntryView(lifecycle, "v13", "universe", false, "lifecycle", List.of())), sort);
    }
}
