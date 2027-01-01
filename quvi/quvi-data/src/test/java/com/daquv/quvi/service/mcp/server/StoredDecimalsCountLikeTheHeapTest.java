package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 저장소에서 다시 읽은 DECIMAL 칸은 저장할 때 든 그대로의 소수다. 창 안의 항목은 저장본을, 창을
 * 넘는 항목은 문장을 다시 읽은 행(드라이버의 BigDecimal)을 받으므로, 저장본이 double 로 돌아오면 같은 답의 합·page 가 행
 * 수에 따라 달라진다 — {@code 0.10} 열 개의 합이 {@code 1.00} 이 아니라 {@code 0.9999999999999999} 가 되고, page 는
 * {@code 0.1} 을 보인다.
 *
 * Rule: NR-I9, NR-I17
 */
class StoredDecimalsCountLikeTheHeapTest extends BaseIntegrationTest {

    private static final String OWNER = "u-stored-decimals";
    private static final int ROWS = 10;
    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("branch", ColumnType.VARCHAR),
            new ColumnHeader("rate", ColumnType.DECIMAL, 5, 2));

    @Autowired
    private Nl2sqlResultStorageService storage;
    @Autowired
    private Nl2sqlResultRowsService rows;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private WorkflowRepository workflowRepository;

    private String workflowId;

    @BeforeEach
    void seed() {
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
        List<Object[]> data = new ArrayList<>();
        for (int i = 1; i <= ROWS; i++) {
            data.add(new Object[]{"branch-" + i, new BigDecimal("0.10")});
        }
        QueryResult item = new QueryResult("SELECT branch, rate FROM t", List.of(), new SqlResult(COLUMNS, data));
        item.setExecIndex(0);
        // DB Source 자리가 있는 항목 — 다시 돌릴 수 있어 창을 넘으면 문장을 다시 읽는다. 열 행은 창 안이라 저장본이다.
        item.setUniverseSourceId(1L);
        workflowId = "wf-stored-decimals";
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).userId(OWNER)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storage.saveItem(workflowId, OWNER, item);
        storage.finalizeTurn(workflowId, OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theStoredPageAndTheDownloadStreamCarryTheDecimalAsWritten() throws Exception {
        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 0, 100);
        List<Object[]> streamed = new ArrayList<>();
        rows.allRows(workflowId, 0).stream(header -> { }, streamed::addAll);

        assertThat(page.getRequeriedAt()).isNull();
        assertThat(page.getRows()).hasSize(ROWS);
        assertThat(streamed).hasSize(ROWS);
        for (int r = 0; r < ROWS; r++) {
            assertThat(page.getRows().get(r)[1]).isInstanceOf(BigDecimal.class).hasToString("0.10");
            assertThat(streamed.get(r)[1]).isInstanceOf(BigDecimal.class).hasToString("0.10");
        }
        assertThat(objectMapper.writeValueAsString(page.getRows().get(0))).isEqualTo("[\"branch-1\",0.10]");
    }
}
