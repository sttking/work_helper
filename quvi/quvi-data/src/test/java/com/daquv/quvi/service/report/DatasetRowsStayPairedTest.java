package com.daquv.quvi.service.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.StoredRows;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: refactor-safety — dataset 의 앞부분과 저장소 좌표는 함께만 바뀐다. 가린 사본은 앞부분만 가리고 원본의 좌표를
 * 지키며, 단독 setter 가 없어도 wire·datasetsJson 의 rawData 는 그대로 읽힌다.
 */
class DatasetRowsStayPairedTest {

    @Test
    void aMaskedCopyKeepsTheOriginalsStoredRows() {
        DatasetInfo ds = new DatasetInfo();
        StoredRows stored = new StoredRows("rows-1", 5_000);
        ds.setRows(new SqlResult(List.of(new ColumnHeader("name", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"홍길동"}))), stored);
        ds.setOperatorMask(Map.of(0, MaskFormat.FULL));

        DatasetInfo masked = new ReportDatasetMasker(mock(UserRoleService.class))
                .forViewer(List.of(ds), true).get(0);

        assertThat(masked).isNotSameAs(ds);
        assertThat(masked.getRawData().rows().get(0)).containsExactly("***");
        assertThat(masked.getStoredRows()).isEqualTo(stored);
        assertThat(masked.totalRows()).isEqualTo(5_000);
    }

    @Test
    void rawDataStillReadsFromJsonWithoutASetter() throws Exception {
        DatasetInfo ds = JsonMappers.DEFAULT.readValue(
                "{\"label\":\"x\",\"rawData\":{\"columns\":[{\"name\":\"k\",\"type\":\"INTEGER\"}],\"rows\":[[1],[2]]}}",
                DatasetInfo.class);

        assertThat(ds.getRawData().rowCount()).isEqualTo(2);
        assertThat(ds.getStoredRows()).isNull();
    }
}
