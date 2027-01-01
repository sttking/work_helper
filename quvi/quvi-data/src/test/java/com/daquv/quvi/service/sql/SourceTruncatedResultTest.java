package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRefBuilder;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportDatasetRunner;
import com.daquv.quvi.service.sl.codemapping.CodeCollectionLog;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a gateway that returns only the leading rows and says so ({@code meta.truncated}) is never taken
 *          as the whole result: the carrier keeps the mark, a bounded read reports it as cut even below its limit, the
 *          unbounded streaming read returns it too, and the response item goes out lazy with {@code hasMore} so a caller
 *          has the row path to the rest — even when the rows would fit inline. A caller that counts the rows it receives
 *          as the whole result (a report dataset run, Code Mapping collection) refuses a cut result instead of storing
 *          it. A mark on zero rows is dropped, so a caller paging by rows received always advances. Without the mark the
 *          result is whole, as before.
 *
 * Rule: PX-C14, NR-C17
 */
class SourceTruncatedResultTest {

    private static final String COLUMNS = "\"columns\":[{\"name\":\"n\",\"type\":\"INTEGER\"}]";

    private static SqlResult viaProxy(String body) {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        try {
            when(egress.postJson(any(), anyString(), anyString(), any(), anyLong())).thenReturn(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        ProxyService proxy = new ProxyService(egress, new LegacySchemaResponseAdapter(), 30000L);
        return proxy.executeQuery(ConnectionFixtures.createProxyConnection(), "SELECT n FROM t", "wf", "u");
    }

    @Test
    void gatewayMarkOnRowsIsKept() {
        SqlResult cut = viaProxy("{\"success\":true," + COLUMNS
                + ",\"rows\":[[1],[2]],\"meta\":{\"truncated\":true},\"error\":null}");

        assertThat(cut.rowCount()).isEqualTo(2);
        assertThat(cut.sourceTruncated()).isTrue();
    }

    @Test
    void withoutTheMarkTheResultIsWhole() {
        SqlResult whole = viaProxy("{\"success\":true," + COLUMNS + ",\"rows\":[[1],[2]],\"error\":null}");
        SqlResult saidNo = viaProxy("{\"success\":true," + COLUMNS
                + ",\"rows\":[[1],[2]],\"meta\":{\"truncated\":false},\"error\":null}");

        assertThat(whole.sourceTruncated()).isFalse();
        assertThat(saidNo.sourceTruncated()).isFalse();
    }

    @Test
    void markOnZeroRowsIsDropped() {
        SqlResult empty = viaProxy("{\"success\":true," + COLUMNS
                + ",\"rows\":[],\"meta\":{\"truncated\":true},\"error\":null}");

        assertThat(empty.sourceTruncated()).isFalse();
    }

    @Test
    void boundedReadOfACutResultIsCutEvenBelowItsLimit() {
        ProxyService proxy = mock(ProxyService.class);
        when(proxy.executeQuery(any(), anyString(), any(), any(), any()))
                .thenReturn(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)),
                        new ArrayList<>(List.<Object[]>of(new Object[]{1}, new Object[]{2})), true));
        SqlExecutor executor = new SqlExecutor(mock(JdbcTemplateResolver.class), mock(BigQueryService.class), mock(SalesforceService.class), proxy,
                JdbcSubjectSessions.off(), 0);
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<Object[]> read = new ArrayList<>();

