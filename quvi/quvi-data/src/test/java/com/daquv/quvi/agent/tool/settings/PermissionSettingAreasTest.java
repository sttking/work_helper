package com.daquv.quvi.agent.tool.settings;

import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.entity.Universe;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.verification.VerificationMode;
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
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.service.sl.SlTableOwnerService.Governance;
import com.daquv.quvi.service.sl.SlTableOwnerService.OwnerInput;
import com.daquv.quvi.service.sl.SlTableOwnerService.OwnerView;
import com.daquv.quvi.service.sl.SlTableOwnerService.TableOwners;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.mask.MaskPolicyFallbackService;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;
import com.daquv.quvi.service.toolpolicy.McpGatewayService;
import com.daquv.quvi.service.toolpolicy.McpGatewayService.ToolPolicies;
import com.daquv.quvi.service.toolpolicy.McpGatewayService.ToolRow;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService.Policy;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.dto.auth.UserResponseDto;
import com.daquv.quvi.dto.approval.ApprovalRulesView;
import com.daquv.quvi.service.approval.ApprovalRuleService;
import com.daquv.quvi.service.approval.CustomRoleService;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.user.UserService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a permission setting is a setting area like any other: the people who open its screen read it,
 * a person without the screen's save role gets no card, the agent's call raises a card and writes nothing whatever
 * confirm it passes, a press runs the screen's own save with the pressing person's roles, and a request the screen's
 * save would refuse is refused before any card stands.
 *
 * Rule: UX-C3, UX-I20, DB-C9, DB-C10
 */
class PermissionSettingAreasTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final Long VERSION = 7L;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    /**
     * @param editor    a role that saves on the screen
     * @param bystander a role that reads the screen but cannot save there; null where whoever opens it saves
     * @param outsider  a role that does not open the screen
     * @param saved     verifies the screen's save, given how many times it must have run
     */
    record Case(String area, Fixture fixture, QuviRole editor, QuviRole bystander, QuviRole outsider, String op,
                String id, Map<String, Object> values, Consumer<VerificationMode> saved) {

        QuviRole reader() {
            return bystander != null ? bystander : editor;
        }

        QuviRole nonEditor() {
            return bystander != null ? bystander : outsider;
        }

        @Override
        public String toString() {
            return area;
        }
    }

    static Stream<Case> cases() {
        return Stream.of(tableOwners(), maskingExceptions(), toolPolicies(), chatSurfaceFloors(), executeAs(), writes(),
                maskPolicyFallback(), users(), attributeMapping(), approvalRules());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void thePeopleWhoOpenTheScreenReadItAndNoOneElse(Case c) throws Exception {
        authenticateAs(c.reader());
        JsonNode read = c.fixture().get(c.area());
        authenticateAs(c.outsider());
        JsonNode refused = c.fixture().get(c.area());

        assertThat(read.path("data").path("body").path("value").isMissingNode()).as(read.toString()).isFalse();
        assertThat(read.path("data").path("body").path("editable").asBoolean()).isEqualTo(c.bystander() == null);
        assertThat(refused.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @ParameterizedTest
    @MethodSource("cases")
    void aPersonWithoutTheScreensSaveRoleGetsNoCardEvenOnAPress(Case c) throws Exception {
        authenticateAs(c.nonEditor());
        c.fixture().state.setConfirmCardApply(true);

        JsonNode res = c.fixture().edit(c.area(), c.op(), c.id(), c.values(), true);

        assertThat(res.path("error").path("code").asText()).as(res.toString()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        c.saved().accept(never());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm(Case c) throws Exception {
        authenticateAs(c.editor());

        JsonNode data = c.fixture().edit(c.area(), c.op(), c.id(), c.values(), true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("changes")).isNotEmpty();
        c.saved().accept(never());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void aPressRunsTheScreensOwnSave(Case c) throws Exception {
        authenticateAs(c.editor());
        c.fixture().state.setConfirmCardApply(true);

        JsonNode res = c.fixture().edit(c.area(), c.op(), c.id(), c.values(), true);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        c.saved().accept(times(1));
    }

    @Test
    void noAreaHereIsStillRefusedByName() {
        assertThat(SettingAreas.PERMISSION_SETTINGS).doesNotContainKeys(cases().map(Case::area).toArray(String[]::new));
        assertThat(SettingAreas.PERMISSION_SETTINGS).doesNotContainKey("allowedLlmModelAccounts");
    }

    @Test
    void aSemanticTableOwnerMustBeAbleToJudgeAPullRequest() throws Exception {
        Case c = tableOwners();
        authenticateAs(c.editor());
        c.fixture().state.setConfirmCardApply(true);

        JsonNode res = c.fixture().edit(c.area(), "update", c.id(),
                Map.of("owners", List.of(Map.of("userId", "user4"))), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(res.path("error").path("message").asText()).contains("user4", "Semantic Layer role");
        c.saved().accept(never());
    }

    @Test
    void aMaskingExceptionForARoleThatDoesNotOpenTheGroupIsRefusedWithTheRolesThatDo() throws Exception {
        Case c = maskingExceptions();
        authenticateAs(c.editor());

        JsonNode res = c.fixture().edit(c.area(), "set", null,
                Map.of("group", "CODE_MAPPING_COLLECTION", "role", "AUDITOR", "choice", "ORIGINAL"), false);

        assertThat(res.path("error").path("message").asText()).contains("SL_MAINTAINER");
        c.saved().accept(never());
    }

    @Test
    void executeAsSubjectCannotBeTurnedOnWhereTheSessionCannotSwitch() throws Exception {
        Fixture f = new Fixture();
        DbSourceService dbSources = mock(DbSourceService.class);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        DbSource proxy = DbSource.builder().id(11L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY)
                .host("https://gw.example.com").build();
        when(dbSources.findById(11L)).thenReturn(Optional.of(proxy));
        when(executeAs.current(11L)).thenReturn(ExecuteAsSettingDto.OFF);
        f.areas = new SettingAreas(List.of(new DbSourceExecuteAsSettingArea(dbSources, executeAs,
                mock(UniverseService.class))));
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        f.state.setConfirmCardApply(true);

        JsonNode res = f.edit("dbSourceExecuteAs", "update", "11",
                Map.of("enabled", true, "roleTemplate", "r_" + ExecuteAsSettingDto.USER_ID_TOKEN), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(res.path("error").path("message").asText()).contains("PROXY");
        verify(executeAs, never()).save(any(), any());
    }

    @Test
    void writesCannotBeTurnedOnForADelegatedOrFileBasedDbSource() throws Exception {
        Fixture f = new Fixture();
        DbSourceService dbSources = mock(DbSourceService.class);
        WriteSettingService writes = mock(WriteSettingService.class);
        when(dbSources.findById(11L)).thenReturn(Optional.of(DbSource.builder().id(11L).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY).host("https://gw.example.com").build()));
        when(dbSources.findById(12L)).thenReturn(Optional.of(DbSource.builder().id(12L).dbType(DbType.DUCKDB)
                .connectionType(ConnectionType.JDBC).databaseName("/data/sales.duckdb").build()));
        f.areas = new SettingAreas(List.of(new DbSourceWritesSettingArea(dbSources, writes,
                mock(UniverseService.class))));
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        f.state.setConfirmCardApply(true);

        JsonNode proxy = f.edit("dbSourceWrites", "update", "11", Map.of("enabled", true), true);
        JsonNode file = f.edit("dbSourceWrites", "update", "12", Map.of("enabled", true), true);

        assertThat(proxy.path("error").path("message").asText()).as(proxy.toString()).contains("PROXY");
        assertThat(file.path("error").path("message").asText()).as(file.toString()).contains("file-based");
        verify(writes, never()).save(anyLong(), anyBoolean());
    }

    @Test
    void aChatScreenFloorTakesOnlyAKnownFloor() throws Exception {
        Case c = chatSurfaceFloors();
        authenticateAs(c.editor());

        JsonNode res = c.fixture().edit(c.area(), "update", "sqlEditor", Map.of("floor", "ADMINS"), false);

        assertThat(res.path("error").path("message").asText()).contains("EVERYONE", "UNIVERSE_ADMIN");
        c.saved().accept(never());
    }

    // Access Admin 만 가진 사람에게 Settings 화면은 열리지 않는다 — 대화는 그 사람이 읽는 영역 목록만 준다.
    // 계정과 역할은 quring 만 쓴다 — 여기서 부르면 조용히 무시되지 않고 거절돼야 agent 가 quring 의 도구를 쓴다.
    @Test
    void theUsersAreaRefusesEveryChangeToAnAccountButItsUniverse() throws Exception {
        UsersFixture u = new UsersFixture();
        authenticateAs(QuviRole.ACCESS_ADMIN);
        u.f.state.setConfirmCardApply(true);

        for (String field : List.of("roles", "userNm", "expiresAt", "revoked", "password")) {
            JsonNode res = u.f.edit("users", "update", "user2", Map.of(field, "x"), true);
            assertThat(res.path("error").path("code").asText()).as(field + res).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
        for (String op : List.of("add", "delete", "import")) {
            JsonNode res = u.f.edit("users", op, "user2", Map.of(), true);
            assertThat(res.path("error").path("code").asText()).as(op + res).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
        verify(u.universes, never()).assign(anyString(), any());
    }

    @Test
    void anAccessAdminAloneReadsItsAreasButNotTheSettingsScreen() throws Exception {
        UsersFixture u = new UsersFixture();
        u.f.areas = new SettingAreas(List.of(u.area,
                new MaskingExceptionsSettingArea(mock(MaskingExceptionService.class))));
        authenticateAs(QuviRole.ACCESS_ADMIN);

        JsonNode data = JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(u.f.settings,
                u.f.areas)
                .execute(u.f.state, ToolName.READ_RESOURCES.wire(), Map.of())).path("data");

        assertThat(data.has("version")).as(data.toString()).isFalse();
        assertThat(data.has("outsideVersion")).isFalse();
        assertThat(data.path("areas").findValuesAsText("area")).containsExactly("users");
        verify(u.f.settings, never()).loadSettingForEditor(anyString(), any());
    }

    // ── cases ──

    private static Case tableOwners() {
        Fixture f = new Fixture();
        SlTableOwnerService owners = mock(SlTableOwnerService.class);
        UserRoleService roles = mock(UserRoleService.class);
        Governance governance = new Governance(UNIVERSE, List.of(new TableOwners(5L, null, null, "t_order", "orders",
                List.of(new OwnerView("user2", "User Two", "BUSINESS")))));
        when(owners.governanceOf(UNIVERSE)).thenReturn(governance);
        when(owners.replaceOwners(eq(UNIVERSE), any(), any(), any(), any(), anyList())).thenReturn(governance);
        when(roles.rolesOfUserId("user3")).thenReturn(EnumSet.of(QuviRole.SL_EDITOR));
        when(roles.rolesOfUserId("user4")).thenReturn(EnumSet.of(QuviRole.AUDITOR));
        when(f.settings.universeIdOf("user3")).thenReturn(UNIVERSE);
        when(f.settings.universeIdOf("user4")).thenReturn(UNIVERSE);
        f.areas = new SettingAreas(List.of(new TableOwnersSettingArea(owners, mock(UniverseScopeGuard.class), roles,
                f.settings)));
        return new Case("tableOwners", f, QuviRole.UNIVERSE_ADMIN, null, QuviRole.SL_EDITOR, "update", "5|||t_order",
                Map.of("owners", List.of(Map.of("userId", "user3", "kind", "IT"))),
                mode -> verify(owners, mode).replaceOwners(UNIVERSE, 5L, null, null, "t_order",
                        List.of(new OwnerInput("user3", "IT"))));
    }

    private static Case maskingExceptions() {
        Fixture f = new Fixture();
        MaskingExceptionService service = mock(MaskingExceptionService.class);
        MaskingExceptionService.Table empty = new MaskingExceptionService.Table(Map.of(), false);
        when(service.read(UNIVERSE)).thenReturn(empty);
        when(service.view(any(), anyBoolean())).thenReturn(Map.of("groups", List.of(), "exceptions", Map.of()));
        when(service.save(eq(UNIVERSE), anyMap())).thenReturn(empty);
        f.areas = new SettingAreas(List.of(new MaskingExceptionsSettingArea(service)));
        return new Case("maskingExceptions", f, QuviRole.SYSTEM_ADMIN, QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN,
                "set", null, Map.of("group", "CONSOLE", "role", "AUDITOR", "choice", "ORIGINAL"),
                mode -> verify(service, mode).save(UNIVERSE, Map.of("CONSOLE", Map.of("AUDITOR", "ORIGINAL"))));
    }

    private static Case toolPolicies() {
        Fixture f = new Fixture();
        McpGatewayService gateway = mock(McpGatewayService.class);
        ToolPolicies policies = new ToolPolicies(true, List.of(new ToolRow("ExecuteSql", null, true, false, null,
                false, false, null, null)));
        when(gateway.toolPolicies()).thenReturn(policies);
        when(gateway.put(anyString(), any())).thenReturn(policies);
        f.areas = new SettingAreas(List.of(new McpGatewayToolPoliciesSettingArea(gateway)));
        return new Case("mcpGatewayToolPolicies", f, QuviRole.UNIVERSE_ADMIN, null, QuviRole.SL_EDITOR, "update",
                "ExecuteSql", Map.of("roles", List.of("SYSTEM_ADMIN")),
                mode -> verify(gateway, mode).put("ExecuteSql",
                        new Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null, false, false)));
    }

    private static Case chatSurfaceFloors() {
        Fixture f = new Fixture();
        when(f.settings.loadSettingForEditor(USER, VERSION)).thenReturn(Setting.builder()
                .chatSurfaceFloors(Map.of("sqlEditor", "UNIVERSE_ADMIN")).build());
        when(f.settings.updateSettingFields(eq(USER), any(), eq(VERSION))).thenReturn(Setting.builder().build());
        f.areas = new SettingAreas(List.of(new ChatSurfaceFloorsSettingArea(f.settings, true)));
        return new Case("chatSurfaceFloors", f, QuviRole.UNIVERSE_ADMIN, null, QuviRole.SL_EDITOR, "update",
                "sqlEditor", Map.of("floor", "EVERYONE"),
                mode -> verify(f.settings, mode).updateSettingFields(eq(USER),
                        argThat(p -> "EVERYONE".equals(p.path("chatSurfaceFloors").path("sqlEditor").asText())
                                && p.size() == 1 && p.path("chatSurfaceFloors").size() == 1), eq(VERSION)));
    }

    private static Case executeAs() {
        Fixture f = new Fixture();
        DbSourceService dbSources = mock(DbSourceService.class);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        DbSource source = DbSource.builder().id(11L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("db1").port(5432).databaseName("sales").build();
        when(dbSources.findById(11L)).thenReturn(Optional.of(source));
        when(dbSources.getConnections(USER)).thenReturn(List.of(DbSourceResponseDto.builder().id(11L)
                .label("postgresql://db1:5432/sales").dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .build()));
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(11L, "postgresql://db1:5432/sales"));
        when(executeAs.current(11L)).thenReturn(ExecuteAsSettingDto.OFF);
        when(executeAs.save(any(), any())).thenReturn(new ExecuteAsSettingDto(true, "r_{{userId}}", false));
        f.areas = new SettingAreas(List.of(new DbSourceExecuteAsSettingArea(dbSources, executeAs,
                mock(UniverseService.class))));
        return new Case("dbSourceExecuteAs", f, QuviRole.SYSTEM_ADMIN, null, QuviRole.UNIVERSE_ADMIN, "update", "11",
                Map.of("enabled", true, "roleTemplate", "r_{{userId}}"),
                mode -> verify(executeAs, mode).save(source, new ExecuteAsSettingDto(true, "r_{{userId}}", null)));
    }

    private static Case writes() {
        Fixture f = new Fixture();
        DbSourceService dbSources = mock(DbSourceService.class);
        WriteSettingService writes = mock(WriteSettingService.class);
        DbSource source = DbSource.builder().id(11L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("db1").port(5432).databaseName("sales").build();
        when(dbSources.findById(11L)).thenReturn(Optional.of(source));
        when(dbSources.getConnections(USER)).thenReturn(List.of(DbSourceResponseDto.builder().id(11L)
                .label("postgresql://db1:5432/sales").dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .build()));
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(11L, "postgresql://db1:5432/sales"));
        f.areas = new SettingAreas(List.of(new DbSourceWritesSettingArea(dbSources, writes,
                mock(UniverseService.class))));
        return new Case("dbSourceWrites", f, QuviRole.SYSTEM_ADMIN, null, QuviRole.UNIVERSE_ADMIN, "update", "11",
                Map.of("enabled", true), mode -> verify(writes, mode).save(11L, true));
    }

    private static Case maskPolicyFallback() {
        Fixture f = new Fixture();
        MaskPolicyFallbackService service = mock(MaskPolicyFallbackService.class);
        UniverseSourceViewService sources = mock(UniverseSourceViewService.class);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("universeSourceId", 5L);
        row.put("name", null);
        when(service.readForVersion(VERSION)).thenReturn(List.of(row));
        when(service.writeForVersion(eq(VERSION), anyLong(), any())).thenReturn("P_DEFAULT");
        when(sources.dbSourcesOf(UNIVERSE)).thenReturn(List.of(UniverseSourceDto.builder().universeSourceId(5L)
                .label("warehouse").build()));
        f.areas = new SettingAreas(List.of(new MaskPolicyFallbackSettingArea(service, sources,
                mock(UniverseScopeGuard.class))));
        return new Case("maskPolicyFallback", f, QuviRole.SL_EDITOR, QuviRole.AUDITOR, QuviRole.ACCESS_ADMIN, "update",
                "5", Map.of("name", "P_DEFAULT"),
                mode -> verify(service, mode).writeForVersion(VERSION, 5L, "P_DEFAULT"));
    }

    private static Case users() {
        UsersFixture u = new UsersFixture();
        return new Case("users", u.f, QuviRole.ACCESS_ADMIN, null, QuviRole.AUDITOR, "update", "user2",
                Map.of("universeId", 1), mode -> verify(u.universes, mode).assign("user2", 1L));
    }

    private static Case attributeMapping() {
        Fixture f = new Fixture();
        AttributeMappingService service = mock(AttributeMappingService.class);
        when(service.current()).thenReturn(new AttributeMappingDto(List.of()));
        when(service.save(any())).thenAnswer(inv -> inv.getArgument(0));
        f.areas = new SettingAreas(List.of(new AttributeMappingSettingArea(service)));
        return new Case("attributeMapping", f, QuviRole.SYSTEM_ADMIN, QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN,
                "set", null, Map.of("entries", List.of(Map.of("source", "dept_code", "name", "deptCd", "list", false))),
                mode -> verify(service, mode).save(new AttributeMappingDto(List.of(
                        new AttributeMappingDto.Entry("dept_code", "deptCd", false)))));
    }

    private static Case approvalRules() {
        Fixture f = new Fixture();
        ApprovalRuleService service = mock(ApprovalRuleService.class);
        CustomRoleService roles = mock(CustomRoleService.class);
        ApprovalRulesView none = new ApprovalRulesView(false, List.of("MASKING_RELEASE"), List.of());
        when(service.rulesOf(UNIVERSE)).thenReturn(none);
        when(service.upsert(eq(UNIVERSE), anyString(), anyString(), any(), any(), any())).thenReturn(none);
        when(roles.list()).thenReturn(List.of());
        f.areas = new SettingAreas(List.of(new ApprovalRulesSettingArea(service, roles)));
        return new Case("approvalRules", f, QuviRole.UNIVERSE_ADMIN, null, QuviRole.ACCESS_ADMIN, "update",
                "MASKING_RELEASE", Map.of("source", "BUILT_IN", "approverKind", "UNIVERSE_ADMIN", "maxDays", 14),
                mode -> verify(service, mode).upsert(UNIVERSE, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null,
                        14));
    }

    /** Users 영역 — 대화하는 사람은 user1, 바꾸는 계정은 역할 없는 user2 다. */
    static final class UsersFixture {

        final Fixture f = new Fixture();
        final UserService users = mock(UserService.class);
        final UniverseCrudService universes = mock(UniverseCrudService.class);
        final UserResponseDto target = new UserResponseDto();
        final UsersSettingArea area;

        UsersFixture() {
            target.setUserId("user2");
            target.setUserNm("User 2");
            target.setStatus("ACTIVE");
            target.setRoles(List.of());
            when(users.listUsers()).thenReturn(List.of(target));
            UniverseService names = mock(UniverseService.class);
            Universe sales = Universe.builder().name("Sales").build();
            ReflectionTestUtils.setField(sales, "universeId", UNIVERSE);
            when(names.listAll()).thenReturn(List.of(sales));
            area = new UsersSettingArea(users, universes, names, mock(UniverseScopeGuard.class), f.settings);
            f.areas = new SettingAreas(List.of(area));
        }
    }

    // ── harness ──

    static final class Fixture {

        final SettingService settings = mock(SettingService.class);
        final AgentState state = new AgentState();
        SettingAreas areas;

        Fixture() {
            state.setUserId(USER);
            state.setVersionId(VERSION);
            when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        }

        // 권한 설정은 여러 쌍에 걸쳐 있다 — 영역마다 제 쌍으로 부른다.
        SettingBundle bundleOf(String area) {
            return areas.find(area).map(SettingArea::bundle).orElse(SettingBundle.RESOURCES);
        }

        JsonNode get(String area) throws Exception {
            SettingBundle bundle = bundleOf(area);
            ReadSettingAreasHandler handler = new ReadSettingAreasHandler(bundle, settings,
                    areas);
            return JsonMappers.DEFAULT.readTree(handler.execute(state, bundle.read().wire(),
                    Map.of("area", area)));
        }

        JsonNode edit(String area, String op, String id, Map<String, Object> values, boolean confirm)
                throws Exception {
            Map<String, Object> args = new HashMap<>();
            args.put("area", area);
            args.put("op", op);
            if (id != null) {
                args.put("id", id);
            }
            args.put("values", values);
            args.put("confirm", confirm);
            SettingBundle bundle = bundleOf(area);
            return JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(bundle, settings, areas)
                    .execute(state, bundle.edit().wire(), args));
        }
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        Set<QuviRole> roles = QuviRole.expand(EnumSet.of(role));
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
