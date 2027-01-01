package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 통째로 받는 history Stream 은 이번 실행이 받지 않은 key 의 열린 행만 닫는다. 받았으나 격리한 레코드의 key 는 받은 key 라
 * 열린 행이 그대로이고, 격리한 레코드의 key 를 읽을 수 없으면 받지 않은 key 를 가릴 수 없어 하나도 닫지 않는다.
 * Rule: DP-I3
 */
class PipelineHistoryQuarantinedKeyTest {

    private static final PipelineDefinition HISTORY = PipelineRunHarness.definition(PipelineRunHarness.thresholds(
            PipelineRunHarness.stream("sales", SyncMode.HISTORY, List.of(
                    Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
                    Column.of("qty", NeutralType.INTEGER, null, null, null, null, null)), List.of("code"), null),
            1, 100.0));
    private static final String OPEN = "SELECT code || ':' || qty FROM demo.sales WHERE valid_to IS NULL ORDER BY code";

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineHistoryQuarantinedKeyTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void theOpenRowOfAQuarantinedKeyStaysWhileAKeyNotFetchedCloses() throws SQLException {
        load("{\"code\":\"a\",\"qty\":1}\n{\"code\":\"b\",\"qty\":2}\n{\"code\":\"c\",\"qty\":3}\n");

        load("{\"code\":\"a\",\"qty\":9}\n{\"code\":\"b\",\"qty\":\"many\"}\n");

        assertThat(h.rows(OPEN)).containsExactly("a:9", "b:2");
        assertThat(h.rows("SELECT code FROM demo.sales WHERE valid_to IS NOT NULL ORDER BY code"))
                .containsExactly("a", "c");
    }

    @Test
    void whileAQuarantinedKeyCannotBeReadNoKeyCountsAsNotFetched() throws SQLException {
        load("{\"code\":\"a\",\"qty\":1}\n{\"code\":\"b\",\"qty\":2}\n");

        load("{\"code\":\"a\",\"qty\":9}\n{\"code\":\"too long\",\"qty\":2}\n");
        assertThat(h.rows(OPEN)).containsExactly("a:9", "b:2");

        load("{\"code\":\"a\",\"qty\":9}\n");
        assertThat(h.rows(OPEN)).containsExactly("a:9");
    }

    private void load(String page) {
        assertThat(h.willFetch(page).run(HISTORY).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
    }
}
