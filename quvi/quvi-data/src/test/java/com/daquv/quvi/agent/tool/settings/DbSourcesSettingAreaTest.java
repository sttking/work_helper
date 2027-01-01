package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.atrest.AgeFixtures;
import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.ConnectionTester;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent reads and changes DB Sources only as the DB Sources screen lets a System Admin: the
 * agent's call writes nothing and raises a card, a System Admin's press saves through the same register, edit,
 * activate and deactivate the screen uses, the password is typed by that person on the card (never taken from the
 * agent, never shown back), an edit that does not carry it keeps the stored one, a connection test (System Admin, as
 * the screen's Test) tries unsaved fields over a stored DB Source with its stored password but never sends that
 * password to another destination, and Execute as subject is not a field of this area. A delegated DB Source whose
 * schema is left empty is not qualified with a presumed default schema, and the card says so before the press.
 *
 * <p>A password may instead arrive as a value sealed to this QUVI: it passes the agent as a card value (the card shows its
 * size), is opened only for the login its slot names, and is stored as the password it holds.
 *
 * Rule: DB-C7, DB-C9, SEC-I10
 */
class DbSourcesSettingAreaTest {

    private static final String USER = "user1";
    private static final String STORED_PW = "stored-pw-1";
    private static final String TYPED_PW = "typed-pw-2";
    private static final Map<String, Object> SECRET = Map.of("secret", true);

    private final SettingService settings = mock(SettingService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final ConnectionTester tester = mock(ConnectionTester.class);
    private final DbSourcesSettingArea area = new DbSourcesSettingArea(dbSources, universes, tester, SealedPasswordOpener.none());
    private final DbSourcesSettingArea sealing = new DbSourcesSettingArea(dbSources, universes, tester,
            SealedPasswordOpener.withKeys(AgeFixtures.KEY_1));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(dbSources.findById(5L)).thenAnswer(inv -> Optional.of(stored(DbSource.STATUS_ACTIVE)));
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db1:5432/sales"));
        when(dbSources.getConnections(USER)).thenReturn(List.of(dto(true)));
        when(universes.universeIdsForDbConnection(5L)).thenReturn(List.of(1L, 2L));
        when(dbSources.updateConnection(eq(USER), eq(5L), any())).thenReturn(dto(true));
        when(dbSources.createConnection(any())).thenReturn(dto(true));
        when(dbSources.deactivateConnection(USER, 5L)).thenReturn(dto(false));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSystemAdminReadsTheRowsWithoutAnyPassword() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode row = get().path("data").path("body").path("value").get(0);

        assertThat(row.path("id").asText()).isEqualTo("5");
        assertThat(row.path("dbUserPwSet").asBoolean()).isTrue();
        assertThat(row.has("dbUserPw")).isFalse();
        assertThat(row.path("usedByUniverseIds").size()).isEqualTo(2);
        assertThat(row.toString()).doesNotContain(STORED_PW, DbSourceService.MASKED_PASSWORD);
    }

    @Test
    void aUniverseAdminNeitherReadsNorRaisesACard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        assertThat(get().path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        state.setConfirmCardApply(true);
        JsonNode res = edit("update", "5", Map.of("schemaName", "mart"), true);
        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode data = edit("update", "5", Map.of("host", "db2", "dbUserPw", SECRET), true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditResources");
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("db1");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("db2");
        assertThat(data.path("secretFields").get(0).asText()).isEqualTo("dbUserPw");
        assertThat(data.path("message").asText()).contains("does not test the connection");
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void aPressSavesTheTypedPasswordOverTheStoredRowAndNeverShowsIt() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("dbUserPw", TYPED_PW));

        JsonNode res = edit("update", "5", Map.of("host", "db2", "dbUserPw", SECRET), true);

        ArgumentCaptor<DbSource> sent = ArgumentCaptor.forClass(DbSource.class);
        verify(dbSources).updateConnection(eq(USER), eq(5L), sent.capture());
        assertThat(sent.getValue().getHost()).isEqualTo("db2");
        assertThat(sent.getValue().getDbUserPw()).isEqualTo(TYPED_PW);
        assertThat(sent.getValue().getSchemaName()).isEqualTo("public");
        assertThat(sent.getValue().getDbType()).isEqualTo(DbType.POSTGRESQL);
        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.toString()).doesNotContain(TYPED_PW, STORED_PW);
    }

    @Test
    void anEditWithoutThePasswordKeepsTheStoredOne() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        edit("update", "5", Map.of("schemaName", "mart"), true);

        ArgumentCaptor<DbSource> sent = ArgumentCaptor.forClass(DbSource.class);
        verify(dbSources).updateConnection(eq(USER), eq(5L), sent.capture());
        assertThat(sent.getValue().getSchemaName()).isEqualTo("mart");
        assertThat(DbSourceService.keepsStoredPassword(sent.getValue().getDbUserPw())).isTrue();
    }

    @Test
    void movingTheStoredPasswordToAnotherDestinationIsRefusedBeforeACard() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit("update", "5", Map.of("host", "elsewhere"), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("dbUserPw");
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void aSalesforceAddressWrittenWithHttpsIsTheSameDestinationOnTheCardAndInATestAsOnTheScreen() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        when(dbSources.findById(5L)).thenAnswer(inv -> Optional.of(DbSource.builder().id(5L)
                .dbType(DbType.SALESFORCE).connectionType(ConnectionType.JDBC).host("example.my.salesforce.com")
                .dbUserId("client1").dbUserPw(STORED_PW).status(DbSource.STATUS_ACTIVE).build()));
        when(tester.test(any(DbSource.class), eq(5L), eq(USER))).thenReturn(ConnectivityTestResult.ok(12));
        String sameAddress = "https://example.my.salesforce.com/";

        JsonNode data = edit("update", "5", Map.of("host", sameAddress, "databaseName", "user1@example.com"), false)
                .path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").toString()).doesNotContain("\"host\"").contains("user1@example.com");
        @SuppressWarnings("unchecked")
        Map<String, Object> tested = (Map<String, Object>) area.test(scope(), "connection", "5",
                Map.of("host", sameAddress));
        assertThat(tested).containsEntry("connected", true);
        assertThat(edit("update", "5", Map.of("host", "https://other.my.salesforce.com"), false)
                .path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
    }

    @Test
    void aPasswordPassedAsTextIsRefusedAndNotUsed() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("update", "5", Map.of("dbUserPw", TYPED_PW), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void aSecretTypedOnThePressIsRequiredForTheCardsSecretField() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("update", "5", Map.of("host", "db2", "dbUserPw", SECRET), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void executeAsSubjectAndTheActiveFlagAreNotFieldsOfThisArea() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        for (String field : List.of("executeAsEnabled", "executeAsRoleTemplate", "status")) {
            JsonNode res = edit("update", "5", Map.of(field, "x"), true);
            assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
        assertThat(edit("update", "5", Map.of(), true).path("success").asBoolean()).isFalse();
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void aPressRegistersWithTheTypedPassword() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("dbUserPw", TYPED_PW));

        JsonNode res = edit("add", null, Map.of("dbType", "POSTGRESQL", "host", "db3", "port", 5432,
                "databaseName", "ops", "dbUserId", "reader", "dbUserPw", SECRET), true);

        ArgumentCaptor<DbSource> sent = ArgumentCaptor.forClass(DbSource.class);
        verify(dbSources).createConnection(sent.capture());
        assertThat(sent.getValue().getPort()).isEqualTo(5432);
        assertThat(sent.getValue().getDbUserPw()).isEqualTo(TYPED_PW);
        assertThat(res.toString()).doesNotContain(TYPED_PW);
    }

    @Test
    void aCardLeavingADelegatedSourcesSchemaEmptySaysTheGatewaysSessionDecidesIt() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        String delegated = edit("add", null, Map.of("dbType", "POSTGRESQL", "connectionType", "PROXY",
                "host", "https://gw.example.com", "dbUserPw", SECRET), true).path("data").path("message").asText();
        String delegatedWithSchema = edit("update", "5", Map.of("connectionType", "PROXY",
                "host", "https://gw.example.com", "dbUserPw", SECRET), true).path("data").path("message").asText();
        String directEmptied = edit("update", "5", Map.of("schemaName", ""), true)
                .path("data").path("message").asText();

        assertThat(delegated).contains("gateway's session decides the default schema");
        assertThat(delegatedWithSchema).doesNotContain("gateway's session");
        assertThat(directEmptied).doesNotContain("gateway's session");
    }

    @Test
    void registeringWithoutADialectIsRefused() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit("add", null, Map.of("host", "db3"), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(dbSources, never()).createConnection(any());
    }

    @Test
    void aPressDeactivatesAndAnInactiveSourceIsNotDeactivatedAgain() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode card = edit("disable", "5", Map.of(), false).path("data");
        assertThat(card.path("message").asText()).contains("refused");
        verify(dbSources, never()).deactivateConnection(anyString(), anyLong());

        state.setConfirmCardApply(true);
        JsonNode saved = edit("disable", "5", Map.of(), true).path("data");
        verify(dbSources).deactivateConnection(USER, 5L);
        assertThat(saved.path("result").path("active").asBoolean()).isFalse();

        when(dbSources.findById(5L)).thenAnswer(inv -> Optional.of(stored(DbSource.STATUS_DEACTIVE)));
        assertThat(edit("disable", "5", Map.of(), true).path("error").path("code").asText())
                .isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void aConnectionTestTriesTheGivenFieldsOverTheStoredRowWithTheStoredPasswordAndSavesNothing() {
        when(tester.test(any(DbSource.class), eq(5L), eq(USER))).thenReturn(ConnectivityTestResult.ok(12));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) area.test(scope(), "connection", "5",
                Map.of("schemaName", "mart"));

        ArgumentCaptor<DbSource> tried = ArgumentCaptor.forClass(DbSource.class);
        verify(tester).test(tried.capture(), eq(5L), eq(USER));
        assertThat(tried.getValue().getSchemaName()).isEqualTo("mart");
        assertThat(tried.getValue().getHost()).isEqualTo("db1");
        // 비운 비밀번호 — tester 가 저장된 행의 것을 얹는다(화면의 [테스트]와 같다).
        assertThat(DbSourceService.keepsStoredPassword(tried.getValue().getDbUserPw())).isTrue();
        assertThat(out).containsEntry("connected", true).containsEntry("elapsedMs", 12L);
        assertThat(area.testers()).isEqualTo(SettingArea.SYSTEM_ADMINS);
        verify(dbSources, never()).updateConnection(anyString(), anyLong(), any());
    }

    @Test
    void aConnectionTestNeitherTakesAPasswordNorSendsTheStoredOneElsewhere() {
        assertThatThrownBy(() -> area.test(scope(), "connection", "5", Map.of("dbUserPw", TYPED_PW)))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area.test(scope(), "connection", "5", Map.of("host", "elsewhere")))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("stored password is not sent there");
        assertThatThrownBy(() -> area.test(scope(), "connection", null, Map.of()))
                .isInstanceOf(SettingRefusal.class);
        verify(tester, never()).test(any(DbSource.class), any(), anyString());
    }

    @Test
    void aFailedConnectionIsAResultThatNeverRepeatsTheStoredPassword() {
        when(tester.test(any(DbSource.class), eq(5L), eq(USER)))
                .thenReturn(ConnectivityTestResult.fail("login rejected for reader/" + STORED_PW, 30));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) area.test(scope(), "connection", "5", Map.of());

        assertThat(out).containsEntry("connected", false);
        assertThat(String.valueOf(out.get("failure"))).contains("login rejected").doesNotContain(STORED_PW);
    }

    @Test
    void aSealedPasswordIsACardValueThatShowsOnlyItsSizeAndSavesNothingBeforeThePress() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode data = edit(sealing, "add", null, sealedAdd("serp_ro", AgeFixtures.SEALED_RO), false).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.has("secretFields")).isFalse();
        assertThat(data.path("changes").toString()).contains("dbUserPw", "sealed value (");
        assertThat(data.toString()).doesNotContain("p@ss w0rd");
        verify(dbSources, never()).createConnection(any());
    }

    @Test
    void aPressStoresThePasswordTheSealedValueHoldsNeverTheSealedValue() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit(sealing, "add", null, sealedAdd("serp_ro", AgeFixtures.SEALED_RO), true);

        ArgumentCaptor<DbSource> sent = ArgumentCaptor.forClass(DbSource.class);
        verify(dbSources).createConnection(sent.capture());
        assertThat(sent.getValue().getDbUserPw()).isEqualTo("p@ss w0rd/ü");
        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.toString()).doesNotContain("p@ss w0rd", "BEGIN AGE");
    }

    @Test
    void aSealedPasswordRotatesTheStoredOneOnAnUpdate() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        edit(sealing, "update", "5", Map.of("dbUserId", "serp_ro", "dbUserPw", AgeFixtures.SEALED_RO), true);

        ArgumentCaptor<DbSource> sent = ArgumentCaptor.forClass(DbSource.class);
        verify(dbSources).updateConnection(eq(USER), eq(5L), sent.capture());
        assertThat(sent.getValue().getDbUserId()).isEqualTo("serp_ro");
        assertThat(sent.getValue().getDbUserPw()).isEqualTo("p@ss w0rd/ü");
    }

    @Test
    void aValueSealedForAnotherLoginIsRefusedBeforeACardIsRaised() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit(sealing, "add", null, sealedAdd("serp_build", AgeFixtures.SEALED_RO), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("psql-dev.serp_ro").doesNotContain("p@ss w0rd");
        verify(dbSources, never()).createConnection(any());
    }

    @Test
    void aDeploymentWithoutASealKeyKeepsTakingOnlyATypedPassword() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit("add", null, sealedAdd("serp_ro", AgeFixtures.SEALED_RO), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("no sealed values");
    }

    @Test
    void aSealedValueInAFieldThatIsNotTheSecretOneIsStillRefusedAsText() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit(sealing, "update", "5", Map.of("host", AgeFixtures.SEALED_RO), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("looks like a secret");
    }

    private static Map<String, Object> sealedAdd(String login, String sealed) {
        return Map.of("dbType", "POSTGRESQL", "host", "db3", "port", 5432, "databaseName", "serp", "dbUserId", login,
                "dbUserPw", sealed);
    }

    private static SettingScope scope() {
        return new SettingScope(USER, 1L, 7L);
    }

    private static DbSource stored(String status) {
        return DbSource.builder().id(5L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).host("db1")
                .port(5432).databaseName("sales").schemaName("public").dbUserId("reader").dbUserPw(STORED_PW)
                .status(status).build();
    }

    private static DbSourceResponseDto dto(boolean active) {
        return DbSourceResponseDto.builder().id(5L).label("postgresql://db1:5432/sales").dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC).host("db1").port(5432).databaseName("sales")
                .schemaName("public").dbUserId("reader").dbUserPw(DbSourceService.MASKED_PASSWORD)
                .status(active ? DbSource.STATUS_ACTIVE : DbSource.STATUS_DEACTIVE).active(active).build();
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(settings, new SettingAreas(List.of(area)));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), handler.execute(state, ToolName.READ_RESOURCES.wire(),
                Map.of("area", "dbSources"))));
    }

    private JsonNode edit(String op, String id, Map<String, Object> values, boolean confirm) throws Exception {
        return edit(area, op, id, values, confirm);
    }

    private JsonNode edit(DbSourcesSettingArea target, String op, String id, Map<String, Object> values,
                          boolean confirm) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "dbSources");
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", confirm);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(settings, new SettingAreas(List.of(target)));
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
