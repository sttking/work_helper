package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-09-28, 엑셀 첨부로 채팅에서는 잘 나온 월별 데이터를 보고서에 추가하고 수정을
 * 요청하자 agent 가 "데이터가 없다" 고 답했다. 보고서 수정이 그 SQL 을 첨부 표 목록 없이 다시 돌려 고객
 * DB 로 보냈고, 없는 표라 실패해 빈 데이터가 됐다.
 *
 * <p>첨부 표 dataset 은 출처 turn 의 행을 쓰되, 그 판정은 소유자·문장까지 맞아야 선다.
 *
 */
class AttachmentDatasetUsesTurnRowsTest {

    private static final String OWNER = "attach-owner";
    private static final String TURN = "wf-attach";
    private static final String SQL = "SELECT month, output FROM steel_upload ORDER BY month";

    private final Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
    private final ReportAttachmentRows attachmentRows = new ReportAttachmentRows(storage);
    private final SqlResult turnRows = new SqlResult(
            List.of(new ColumnHeader("month", ColumnType.VARCHAR), new ColumnHeader("output", ColumnType.BIGINT)),
            List.<Object[]>of(new Object[]{"2026-08", 1200L}));

    @BeforeEach
    void turn() {
        when(storage.readItemMeta(TURN, 2)).thenReturn(meta(true));
        when(storage.isOwnedBy(TURN, OWNER)).thenReturn(true);
        when(storage.readExecutableSql(TURN, 2)).thenReturn(SQL);
        when(storage.readAllRows(TURN, 2)).thenReturn(turnRows);
        when(storage.readDisplayPlan(TURN, 2, true)).thenReturn(Map.of());
        when(storage.readDisplayPlan(TURN, 2, false)).thenReturn(Map.of());
    }

    @Test
    @DisplayName("첨부 표만 읽은 항목의 그 문장이면 SQL 을 돌리지 않고 turn 의 행을 쓴다 — 포매터가 바꾼 공백·대소문자는 같은 문장이다")
    void attachmentDataset_isServedFromTurn() {
        DatasetInfo ds = dataset("select month, output\n  from steel_upload\n order by month;");

        Optional<FederationQueryExecutor.ShapedExecution> exec = attachmentRows.executionFor(ds, OWNER);

        assertThat(exec).isPresent();
        assertThat(exec.get().rows().rowCount()).isEqualTo(1);
        assertThat(exec.get().rows().rows().get(0)[1]).isEqualTo(1200L);
    }

    @Test
    @DisplayName("chip SQL 을 고쳤으면 출처 좌표가 남아 있어도 첨부 행을 내지 않는다 — 옛 행이 조용히 나가면 안 된다")
    void editedSql_isNotServedFromTurn() {
        DatasetInfo ds = dataset("SELECT month, output * 2 AS output FROM steel_upload ORDER BY month");

        assertThat(attachmentRows.executionFor(ds, OWNER)).isEmpty();
    }

    @Test
    @DisplayName("남의 turn 을 가리키면 첨부로 판정하지 않는다 — 보고서 소유자의 turn 이어야 한다")
    void otherOwnersTurn_isNotServed() {
        assertThat(attachmentRows.isAttachment(dataset(SQL), "someone-else")).isFalse();
    }

    @Test
    @DisplayName("DB 에서 돈 항목은 첨부가 아니다 — 평소대로 SQL 을 다시 돌린다")
    void databaseItem_isNotAttachment() {
        when(storage.readItemMeta(TURN, 2)).thenReturn(meta(false));

        assertThat(attachmentRows.isAttachment(dataset(SQL), OWNER)).isFalse();
    }

    @Test
    @DisplayName("출처 turn 을 읽지 못하면 \"첨부 아님\" 으로 접지 않는다 — 호출자가 그 문장을 고객 DB 로 돌리게 된다")
    void unreadableTurn_isNotFoldedIntoNotAttachment() {
        when(storage.isOwnedBy(TURN, OWNER)).thenThrow(new IllegalStateException("text_store timeout"));

        assertThatThrownBy(() -> attachmentRows.isAttachment(dataset(SQL), OWNER))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> attachmentRows.executionFor(dataset(SQL), OWNER))
                .isInstanceOf(IllegalStateException.class);
    }

    private static DatasetInfo dataset(String sql) {
        DatasetInfo ds = new DatasetInfo();
        ds.setSqlQuery(sql);
        ds.setSourceWorkflowId(TURN);
        ds.setSourceIndex(2);
        return ds;
    }

    private static Nl2sqlResultStorageService.ItemMeta meta(boolean attachment) {
        return new Nl2sqlResultStorageService.ItemMeta(null, attachment ? null : 7L, false, 12L, 1, false,
                null, null, null, null, null, attachment);
    }
}
