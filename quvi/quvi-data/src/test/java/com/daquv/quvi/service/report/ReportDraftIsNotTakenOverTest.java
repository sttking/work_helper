package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 남이 소유한 draftId 에는 쓸 수 없다. 요청 본문이 든 draftId 로 다시 써도 그 draft 의 행은
 * 지워지지 않고 소유자도 바뀌지 않는다. 아직 아무도 안 쓴 id 와 자기 draft 에는 그대로 쓴다.
 */
class ReportDraftIsNotTakenOverTest extends BaseIntegrationTest {

    @Autowired
    private ReportDataStorageService storage;

    private static DatasetInfo dataset(String value) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("chip");
        ds.setRows(new SqlResult(List.of(new ColumnHeader("v", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{value}))), null);
        return ds;
    }

    @Test
    @DisplayName("남의 draftId 로 다시 쓰면 거절되고, 그 draft 의 행과 소유자는 그대로다")
    void anotherUsersDraftCannotBeOverwritten() {
        String draftId = "draft-owner01";
        storage.saveDatasetsByDraft(draftId, "u1", List.of(dataset("mine")));

        assertThatThrownBy(() -> storage.saveDatasetsByDraft(draftId, "u2", List.of(dataset("theirs"))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.NOT_AUTHORIZED);

        assertThat(storage.readDraftOwner(draftId)).isEqualTo("u1");
        assertThat(storage.getDatasetPageByDraft(draftId, 0, 0, 10).getRows())
                .extracting(r -> r[0]).containsExactly("mine");
    }

    @Test
    @DisplayName("자기 draft 는 다시 쓸 수 있고, 아직 아무도 안 쓴 id 는 쓴 사람의 것이 된다")
    void ownOrUnusedDraftIsWritable() {
        String draftId = "draft-owner02";
        storage.saveDatasetsByDraft(draftId, "u1", List.of(dataset("first")));
        storage.saveDatasetsByDraft(draftId, "u1", List.of(dataset("second")));

        assertThat(storage.readDraftOwner(draftId)).isEqualTo("u1");
        assertThat(storage.getDatasetPageByDraft(draftId, 0, 0, 10).getRows())
                .extracting(r -> r[0]).containsExactly("second");
    }
}
