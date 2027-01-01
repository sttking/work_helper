package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 turn 의 SQL 시퀀스를 읽는 쪽(저장 SQL 의 자립 판정)은 성공한 데이터 SQL 만
 * 본다. 실패한 시도와 Document Index 조회는 응답 목록의 항목이지만 그 turn 이 실행한 문장이 아니다. 시퀀스의 key 는
 * 목록 위치가 아니라 시도 번호다.
 *
 * Rule: FED-I17
 */
class SequenceConsumersSeeOnlySuccessfulDataSqlTest extends BaseIntegrationTest {

    private static final String USER = "u-sequence";
    private static final String FAILED = "SELECT amt FROM sales s JOIN targets t ON s.id = t.id";
    private static final String CATALOG = "SELECT name FROM __note_catalog";
    private static final String DATA_SHAPED = "SELECT amt FROM sales WHERE dept_cd = '0301'";
    private static final String DATA_UNSHAPED = "SELECT amt FROM sales";
    private static final String ASSEMBLY = "SELECT s.amt, t.goal FROM s JOIN t ON s.id = t.id";

    @Autowired
    private Nl2sqlResultStorageService storage;

    @Autowired
    private SelfStandingSqlGuard guard;

    @Test
    void storedSequencesHoldOnlySuccessfulDataSqlKeyedByAttempt() {
        String workflowId = "wf-sequence-stored";
        store(workflowId);

        assertThat(storage.readStatements(workflowId))
                .containsExactly(Map.entry(2, DATA_SHAPED), Map.entry(3, ASSEMBLY));
        assertThat(storage.readCanonicalStatements(workflowId))
                .containsExactly(Map.entry(2, DATA_UNSHAPED), Map.entry(3, ASSEMBLY));
        assertThat(storage.readDependentStatements(workflowId)).containsExactly(3);
    }

    @Test
    void aFailedAssemblyAttemptIsNotWhatTheGuardRefuses() {
        String workflowId = "wf-sequence-guard";
        store(workflowId);

        assertThatCode(() -> guard.requireSelfStanding("user1", workflowId, null, FAILED)).doesNotThrowAnyException();
        assertThatCode(() -> guard.requireSelfStanding("user1", workflowId, 0, FAILED)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireSelfStanding("user1", workflowId, 3, ASSEMBLY))
                .isInstanceOf(BusinessException.class);
    }


    private void store(String workflowId) {
        List<QueryResult> items = turn();
        for (QueryResult item : items) {
            storage.saveItem(workflowId, USER, item);
        }
        storage.finalizeTurn(workflowId, USER,
                new Nl2sqlResultStorageService.TurnRecord("답변", List.of(), items));
    }

    // [실패한 assembly, Document Index 조회, 성공한 데이터 SQL, 성공한 assembly]
    private static List<QueryResult> turn() {
        List<ColumnHeader> cols = List.of(new ColumnHeader("amt", ColumnType.VARCHAR));
        List<QueryResult> items = new ArrayList<>();

        QueryResult failed = new QueryResult(FAILED, List.of());
        failed.setExecIndex(0);
        failed.setFederationAssembly(true);
        failed.setErrorCode("assembly_failed");
        failed.setErrorMessage("boom");
        items.add(failed);

        QueryResult catalog = new QueryResult(CATALOG, List.of(), new SqlResult(cols, rows("n1")));
        catalog.setExecIndex(1);
        catalog.setDocumentIndex(true);
        items.add(catalog);

        QueryResult data = new QueryResult(DATA_SHAPED, List.of(), new SqlResult(cols, rows("10")));
        data.setExecIndex(2);
        data.setUnshapedSql(DATA_UNSHAPED);
        data.setUniverseSourceId(7L);
        items.add(data);

        QueryResult assembly = new QueryResult(ASSEMBLY, List.of(), new SqlResult(cols, rows("20")));
        assembly.setExecIndex(3);
        assembly.setFederationAssembly(true);
        items.add(assembly);
        return items;
    }

    private static List<Object[]> rows(String value) {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{value});
        return rows;
    }
}
