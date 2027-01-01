package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AppliedRewrite;
import com.daquv.quvi.service.sl.codemapping.CodeMappingLoader;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident (2026-08-27) — 대화가 만든 '과정 SQL' 을 편집기에서 그대로 돌리면 실패했다.
 * 최종 SQL 은 semantic layer 로 이름이 풀려(실테이블 · dataset/schema 한정) 나가는데 편집기 실행
 * 경로에는 그 관문이 없어, DB 가 한정 없는 이름을 거부했다.
 *
 * <p>잠그는 주장 둘:
 * <ol>
 *   <li><b>편집기가 DB 로 보내는 것은 사용자가 쓴 문장이 아니라 후처리를 마친 문장이다.</b></li>
 *   <li><b>관문이 거부하면 DB 라운드트립이 없다</b> — 다른 소스로 나간 문장은 DB 가 틀렸다고
 *       답해 주지 않는다.</li>
 *   <li><b>편집기 결과도 코드가 아니라 라벨로 온다</b> — 같은 문장이 답 표에서는 라벨, 편집기에서는 코드로 보이면
 *       안 된다.</li>
 * </ol>
 *
 * <p>협력자는 흉내내되 <b>단언은 값의 흐름</b>이다 — 어느 문장이 실행에 도착했는지가 요점이라
 * 호출 여부를 세는 것으로는 이 버그가 안 잡힌다.
 *
 * Rule: SX-I2, CM-I11
 */
class DbBrowseEditorNameResolutionTest {

    private static final String AUTHORED = "SELECT * FROM Orders";
    private static final String RESOLVED = "SELECT * FROM sales.T002M235";

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .databaseName("db")
            .build();

    /** 실행에 도착한 SQL 을 기록하는 관문. */
    private record Gates(DbBrowseService service, AtomicReference<String> executed) {
    }

    private static SemanticSqlGateway.Rewritten rewritten(String sql, String rejectReason,
            List<AppliedRewrite> names) {
        return new SemanticSqlGateway.Rewritten(sql, rejectReason, List.of(), names,
                java.util.Map.of(), java.util.Map.of(), Set.of(), null, null, null);
    }

    private static SemanticSqlGateway.Executable executable(String sql) {
        return new SemanticSqlGateway.Executable(ExecutableSqlFixtures.of(sql), null, false, null,
                List.of(), false, false, List.of(), List.of(), List.of(), Set.of(), sql, List.of());
    }

    private static Gates gates() {
        return gates(rewritten(RESOLVED, null,
                List.of(new AppliedRewrite("TABLE", "Orders", "sales.T002M235", null))));
    }

    private static Gates gates(SemanticSqlGateway.Rewritten gateAnswer) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any()))
                .thenReturn(Optional.of(CONNECTION));

        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(gateAnswer);
        when(semantic.toExecutable(any(), any()))
                .thenAnswer(inv -> executable(
                        ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));

        AtomicReference<String> executed = new AtomicReference<>();
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    executed.set(inv.getArgument(0).toString());
                    return false;
                });

        DbBrowseService service = new DbBrowseService(connections,
                mock(UniverseSourceViewService.class), mock(SettingService.class),
                mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class), mock(ReverseCodeMappingApplier.class));
        return new Gates(service, executed);
    }

    @Test
    @DisplayName("편집기가 실행하는 것은 후처리를 마친 문장이다 — 사용자가 쓴 model 이름이 아니라")
    void executesTheResolvedStatement() {
        Gates gates = gates();

        SqlQueryResultDto result = gates.service().query("user", null, AUTHORED, 100);

        assertThat(gates.executed().get()).contains(RESOLVED);
        // 화면이 "내가 쓴 것과 다른 것이 돌았다" 를 설명할 재료가 응답에 실린다.
        assertThat(result.resolvedNames())
                .extracting(SqlQueryResultDto.ResolvedName::from, SqlQueryResultDto.ResolvedName::to)
                .containsExactly(tuple("Orders", "sales.T002M235"));
    }

    @Test
    @DisplayName("관문이 거부하면 실행하지 않는다 — 다른 소스로 나간 문장은 DB 가 틀렸다고 답해 주지 않는다")
    void refusesWithoutExecutingWhenTheGateRejects() {
        Gates gates = gates(rewritten(null,
                "이 조회가 가리키는 테이블은 지금 연결된 DB Source 에 없습니다.", List.of()));

        assertThatThrownBy(() -> gates.service().query("user", null, AUTHORED, 100))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("지금 연결된 DB Source 에 없습니다");
        assertThat(gates.executed().get()).as("DB 라운드트립이 없어야 한다").isNull();
    }

    @Test
    @DisplayName("편집기 결과의 코드 컬럼은 라벨로 되돌아온다 — 답 표와 같은 문장이 같은 값을 보인다")
    void editorResultIsReverseMappedToLabels() {
        CodeMappingService codeMappings = mock(CodeMappingService.class);
        Map<String, String> gender = new LinkedHashMap<>();
        gender.put("01", "남성");
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put("gender", gender);
        when(codeMappings.loadReversedCodeMappingsByVersion(9L)).thenReturn(reverse);

        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(rewritten(RESOLVED, null, List.of()));
        when(semantic.toExecutable(any(), any())).thenAnswer(inv -> executable(
                ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        when(semantic.resolveVersionId(any())).thenReturn(9L);
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("gender", ColumnType.VARCHAR)));
            List<Object[]> batch = new ArrayList<>();
            batch.add(new Object[]{"01"});
            handler.onBatch(batch);
            return false;
        });
        DbBrowseService service = new DbBrowseService(connections,
                mock(UniverseSourceViewService.class), mock(SettingService.class),
                mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class),
                new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappings),
                        mock(JoinAdjacencyIndexLoader.class)));

        SqlQueryResultDto result = service.query("user", null, AUTHORED, 100);

        assertThat(result.rows()).extracting(row -> row[0]).containsExactly("남성");
    }
}
