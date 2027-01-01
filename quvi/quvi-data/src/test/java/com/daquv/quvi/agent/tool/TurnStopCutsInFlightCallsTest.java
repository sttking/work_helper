package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.CancelMessages;
import com.daquv.quvi.agent.common.tool.McpToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.dto.EditDocumentArgs;
import com.daquv.quvi.agent.tool.dto.ListDocumentsArgs;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.Exemption;
import com.daquv.quvi.service.sql.JdbcSubjectSessions;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.sql.JdbcTemplateResolvers;
import com.daquv.quvi.service.sql.LegacySchemaResponseAdapter;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.CancelScope;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.h2.Driver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent turn 의 중지는 그 turn 이 내보낸 호출을 응답이나 실행 시간 상한을 기다리지 않고 그 자리에서
 *          끊는다. DB 로 보낸 SQL 문장은 DB 에서 취소되고, PROXY DB Source 의 gateway 왕복과 외부 MCP 도구 호출은 응답
 *          대기에서 깨어난다. Document Query 의 시험 실행(ListDocuments view trialRun, EditDocument 의 등록·수정 카드)이
 *          고객 DB 에 낸 문장도 같다. 끊긴 SQL 실행은 SQL 오류가 아니라 중지로 알리고, 이미 중지된 turn 의 문장은 DB 로 보내지
 *          않는다.
 *
 * <p>SQL 은 실제 드라이버(H2)에 끝나지 않을 문장을 보내 본다 — 취소가 드라이버까지 닿는지는 mock 으로 보이지 않는다.
 *
 * Rule: NR-I1
 */
@Isolated
class TurnStopCutsInFlightCallsTest {

    private static final String URL = "jdbc:h2:mem:turn_stop_cuts_sql;DB_CLOSE_DELAY=-1";
    // 10^12 쌍을 다 보는 문장 — 중지가 닿지 않으면 이 테스트 안에 끝나지 않는다.
    private static final String ENDLESS = "SELECT COUNT(*) AS n FROM SYSTEM_RANGE(1, 1000000) a, "
            + "SYSTEM_RANGE(1, 1000000) b WHERE a.X + b.X < 0";
    private static final DbSource CONNECTION = DbSource.builder().id(9L)
            .connectionType(ConnectionType.JDBC).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final long BOUND_SECONDS = 30;

    private static Connection observer;

    private final ExecutorService agentThread = Executors.newSingleThreadExecutor();
    private final CancelScope turn = new CancelScope();

    @BeforeAll
    static void open() throws Exception {
        observer = DriverManager.getConnection(URL);
    }

    @AfterAll
    static void close() throws Exception {
        observer.close();
    }

    @AfterEach
    void stopAgentThread() {
        agentThread.shutdownNow();
    }