        boolean cut = executor.streamBounded(new ExecutableSql("SELECT n FROM t"), connection,
                new SqlExecutor.BoundedRead(List.of(), 10, 0, 0), "wf", "u", new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                        read.addAll(batch);
                    }
                }, Exemption.because("test"));

        assertThat(read).hasSize(2);
        assertThat(cut).isTrue();
    }

    @Test
    void streamingReadOfACutResultSaysSo() {
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<Object[]> read = new ArrayList<>();

        boolean cut = proxyExecutorReturning(true).executeStreaming(new ExecutableSql("SELECT n FROM t"), connection,
                "wf", "u", 0, collecting(read), Exemption.because("test"));
        boolean whole = proxyExecutorReturning(false).executeStreaming(new ExecutableSql("SELECT n FROM t"),
                connection, "wf", "u", 0, collecting(new ArrayList<>()), Exemption.because("test"));

        assertThat(read).hasSize(2);
        assertThat(cut).isTrue();
        assertThat(whole).isFalse();
    }

    @Test
    void reportDatasetRunRefusesACutResult() {
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            handler.onBatch(List.<Object[]>of(new Object[]{1}, new Object[]{2}));
            return true;
        }).when(sqlExecutor).executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any());
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten("SELECT n FROM t"));
        when(gateway.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable("SELECT n FROM t"));
        FederationQueryExecutor federation = new FederationQueryExecutor(sqlExecutor, mock(FederationSubstrate.class),
                null, null, gateway, mock(ReverseCodeMappingApplier.class), new LoadLineageRegistry(),
                BeanProviders.absent(), BeanProviders.absent());
        ReportDatasetRunner runner = new ReportDatasetRunner(federation, mock(ReportDataStorageService.class));

        assertThatThrownBy(() -> runner.run("SELECT n FROM t", ConnectionFixtures.createProxyConnection(), "wf", "u"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
    }

    @Test
    void codeMappingCollectionRefusesACutResultAndKeepsTheOldValues() {
        DbSource connection = ConnectionFixtures.createProxyConnection();
        CodeMapping mapping = CodeMapping.builder().columnHint("status")
                .collectionQuery("SELECT name, code_value FROM dict").collectionOperatorUserId("curator")
                .universeId(10L).build();
        ReflectionTestUtils.setField(mapping, "id", 1L);
        CodeMappingRepository mappings = mock(CodeMappingRepository.class);
        when(mappings.findById(1L)).thenReturn(Optional.of(mapping));
        CodeMappingStatusService status = mock(CodeMappingStatusService.class);
        when(status.ensureCollection(any(), anyString())).thenReturn(900L);
        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        when(planner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(connection));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"활성", "A"})), true));
        CodeAutoValueRepository collected = mock(CodeAutoValueRepository.class);
        CodeMappingCollectionService service = new CodeMappingCollectionService(mappings,
                mock(CodeValueRepository.class), collected, status, sqlExecutor, physical,
                mock(DesignatedOperator.class), mock(ApplicationEventPublisher.class), planner,
                mock(FederationSqlRunner.class), mock(CodeCollectionLog.class), mock(CodeCollectionRepository.class),
                mock(AccessShapingService.class), mock(UniverseService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));

        assertThatThrownBy(() -> service.collect(1L, "curator"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        verify(collected, never()).deleteByCollectionId(any());
    }

    private static SqlExecutor proxyExecutorReturning(boolean cut) {
        ProxyService proxy = mock(ProxyService.class);
        when(proxy.executeQuery(any(), anyString(), any(), any(), any()))
                .thenReturn(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)),
                        new ArrayList<>(List.<Object[]>of(new Object[]{1}, new Object[]{2})), cut));
        return new SqlExecutor(mock(JdbcTemplateResolver.class), mock(BigQueryService.class), mock(SalesforceService.class), proxy,
                JdbcSubjectSessions.off(), 0);
    }

    private static SqlExecutor.RowBatchHandler collecting(List<Object[]> into) {
        return new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
                into.addAll(batch);
            }
        };
    }

    @Test
    void cutItemGoesOutLazyWithHasMoreEvenWhenItsRowsFitInline() {
        Nl2sqlResultRefBuilder builder = new Nl2sqlResultRefBuilder(
                new DownloadLinkSigner(new byte[32], Clock.systemUTC()), new PublicBaseUrl(""));
        ReflectionTestUtils.setField(builder, "thresholdRows", 1000);
        ReflectionTestUtils.setField(builder, "defaultPageSize", 1000);
        Nl2sqlSqlItem cut = item(0, true);
        Nl2sqlSqlItem whole = item(1, false);
        Nl2sqlResponse response = Nl2sqlResponse.builder().workflowId("wf-cut")
                .sqls(new ArrayList<>(List.of(cut, whole))).build();

        builder.apply(response);

        assertThat(cut.getResult().rows()).isNull();
        assertThat(cut.getResult().ref().href()).isEqualTo("/workflow/wf-cut/sqls/0/rows");
        assertThat(cut.getResult().rowCount()).isEqualTo(2);
        assertThat(cut.getResult().hasMore()).isTrue();
        assertThat(whole.getResult().rows()).hasSize(2);
        assertThat(whole.getResult().hasMore()).isFalse();
    }

    private static Nl2sqlSqlItem item(int index, boolean more) {
        List<Object[]> rows = new ArrayList<>(List.<Object[]>of(new Object[]{1}, new Object[]{2}));
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .carrier(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), rows, more))
                .rowCount(2).rowsStored(true).more(more).build();
    }
}
