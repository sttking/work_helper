package com.daquv.quvi.service.mcp.server;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.report.ReportDatasetMasker;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Data Endpoint 와 MakeDataResponse 의 문장을 DB(DB Proxy 가 실어 온 것 포함)가 거부하면, 그 거부 원문은
 * 텍스트 로그에 남지 않는다. DB 오류는 문장 조각과 조건 값을 되풀이하므로 거절 줄에는 원문 길이와 SQLState 만 남고, 원문은
 * 응답에만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
class McpDataSurfaceLogsNoDbRefusalTextTest {

    private static final String USER = "user1";
    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";
    private static final RuntimeException BY_DRIVER =
            new StatementRefusedException(RAW_ERROR, new SQLException(RAW_ERROR, "42601"));
    private static final RuntimeException BY_PROXY =
            new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW_ERROR);
    /** 소스가 갈린 문장의 조각을 DB 가 거부한 모양 — cause 없이 메시지에만 원문이 실린다. */
    private static final RuntimeException OF_A_PIECE =
            new BusinessException(ExceptionMessage.INVALID_INPUT, RAW_ERROR);

    private final Logger logger = (Logger) LoggerFactory.getLogger("com.daquv.quvi");
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void aDataEndpointTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        assertThat(text(saveEndpoint(BY_DRIVER))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=42601");
    }

    @Test
    void aDataEndpointRefusalTheDbProxyCarriedIsNotLogged() {
        assertThat(text(saveEndpoint(BY_PROXY))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=null");
    }

    @Test
    void aDataEndpointWhosePieceTheDbRefusedIsNotLogged() {
        assertThat(text(saveEndpoint(OF_A_PIECE))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=null");
    }

    @Test
    void aDataResponseTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        assertThat(text(makeDataResponse(BY_DRIVER))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=42601");
    }

    @Test
    void aDataResponseRefusalTheDbProxyCarriedIsNotLogged() {
        assertThat(text(makeDataResponse(BY_PROXY))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=null");
    }

    @Test
    void aDataResponseWhosePieceTheDbRefusedIsNotLogged() {
        assertThat(text(makeDataResponse(OF_A_PIECE))).contains(FRAGMENT);

        assertOnlyTheShapeIsLogged("sqlState=null");
    }

    private void assertOnlyTheShapeIsLogged(String sqlState) {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        assertThat(lines).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length()) && line.contains(sqlState))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    private static String text(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).isTrue();
        return result.path("content").get(0).path("text").asText();
    }

    private static JsonNode makeDataResponse(RuntimeException refusal) {
        AgentSqlService agentSql = mock(AgentSqlService.class);
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenThrow(refusal);
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        return new McpDataResponseTool(agentSql, connections, JsonMappers.DEFAULT, 1000).call(USER,
                Map.of("template", "{len(table1)}", "tables", List.of(Map.of("sql", "SELECT name FROM orders"))),
                new McpDataResponseTool.SqlAccess(true, null));
    }

    private static JsonNode saveEndpoint(RuntimeException refusal) {
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        doThrow(refusal).when(executor)
                .executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(USER, 7L)).thenReturn(Optional.of(mock(DbSource.class)));
        ReportDatasetSource coordinates = mock(ReportDatasetSource.class);
        when(coordinates.forSave(anyString(), anyString(), any(), any(), any())).thenReturn(7L);
        McpDataPlaneService dataPlane = mock(McpDataPlaneService.class);
        when(dataPlane.executeSqlOpenTo(USER)).thenReturn(true);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        Nl2sqlResultStorageService results = mock(Nl2sqlResultStorageService.class);
        SavedSqlBindingService savedSql = mock(SavedSqlBindingService.class);
        McpDataEndpointService service = new McpDataEndpointService(mock(McpDataEndpointStore.class),
                new McpDataEndpointSqlSource(results, mock(AskDataStore.class), new SequenceComposer(results, executor),
                        dataPlane, new SelfStandingSqlGuard(results, mock(SemanticService.class)),
                        mock(SavedSqlRepository.class), savedSql),
                connections, new MaskedHeadRunner(executor, new ReportDatasetMasker(null)), JsonMappers.DEFAULT, savedSql,
                new FormatFieldResolver(JsonMappers.DEFAULT), coordinates,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), settings, mock(LeaseService.class), 0L);
        return service.save(USER, Map.of("question", "q", "sql", "SELECT name FROM orders"), "wf-1");
    }
}
