package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.service.sql.SemanticSchemaRefusal;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12 Notification 조건의 [승인 요청]이 Semantic Layer 밖 table 로 거절되면 agent 에게 하는 관문 문구
 * ('Use only the tables the schema lists')가 운영자 창에 그대로 섰다 (#10206). 조건 확인의 실패 까닭은 운영자 문장이다.
 */
class NotificationConditionOutsideSemanticSchemaTextTest {

    private static final String SQL = "SELECT id FROM sales_raw";
    private static final Long BINDING = 3L;

    @Test
    void aTableOutsideTheSemanticLayerIsToldInTheScreensWords() {
        NotificationConditionRunner.Check check = runnerRefusing(new SemanticSchemaRefusal(
                SemanticSchemaRefusal.UNKNOWN_TABLE, List.of("sales_raw"), "Table 'sales_raw' is not in the semantic"
                + " schema, so the statement was not run. Use only the tables the schema lists."))
                .check("alice", SQL, BINDING, false);

        assertThat(check.failure()).contains("Semantic Layer 에 없는 table", "'sales_raw'")
                .doesNotContain("semantic schema", "Use only");
    }

    @Test
    void aColumnOutsideTheSemanticTableIsToldInTheScreensWords() {
        NotificationConditionRunner.Check check = runnerRefusing(new SemanticSchemaRefusal(
                SemanticSchemaRefusal.UNKNOWN_COLUMN, List.of("note"), "Column 'note' is not in the semantic schema"
                + " of the table it is read from, so the statement was not run. Use only the columns the table"
                + " schema lists."))
                .check("alice", SQL, BINDING, false);

        assertThat(check.failure()).contains("INCLUDED Semantic Column", "'note'")
                .doesNotContain("semantic schema", "Use only");
    }

    private static NotificationConditionRunner runnerRefusing(SemanticSchemaRefusal refusal) {
        DbSource connection = mock(DbSource.class);
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.dbSourceForTurn("alice", BINDING)).thenReturn(Optional.of(connection));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        when(executor.executeShapedStreaming(eq(SQL), eq(connection), anyString(), eq("alice"), anyInt(), any()))
                .thenThrow(new OutsideSemanticSchemaException(refusal));
        return new NotificationConditionRunner(dbSources, executor);
    }
}
