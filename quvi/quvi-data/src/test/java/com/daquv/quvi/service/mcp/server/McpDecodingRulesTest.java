package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DecodingCharset;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.ColumnValueReach;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.CharsetSelection;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.Column;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.Selection;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: boundary — quvi-data 는 LLM 을 부르지 않으므로 켜진 Decoding Rule 을 부르는 쪽에 건넨다: initialize 의 {@code _meta} 가 자원의
 *          주소를 알리고 {@code resources/read} 가 세 종류를 모두 낸다. 받는 쪽이 요청에 싣는 이름들이라 모양이 바뀌면 규칙이 오류 없이
 *          듣지 않는다. 켜진 것이 없으면 빈 객체, 읽지 못하면 오류이고, 값은 그 사람이 볼 수 있는 column 의 것만, SQL 을 돌릴 수 있는
 *          사람에게만 간다. 문자열 표기는 그 DB 가 backslash 를 읽는 법을 따른다 — 어긋나면 맞는 값이 눌리고 다른 값이 적힌다.
 *
 * Rule: DR-C3, DR-I7
 */
class McpDecodingRulesTest {

    private static final String USER = "u1";
    private static final long VERSION = 11L;

    private final DecodingRulePayloadSource source = mock(DecodingRulePayloadSource.class);
    private final ColumnValueReach reach = mock(ColumnValueReach.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final McpDataPlaneService plane = mock(McpDataPlaneService.class);
    private final ToolPolicyService policy = mock(ToolPolicyService.class);
    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpSession session;

    @BeforeEach
    void setUp() {
        when(plane.versionReadBy(any(), anyString())).thenReturn(VERSION);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        when(source.selectTemplateStrength(VERSION)).thenReturn(Optional.empty());
        when(source.select(eq(VERSION), any())).thenReturn(new Selection(0, null, List.of()));
        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(USER), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        session = sessions.create(McpSurface.ONE, USER, 3L, true);
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    private JsonNode rpc(String method, Map<String, Object> params) {
        AuditLogService audit = mock(AuditLogService.class);
        McpCustomContext context = mock(McpCustomContext.class);
        when(context.resolve(any(), any(), any())).thenReturn(new McpCustomContext.Resolved("", List.of()));
        McpServerController door = McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams)
                .customContext(context).auditLogService(audit)
                .decodingRules(new McpDecodingRules(plane, source, reach, universes, policy, audit)).build();
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", JsonMappers.DEFAULT.valueToTree(params));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        if (!"initialize".equals(method)) {
            request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        }
        return (JsonNode) door.door(body, request).getBody();
    }

    private String read() {
        return rpc("resources/read", Map.of("uri", McpDecodingRules.URI)).path("result").path("contents").path(0)
                .path("text").asText();
    }

    private void everyKindIsOn() {
        when(source.selectCharset(VERSION)).thenReturn(new CharsetSelection(5L, 10,
                List.of(DecodingCharset.HAN, DecodingCharset.HIRAGANA)));
        when(source.selectTemplateStrength(VERSION)).thenReturn(Optional.of(4));
        when(universes.dbConnectionForBinding(7L)).thenReturn(Optional.of(
                DbSource.builder().id(1L).dbType(DbType.MSSQL).build()));
        when(universes.dbConnectionForBinding(8L)).thenReturn(Optional.of(
                DbSource.builder().id(2L).dbType(DbType.POSTGRESQL).build()));
        when(source.select(eq(VERSION), any())).thenReturn(new Selection(2, null, List.of(
                new Column("branch_cd", 10, List.of("B01", "B02"), false, Set.of(7L)),
                new Column("grade", 3, List.of("1"), true, Set.of(7L, 8L)))));
    }

    @Test
    void theAddressStandsInTheHandshakeWhetherOrNotAnyRuleIsOn() {
        JsonNode result = rpc("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "any", "version", "1"))).path("result");

        assertThat(result.path("_meta").path("com.daquv.quvi/decodingRules").toString())
                .isEqualTo("{\"uri\":\"quvi://decoding-rules\"}");
    }

    @Test
    void everyKindIsHandedOutWithWhereItApplies() {
        everyKindIsOn();

        assertThat(read()).isEqualTo("{\"charsetPenalty\":{\"sets\":[\"HAN\",\"HIRAGANA\"],\"strength\":10},"
                + "\"templateGrammar\":{\"strength\":4,\"tool\":\"MakeDataResponse\",\"argument\":\"template\"},"
                + "\"valuePenalty\":{\"tool\":\"ExecuteSql\",\"argument\":\"sql\",\"columns\":["
                + "{\"name\":\"branch_cd\",\"type\":\"string\",\"dialect\":\"tsql\",\"strength\":10,\"values\":[\"B01\",\"B02\"]},"
                + "{\"name\":\"grade\",\"type\":\"number\",\"dialect\":\"ansi\",\"strength\":3,\"values\":[\"1\"]}]}}");
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    void aBackslashIsDoubledExactlyWhereTheDbReadsItAsAnEscape(DbType dbType) {
        // 기대값은 방언 설정에서 끌어오지 않고 적는다 — 새 db_type 은 어느 쪽인지 여기서 정해야 통과한다.
        String expected = switch (dbType) {
            case MSSQL, SYBASE, SAP_IQ -> "tsql";
            case MYSQL, MARIA, BIGQUERY, DATABRICKS, CLICKHOUSE, SNOWFLAKE, SALESFORCE -> "mysql";
            case POSTGRESQL, ORACLE, DB2, REDSHIFT, TIBERO, DUCKDB, CUBRID, SQLITE -> "ansi";
        };

        assertThat(McpDecodingRules.literalDialect(Optional.of(dbType))).isEqualTo(expected);
    }

    @Test
    void aColumnIsAskedForAsThePersonWhoReads() {
        Location open = Location.of(7L, null, null, "bank", "bank_cd");
        Location closed = Location.of(7L, null, null, "bank", "resident_no");
        when(reach.readableInFull(USER, open)).thenReturn(true);
        when(source.select(eq(VERSION), any())).thenAnswer(call -> {
            Predicate<Location> readable = call.getArgument(1);
            return new Selection(2, null, List.of(open, closed).stream().filter(readable)
                    .map(l -> new Column(l.columnName(), 10, List.of("v"), false, Set.of(7L))).toList());
        });

        assertThat(read()).contains("bank_cd").doesNotContain("resident_no");
    }

    @Test
    void noValueGoesToAPersonWhoMayNotRunSql() {
        everyKindIsOn();
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) ->
                ToolName.EXECUTE_SQL.wire().equals(tool) ? ToolCallGate.Decision.deny("no", "policy")
                        : ToolCallGate.Decision.ALLOW);

        assertThat(read()).contains("charsetPenalty", "templateGrammar").doesNotContain("valuePenalty", "B01");
    }

    @Test
    void nothingOnIsAnEmptyObjectAndAFailureIsAnErrorWithoutItsCause() {
        assertThat(read()).isEqualTo("{}");

        when(source.selectCharset(VERSION)).thenThrow(new IllegalStateException("jdbc://secret"));
        JsonNode error = rpc("resources/read", Map.of("uri", McpDecodingRules.URI)).path("error");
        assertThat(error.path("code").asInt()).isEqualTo(McpServer.ERR_INTERNAL);
        assertThat(error.path("message").asText()).doesNotContain("secret");
    }
}