    @Test
    void stoppingTheTurnCutsTheStatementInTheDb() throws Exception {
        ExecuteSqlHandler handler = sqlHandler();
        AgentState state = state();

        Future<String> call = agentThread.submit(() -> whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", ENDLESS))));
        awaitStatementInDb();
        turn.cancel();
        String response = call.get(BOUND_SECONDS, TimeUnit.SECONDS);

        JsonNode json = JsonMappers.DEFAULT.readTree(response);
        assertThat(json.path("success").asBoolean()).isFalse();
        assertThat(response).as("중지로 알린다 — SQL 오류로 알리면 문장을 고쳐 다시 돌린다").contains(CancelMessages.OPERATOR);
        assertThat(statementsInDb()).as("DB 에 도는 문장이 남지 않는다").isZero();
    }

    @Test
    void aStoppedTurnSendsNoStatement() throws Exception {
        ExecuteSqlHandler handler = sqlHandler();
        AgentState state = state();
        turn.cancel();

        String response = agentThread.submit(() -> whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", ENDLESS))))
                .get(BOUND_SECONDS, TimeUnit.SECONDS);

        assertThat(response).contains(CancelMessages.OPERATOR);
        assertThat(statementsInDb()).isZero();
    }

    @Test
    void stoppingTheTurnCutsTheDocumentQueryTrialRunInTheDb() throws Exception {
        DocumentController documents = trialRunReachingTheDb();
        DocumentQueryReadHandler handler = new DocumentQueryReadHandler(documents, mock(DocumentQueryService.class),
                mock(SettingService.class));
        AgentState state = state();

        Future<String> call = agentThread.submit(() -> handler.trialRun(state,
                new ListDocumentsArgs("trialRun", null, null, null, null, null, ENDLESS, 3L, null)));
        awaitStatementInDb();
        turn.cancel();
        String response = call.get(BOUND_SECONDS, TimeUnit.SECONDS);

        assertThat(response).as("중지로 알린다 — 문장의 오류로 알리면 문장을 고쳐 다시 돌린다").contains(CancelMessages.OPERATOR);
        assertThat(statementsInDb()).as("DB 에 도는 문장이 남지 않는다").isZero();
    }

    @Test
    void stoppingTheTurnCutsTheTrialRunBehindADocumentQueryCard() throws Exception {
        DocumentController documents = trialRunReachingTheDb();
        when(documents.sources()).thenReturn(ResponseEntity.ok(SuccessResponse.success(
                List.of(UniverseSourceDto.builder().universeSourceId(3L).label("warehouse").build()))));
        when(documents.list(1L)).thenReturn(ResponseEntity.ok(SuccessResponse.success(List.of())));
        DocumentQueryCardHandler handler = new DocumentQueryCardHandler(documents, mock(DocumentQueryService.class),
                mock(SettingService.class));
        AgentState state = state();

        Future<String> call = agentThread.submit(() -> handler.handle(state, "EditDocument",
                DocumentQueryCardHandler.REGISTER, new EditDocumentArgs(DocumentQueryCardHandler.REGISTER, "Claims", null,
                        "Claim notes", null, null, ENDLESS, 3L, null, null, null)));
        awaitStatementInDb();
        turn.cancel();
        String response = call.get(BOUND_SECONDS, TimeUnit.SECONDS);

        assertThat(response).contains(CancelMessages.OPERATOR);
        assertThat(statementsInDb()).as("DB 에 도는 문장이 남지 않는다").isZero();
    }

    @Test
    void stoppingTheTurnWakesTheProxyRoundTrip() throws Exception {
        CountDownLatch waiting = new CountDownLatch(1);
        EgressHttpClient egress = mock(EgressHttpClient.class);
        // 응답을 기다리는 HTTP 호출처럼 인터럽트로 깨어나 실패로 돌아오고, 인터럽트 표시를 다시 세운다.
        when(egress.postJson(any(), anyString(), anyString(), anyMap(), anyLong())).thenAnswer(inv -> {
            waiting.countDown();
            try {
                Thread.sleep(TimeUnit.MINUTES.toMillis(10));
                return "{}";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("egress request interrupted", e);
            }
        });
        ExecuteSqlHandler handler = sqlHandler(new ProxyService(egress, new LegacySchemaResponseAdapter(), 30000L),
                ConnectionFixtures.createProxyConnection());
        AgentState state = state();

        Future<String> call = agentThread.submit(() -> {
            String response = whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", ENDLESS)));
            return Thread.currentThread().isInterrupted() ? "left interrupted" : response;
        });
        assertThat(waiting.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
        turn.cancel();
        String response = call.get(BOUND_SECONDS, TimeUnit.SECONDS);

        assertThat(response).as("중지로 알리고, 풀로 돌아가는 스레드에 중지의 인터럽트가 남지 않는다")
                .contains(CancelMessages.OPERATOR);
    }

    @Test
    void stoppingTheTurnWakesTheMcpToolCall() throws Exception {
        CountDownLatch waiting = new CountDownLatch(1);
        McpToolService mcp = mock(McpToolService.class);
        // 응답을 기다리는 HTTP 호출처럼 인터럽트로 깨어나 실패로 돌아오고, 인터럽트 표시를 다시 세운다.
        when(mcp.callTool(anyString(), anyMap(), any())).thenAnswer(inv -> {
            waiting.countDown();
            try {
                Thread.sleep(TimeUnit.MINUTES.toMillis(10));
                return "{}";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new McpToolClient.McpClientException("MCP HTTP 호출 실패: interrupted", e);
            }
        });
        McpToolHandler<ToolState> handler = new McpToolHandler<>(mcp);
        AgentState state = state();

        Future<Boolean> leftInterrupted = agentThread.submit(() -> {
            handler.execute(state, "ext__slow_tool", Map.of());
            return Thread.currentThread().isInterrupted();
        });
        assertThat(waiting.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
        turn.cancel();

        assertThat(leftInterrupted.get(BOUND_SECONDS, TimeUnit.SECONDS))
                .as("풀로 돌아가는 스레드에 중지의 인터럽트가 남지 않는다").isFalse();
    }

    private AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("u-operator");
        state.setVersionId(1L);
        state.agentContext().setCancelScope(turn);
        return state;
    }

    // 시험 실행의 sample 읽기를 대신한다 — 부른 스레드에서 실행기로 고객 DB 에 문장을 낸다(DocumentQueryReader 와 같은 길).
    private static DocumentController trialRunReachingTheDb() {
        SqlExecutor executor = new SqlExecutor(
                JdbcTemplateResolvers.over(new JdbcTemplate(new SimpleDriverDataSource(new Driver(), URL))),
                mock(BigQueryService.class), mock(SalesforceService.class), mock(ProxyService.class),
                JdbcSubjectSessions.off(), 0);
        DocumentController documents = mock(DocumentController.class);
        when(documents.preview(eq(1L), any())).thenAnswer(inv -> {
            executor.execute(ExecutableSqlFixtures.of(ENDLESS), CONNECTION, null, "u-operator",
                    Exemption.because("test"));
            return ResponseEntity.ok(SuccessResponse.success((DocumentQueryDtos.Preview) null));
        });
        return documents;
    }

    private static ExecuteSqlHandler sqlHandler() {
        return sqlHandler(mock(ProxyService.class), CONNECTION);
    }

    private static ExecuteSqlHandler sqlHandler(ProxyService proxy, DbSource connection) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(ENDLESS));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(ENDLESS));
        when(semantic.resolveVersionId(any())).thenReturn(1L);
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        JdbcTemplateResolver resolver =
                JdbcTemplateResolvers.over(new JdbcTemplate(new SimpleDriverDataSource(new Driver(), URL)));
        SqlExecutor executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), proxy,
                JdbcSubjectSessions.off(), 0);

        DbBrowseService browse = new DbBrowseService(mock(DbSourceService.class),
                mock(UniverseSourceViewService.class), mock(SettingService.class), mock(InformationSchemaService.class),
                executor, semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
        return new ExecuteSqlHandler(AgentSqlServiceFixtures.over(browse), userId -> connection,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
    }

    private static void awaitStatementInDb() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND_SECONDS);
        while (statementsInDb() == 0) {
            assertThat(System.nanoTime()).as("문장이 DB 에 닿지 않았다").isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    // 이 문장 자신이 걸리지 않도록 찾는 말을 이어 붙여 쓴다.
    private static int statementsInDb() throws Exception {
        try (Statement s = observer.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS "
                     + "WHERE EXECUTING_STATEMENT LIKE '%' || 'SYSTEM' || '_RANGE%'")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
