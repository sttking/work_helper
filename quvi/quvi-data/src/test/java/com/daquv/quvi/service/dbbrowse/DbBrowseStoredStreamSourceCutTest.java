package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-02: 저장 문장의 행을 전부 흘리는 읽기가 소스(PROXY gateway)의 "앞 행만 줬다" 를 버려, 받은
 * 앞 행이 전체처럼 나갔다. 다시 읽은 결과를 소스가 끊었으면 그 읽기는 끊긴 결과를 전체로 두지 않고 거부한다. 한 페이지만 읽는 길은
 * 끊김을 값으로 돌려줘 호출자가 "더 있음" 으로 쓴다.
 *
 * Rule: NR-C18, PX-C14
 */
class DbBrowseStoredStreamSourceCutTest {

    private static final String SQL = "SELECT n FROM t";

    @Test
    void streamingEveryRowRefusesAResultTheSourceCut() {
        DbBrowseService.StoredStatement statement = statementWhereSourceCut(true);

        assertThatThrownBy(() -> statement.stream(sink()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
    }

    @Test
    void streamingEveryRowOfAWholeResultIsNotRefused() {
        DbBrowseService.StoredStatement statement = statementWhereSourceCut(false);

        statement.stream(sink());
    }

    @Test
    void readingOnePageReportsTheCutAsMore() {
        DbBrowseService.StoredStatement statement = statementWhereSourceCut(true);

        assertThat(statement.read(0, 10, sink())).isTrue();
    }

    private static DbBrowseService.StoredStatement statementWhereSourceCut(boolean cut) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenReturn(cut);
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        DbSource proxy = DbSource.builder().id(7L).connectionType(ConnectionType.PROXY).dbType(DbType.POSTGRESQL)
                .databaseName("db").build();

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class))
                .prepareStoredStatement(proxy, "u-reader", SQL, null, false);
    }

    private static SqlExecutor.RowBatchHandler sink() {
        return new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
            }
        };
    }
}
