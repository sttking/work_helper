package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.QueryResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — AskData 로 맡긴 질문의 과정 SQL 이 Access Rule 이 걸리지 않은 보통의 질문에서 늘 에이전트 원문(Semantic Layer
 * 이름)으로 나왔다. 셰이핑 전 본문은 실행문과 다를 때만 따로 적히는데, 과정 SQL 을 읽는 쪽은 그 칸이 비면 없다고 보고 원문으로
 * 떨어졌다. 칸이 비면 실행문이 곧 셰이핑 전 본문이고, 셰이핑이 걸린 항목은 셰이핑본이 아니라 셰이핑 전 본문이 읽혀야 한다.
 */
class Nl2sqlProcessSqlStorageTest extends BaseIntegrationTest {

    private static final String AUTHORED = "SELECT ym FROM POC_PRODUCT_WIP_MONTHLY_EX";
    private static final String UNSHAPED = "SELECT ym FROM `css_daquv`.`POC_PRODUCT_WIP_MONTHLY`";
    private static final String SHAPED = UNSHAPED + " WHERE (team_cd IN ('T01'))";

    @Autowired
    private Nl2sqlResultStorageService storageService;

    @Test
    void unshapedStatementIsReadWhenNoAccessRuleApplied() {
        String workflowId = "wf-process-sql-plain";
        storageService.saveItem(workflowId, "u-process-sql", item(0, UNSHAPED, UNSHAPED));

        assertThat(storageService.readCanonicalSql(workflowId, 0)).isEqualTo(UNSHAPED);
    }

    @Test
    void shapedStatementIsNeverReadWhenAccessRuleApplied() {
        String workflowId = "wf-process-sql-shaped";
        storageService.saveItem(workflowId, "u-process-sql", item(0, SHAPED, UNSHAPED));

        assertThat(storageService.readCanonicalSql(workflowId, 0)).isEqualTo(UNSHAPED);
    }

    private static QueryResult item(int index, String executable, String unshaped) {
        QueryResult item = new QueryResult(executable, List.of());
        item.setExecIndex(index);
        item.setAuthoredSql(AUTHORED);
        item.setUnshapedSql(unshaped);
        return item;
    }
}
