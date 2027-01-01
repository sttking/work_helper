package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 결과 저장소 창 밖의 행을 <b>실제 DB Source 에서</b> 다시 읽는 경로. 저장된 문장이 편집기와 같은
 *          관문(Semantic Layer·SELECT-only·셰이핑)을 다시 지나 실제 JDBC 드라이버로 실행되고, offset 을 드라이버에서
 *          건너뛰어 그 구간만 돌아오는지를 실물로 왕복한다. DuckDB 는 임베디드라 컨테이너 없이 파일 하나로 선다.
 *
 * <p>첫 page 는 저장본이어야 한다 — 저장본 행을 DB 와 다른 값으로 심어, 어느 page 가 어디서 왔는지 값으로 가린다.
 *
 * Rule: NR-C18, NR-I16, NR-I17
 */
class StoredResultRereadBoundaryTest extends BaseIntegrationTest {

    private static final int TOTAL = 2_500;
    private static final String OWNER = "u-reread-owner";
    private static final List<ColumnHeader> N_COLS = List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @TempDir
    static Path dir;
    private static Path dbFile;

    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private SemanticTableRepository semanticTableRepository;
    @Autowired private SemanticColumnRepository semanticColumnRepository;
    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private Nl2sqlResultRowsService rows;
    @Autowired private WorkflowRepository workflowRepository;

    private Long bindingId;

    @BeforeAll
    static void createSource() throws Exception {
        dbFile = dir.resolve("reread.duckdb");
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + dbFile);
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE t AS SELECT CAST(range AS INTEGER) AS n FROM range(" + TOTAL + ")");
        }
    }

    @BeforeEach
    void bindSource() {
        DbSource connection = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.DUCKDB)
                .connectionType(ConnectionType.JDBC)
                .databaseName(dbFile.toString())
                .status("ACTIVE")
                .build());
        Universe universe = universeRepository.save(Universe.builder().name("reread-universe").build());
        // 운영의 Universe 는 main 을 늘 든다 — 없으면 셰이핑이 규칙을 못 읽어 fail-closed 로 막는다.
        LayerVersion main = layerVersionRepository.save(LayerVersion.builder()
                .universeId(universe.getUniverseId())
                .version(1)
                .message("main")
                .branchName(LayerVersion.MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("system")
                .build());
        bindingId = universeSourceRepository.save(UniverseSource.builder()
                .universeId(universe.getUniverseId())
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(connection.getId())
                .build()).getUniverseSourceId();
        // 저장된 문장이 읽는 테이블은 semantic schema 에 있다 — 없으면 다시 읽기가 semantic schema 밖으로 거부된다.
        Long tableId = semanticTableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(bindingId).name("t").tableName("t").build())
                .getTableId();
        semanticColumnRepository.save(SemanticColumn.builder()
                .versionId(main.getVersionId()).tableId(tableId).name("n").column("n").type("integer")
                .visibility(ColumnVisibility.INCLUDED).build());
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void pagesBeyondTheFirstAreReadAgainFromTheSourceAtTheirOffset() {
        String workflowId = seed("wf-reread-pages");

        Nl2sqlResultPageDto first = rows.page(workflowId, 0, 0, 1_000);
        Nl2sqlResultPageDto second = rows.page(workflowId, 0, 1_000, 1_000);
        Nl2sqlResultPageDto last = rows.page(workflowId, 0, 2_400, 1_000);

        // 첫 page 는 저장본 — 심어 둔 음수
        assertThat(first.getRequeriedAt()).isNull();
        assertThat(values(first.getRows()).get(0)).isEqualTo(-1);
        // 그 뒤는 DB 에서 그 구간만
        assertThat(second.getRequeriedAt()).isNotNull();
        assertThat(values(second.getRows())).hasSize(1_000).startsWith(1_000, 1_001).endsWith(1_999);
        assertThat(values(last.getRows())).hasSize(100).startsWith(2_400).endsWith(2_499);
        assertThat(last.getRowCount()).isEqualTo(TOTAL);
    }

    @Test
    void downloadingEveryRowReadsTheWholeStatementOnce() {
        String workflowId = seed("wf-reread-csv");
        List<Object[]> streamed = new ArrayList<>();

        rows.allRows(workflowId, 0).stream(columns -> { }, streamed::addAll);

        assertThat(values(streamed)).hasSize(TOTAL).startsWith(0, 1).endsWith(TOTAL - 1);
    }

    @Test
    void consumersThatNeedEveryRowGetThemUnmasked() {
        String workflowId = seed("wf-reread-all");

        SqlResult all = rows.readAllRows(workflowId, 0, OWNER, null);

        assertThat(values(all.rows())).hasSize(TOTAL).endsWith(TOTAL - 1);
    }

    private String seed(String workflowId) {
        List<Object[]> data = new ArrayList<>(TOTAL);
        for (int n = 0; n < TOTAL; n++) {
            data.add(new Object[]{-(n + 1)});
        }
        QueryResult item = new QueryResult("SELECT n FROM t ORDER BY n", List.of(), new SqlResult(N_COLS, data));
        item.setExecIndex(0);
        item.setUniverseSourceId(bindingId);
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).userId(OWNER)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storage.saveItem(workflowId, OWNER, item);
        storage.finalizeTurn(workflowId, OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        return workflowId;
    }

    private static List<Integer> values(List<Object[]> page) {
        List<Integer> out = new ArrayList<>(page.size());
        for (Object[] row : page) {
            out.add(((Number) row[0]).intValue());
        }
        return out;
    }
}
