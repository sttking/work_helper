package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-06-16 한 loop 의 다중 spill cross-execution clobber (PR #705 회귀).
 *          앞선 성공 spill(exec#0)의 행을 뒤 spill(exec#1)이 store 에서 지운 뒤 실패하면 exec#0 결과가
 *          exec#1 의 garbage 를 서빙하던 silent 오답. flat {@code row:N} + workflow 전체 delete 가 원인이었고
 *          항목마다 {@code exec:<i>:} 이름공간으로 닫았다. 본 클래스는 그 이름공간 격리와, 항목 번호가 곧 행
 *          경로의 번호이자 이름공간 번호라는 것을 잠근다.
 *
 * Purpose: invariant — spill 은 행을 쓰기 전에 부모 결과 행을 세운다 — 도중에 죽은 turn 의 행도 부모에서 출발하는 정리가 찾는다.
 *
 * Purpose: invariant — 결과 행·열을 직렬화하지 못하면 빈 값으로 대신 저장하지 않고 저장을 실패시킨다.
 *
 * Rule: DL-I5, NR-I5, NR-I14
 */
class Nl2sqlStreamingResultStorageTest extends BaseIntegrationTest {

    private static final List<ColumnHeader> TAG_COLS =
            List.of(new ColumnHeader("tag", ColumnType.VARCHAR));
    private static final List<ColumnHeader> N_COLS =
            List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @Autowired
    private Nl2sqlResultRepository nl2sqlResultRepository;

    @Autowired
    private Nl2sqlResultStorageService storageService;

    @Autowired
    private Nl2sqlResultRowStore rowStore;

    @Autowired
    private WorkflowRepository workflowRepository;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    /**
     * 한 loop 가 ExecuteSql 을 거듭 돌 때: exec#0 가 대량 결과를 spill 하고, 이후 exec#1 이 overflow 로 부분 적재한 뒤 실패. exec#0 을 읽으면
     * exec#0 의 행 그대로여야 하고, 실패한 exec#1 은 행을 남기지 않는다.
     */
    @Test
    void laterFailedSpillDoesNotClobberEarlierItem() {
        String workflowId = "wf-clobber-incident";
        String userId = "u-clobber";

        List<Object[]> exec0Rows = List.of(
                new Object[]{"a0"}, new Object[]{"a1"}, new Object[]{"a2"});
        spill(workflowId, userId, 0, TAG_COLS, exec0Rows);
        QueryResult exec0 = lazyItem(0, "SELECT tag FROM t", exec0Rows.size());
        storageService.saveItem(workflowId, userId, exec0);

        spill(workflowId, userId, 1, TAG_COLS, List.of(new Object[]{"GARBAGE"}, new Object[]{"GARBAGE2"}));
        QueryResult exec1 = new QueryResult("SELECT tag FROM big", List.of());
        exec1.setExecIndex(1);
        exec1.setErrorCode("SQL_EXECUTION_ERROR");
        exec1.setErrorMessage("boom");
        storageService.saveItem(workflowId, userId, exec1);

        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord("답변", List.of(), List.of(exec0, exec1)));

        SqlResult all = storageService.readAllRows(workflowId, 0);
        assertThat(columnValues(all, "tag")).containsExactly("a0", "a1", "a2");
        assertThat(storedRows(workflowId, 1)).isEmpty();

        authAsMaster(workflowId, userId);
        Nl2sqlResultPageDto page = storageService.getPage(workflowId, 0, 0, 100);
        assertThat(page.getRowCount()).isEqualTo(3);
        assertThat(page.getRows()).extracting(r -> r[0]).containsExactly("a0", "a1", "a2");
        assertThat(storageService.findPage(workflowId, 1, 0, 100)).isEmpty();
    }

    /** 직렬화에 실패한 행은 빈 행으로 저장되지 않고 저장 자체가 실패한다 — 행 수만 세어진 빈 행이 page·재생에 섞이던 것. */
    @Test
    void unserializableRowFailsTheSaveInsteadOfStoringAnEmptyRow() {
        String workflowId = "wf-unserializable-row";
        String userId = "u-unserializable";
        List<Object[]> rows = List.of(new Object[]{"ok"}, new Object[]{new Unserializable()});

        storageService.beginStreamingResult(workflowId, userId, 0);
        assertThatThrownBy(() -> storageService.appendStreamingRows(workflowId, 0, 0, rows))
                .isInstanceOf(IllegalStateException.class);

        QueryResult item = new QueryResult("SELECT tag FROM t", List.of());
        item.setExecIndex(1);
        item.setResult(new SqlResult(TAG_COLS, rows));
        assertThatThrownBy(() -> storageService.saveItem(workflowId, userId, item))
                .isInstanceOf(IllegalStateException.class);
        assertThat(item.isPersisted()).isFalse();
        assertThat(storedRows(workflowId, 0)).isEmpty();
        assertThat(storedRows(workflowId, 1)).isEmpty();
    }

    private static final class Unserializable {
        public String getValue() {
            throw new UnsupportedOperationException("not serializable");
        }
    }

    /** streaming write → 확정 → page/전량 read 왕복. batch 경계·numeric 순서(row:9 vs row:10)·페이지네이션. */
    @Test
    void streamedResultRoundTripPreservesOrderAndPagination() {
        String workflowId = "wf-stream-roundtrip";
        String userId = "u-stream";

        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            rows.add(new Object[]{i});
        }
        storageService.beginStreamingResult(workflowId, userId, 0);
        storageService.saveStreamingHeader(workflowId, 0, N_COLS);
        storageService.appendStreamingRows(workflowId, 0, 0, rows.subList(0, 7));
        storageService.appendStreamingRows(workflowId, 0, 7, rows.subList(7, 12));
        QueryResult item = lazyItem(0, "SELECT n FROM t", rows.size());
        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));

        SqlResult all = storageService.readAllRows(workflowId, 0);
        assertThat(all.rowCount()).isEqualTo(12);
        for (int i = 0; i < 12; i++) {
            assertThat(((Number) all.rows().get(i)[0]).intValue()).isEqualTo(i);
        }

        authAsMaster(workflowId, userId);
        Nl2sqlResultPageDto p0 = storageService.getPage(workflowId, 0, 0, 5);
        Nl2sqlResultPageDto p2 = storageService.getPage(workflowId, 0, 10, 5);
        assertThat(p0.getRows()).hasSize(5);
        assertThat(((Number) p0.getRows().get(0)[0]).intValue()).isEqualTo(0);
        assertThat(p2.getRows()).hasSize(2);
        assertThat(((Number) p2.getRows().get(0)[0]).intValue()).isEqualTo(10);
        assertThat(p2.getRowCount()).isEqualTo(12);
    }

    /**
     * 항목 번호 = 행 경로의 번호 = {@code exec:<i>} 이름공간. 실패한 시도가 앞에 있어도 번호를 다시 매기지 않고,
     * {@code exec:1:} 이 {@code exec:10:} 을 짚지 않는다(':' 구분).
     */
    @Test
    void itemIndexIsTheRowPathIndexAndTheNamespace() {
        String workflowId = "wf-index-namespace";
        String userId = "u-index";
        List<QueryResult> items = new ArrayList<>();
        for (int i = 0; i <= 10; i++) {
            QueryResult item;
            if (i == 0) {
                item = new QueryResult("SELECT broken", List.of());
                item.setErrorCode("compile_failed");
                item.setErrorMessage("syntax");
            } else {
                item = new QueryResult("SELECT '" + i + "'", List.of(),
                        new SqlResult(TAG_COLS, List.<Object[]>of(new Object[]{"v" + i})));
            }
            item.setExecIndex(i);
            storageService.saveItem(workflowId, userId, item);
            items.add(item);
        }
        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), items));

        authAsMaster(workflowId, userId);
        Nl2sqlResultPageDto page1 = storageService.getPage(workflowId, 1, 0, 100);
        Nl2sqlResultPageDto page10 = storageService.getPage(workflowId, 10, 0, 100);
        assertThat(page1.getIndex()).isEqualTo(1);
        assertThat(page1.getRows()).extracting(r -> r[0]).containsExactly("v1");
        assertThat(page10.getIndex()).isEqualTo(10);
        assertThat(page10.getRows()).extracting(r -> r[0]).containsExactly("v10");
        assertThat(storageService.readExecutableSql(workflowId, 10)).isEqualTo("SELECT '10'");
        assertThat(storedRows(workflowId, 1)).hasSize(1);
        assertThat(storageService.findPage(workflowId, 0, 0, 100)).isEmpty();
    }

    /**
     * 되물음 재개는 같은 workflowId 를 두 번 확정한다. 두 번째 확정의 항목은 checkpoint 에서 복원된 것이라 행이
     * 원본과 다를 수 있다(소수·날짜가 둥글려진다) — 이미 저장된 항목의 행은 다시 쓰지 않아 첫 저장이 남는다.
     */
    @Test
    void secondFinalizeDoesNotOverwriteStoredRows() {
        String workflowId = "wf-finalize-twice";
        String userId = "u-twice";
        QueryResult item = new QueryResult("SELECT tag FROM t", List.of(),
                new SqlResult(TAG_COLS, List.<Object[]>of(new Object[]{"exact"})));
        item.setExecIndex(0);
        storageService.saveItem(workflowId, userId, item);
        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord("어느 달?", List.of(), List.of(item)));

        item.setResult(new SqlResult(TAG_COLS, List.<Object[]>of(new Object[]{"restored-from-checkpoint"})));
        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord("답", List.of(), List.of(item)));

        assertThat(storageService.readAllRows(workflowId, 0).rows().get(0)[0]).isEqualTo("exact");
    }

    private void spill(String workflowId, String userId, int index, List<ColumnHeader> cols, List<Object[]> rows) {
        storageService.beginStreamingResult(workflowId, userId, index);
        storageService.saveStreamingHeader(workflowId, index, cols);
        storageService.appendStreamingRows(workflowId, index, 0, rows);
    }

    private static QueryResult lazyItem(int index, String sql, int totalRows) {
        QueryResult item = new QueryResult(sql, List.of());
        item.setExecIndex(index);
        item.setLazyStored(true);
        item.setTotalRowCount(totalRows);
        return item;
    }

    private List<String> storedRows(String workflowId, int execIndex) {
        return rowStore.read(workflowId, execIndex, 0, 10_000);
    }

    private static List<Object> columnValues(SqlResult result, String columnName) {
        int idx = result.indexOf(columnName);
        List<Object> out = new ArrayList<>(result.rowCount());
        for (Object[] row : result.rows()) {
            out.add(idx >= 0 && row != null && idx < row.length ? row[idx] : null);
        }
        return out;
    }

    // 행은 결과 기록이 아니라 turn 을 보고 연다 — 그 turn 을 물은 사람으로 선다.
    private void authAsMaster(String workflowId, String userId) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).userId(userId)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        UserFixtures.setAuthentication(UserFixtures.createUser(userId), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @Test
    void aSpillMakesItsParentResultBeforeAnyRow_soATurnThatDiesMidSpillLeavesNoOrphan() {
        String workflowId = "wf-spill-parent";

        spill(workflowId, "u-parent", 0, TAG_COLS, List.<Object[]>of(new Object[]{"r0"}));

        assertThat(nl2sqlResultRepository.findByWorkflowId(workflowId))
                .hasValueSatisfying(r -> assertThat(r.getUserId()).isEqualTo("u-parent"));
    }
}
