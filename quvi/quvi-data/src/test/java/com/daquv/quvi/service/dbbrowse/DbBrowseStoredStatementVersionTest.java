package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 NL2SQL 문장을 다시 읽을 때 셰이핑(Access Rule)과 Code Mapping 역매핑은 <b>호출자가 넘긴
 *          Semantic Layer version</b> 으로 돈다. 넘기지 않으면(사람이 여는 page·내려받기) 관문이 연결의 Universe main 으로
 *          푼다.
 *
 * <p>왜: eval 는 gold 를 테스트를 돌린 version(Branch)으로 셰이핑하고 pred 의 창 안 행도 그 version 으로 저장된다.
 * 창 밖 행만 main 으로 다시 읽으면, Branch에서 Access Rule·Code Mapping 을 만진 케이스가 <b>행 수가 창을 넘을 때만</b>
 * 실패한다 — SQL 도 Semantic Layer 도 멀쩡해 보여 원인을 찾기 어렵다.
 *
 * <p>version 을 지목하지 않은 요청(편집기·다시 읽기)은 main 을 한 번만 풀어 관문(정방향)과 역매핑이 같은 값을 받는다 —
 * 각자 풀면 그 사이 main commit 이 둘을 가른다.
 *
 * <p>단언은 값의 흐름이다 — 관문과 역매핑에 어느 version 이 도착했는지.
 */
class DbBrowseStoredStatementVersionTest {

    private static final long MAIN = 1L;
    private static final long BRANCH = 42L;
    private static final String USER = "u-grader";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final List<Long> gatedVersions = new ArrayList<>();
    private final SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
    private final ReverseCodeMappingApplier reverse = mock(ReverseCodeMappingApplier.class);
    private final DbBrowseService service = service();

    @Test
    void rereadForATurnShapesAndRelabelsWithThatTurnsVersion() {
        service.readStoredStatement(CONNECTION, USER, "SELECT n FROM t", BRANCH, 1_000, 10, false, sink());

        assertThat(gatedVersions).containsExactly(BRANCH);
        verify(reverse).newBatchMapper(eq(USER), eq(BRANCH), any());
    }

    @Test
    void rereadWithoutAVersionFallsToTheUniverseMain() {
        service.readStoredStatement(CONNECTION, USER, "SELECT n FROM t", null, 1_000, 10, true, sink());

        assertThat(gatedVersions).containsExactly(MAIN);
        verify(reverse).newBatchMapper(eq(USER), eq(MAIN), any());
    }

    @Test
    void rereadAndEditorResolveMainOnceSoAMainCommitCannotSplitForwardFromReverse() {
        // 호출마다 main 이 새 version 으로 넘어가는 관문 — 두 번 풀면 정방향과 역방향이 갈린다.
        AtomicLong main = new AtomicLong(MAIN);
        doAnswer(inv -> {
            Long requested = ((SemanticSqlRequest) inv.getArgument(0)).versionId();
            return requested != null ? requested : main.incrementAndGet();
        }).when(semantic).resolveVersionId(any());

        service.readStoredStatement(CONNECTION, USER, "SELECT n FROM t", null, 1_000, 10, true, sink());
        service.query(USER, 3L, "SELECT n FROM t", 10);

        assertThat(gatedVersions).containsExactly(2L, 3L);
        verify(reverse).newBatchMapper(eq(USER), eq(2L), any());
        verify(reverse).newBatchMapper(eq(USER), eq(3L), any());
    }

    private DbBrowseService service() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        when(semantic.rewrite(any())).thenAnswer(inv -> {
            gatedVersions.add(((SemanticSqlRequest) inv.getArgument(0)).versionId());
            return ExecutableSqlFixtures.rewritten("SELECT n FROM t");
        });
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable("SELECT n FROM t"));
        // 관문의 실제 규칙 — 지목된 version 이 있으면 그것, 없으면 main.
        when(semantic.resolveVersionId(any())).thenAnswer(inv -> {
            Long requested = ((SemanticSqlRequest) inv.getArgument(0)).versionId();
            return requested != null ? requested : MAIN;
        });

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenReturn(false);

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping, reverse);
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
