package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** refactor-safety: 내보내기 dataset 본문 JSON 이 page 를 넘겨 받은 행과 주어진 시계만으로 정해진다. */
class ReportExportDatasetTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("행을 page 마다 이어 쓰고, generated_date 는 시계 시간대의 오늘이다")
    void bodyIsFixedByPagesAndClock() throws Exception {
        List<ColumnHeader> columns = List.of(new ColumnHeader("name", ColumnType.OTHER),
                new ColumnHeader("amount", ColumnType.OTHER));
        ReportDatasetPageDto head = ReportDatasetPageDto.builder()
                .label("매출").columns(columns).totalRows(3).build();
        List<ReportDatasetPageDto> pages = List.of(
                ReportDatasetPageDto.builder().totalRows(3)
                        .rows(List.of(new Object[]{"a", 1}, new Object[]{"b", 2})).build(),
                ReportDatasetPageDto.builder().totalRows(3)
                        .rows(List.<Object[]>of(new Object[]{"c", 3})).build());
        // UTC 로는 1월 1일, Asia/Seoul 로는 1월 2일인 순간
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T15:30:00Z"), ZoneId.of("Asia/Seoul"));

        String json = MAPPER.writeValueAsString(new ReportExportDataset(head, pages::get, clock));

        assertThat(MAPPER.readTree(json)).isEqualTo(MAPPER.readTree("""
                {"data":[{"name":"a","amount":1},{"name":"b","amount":2},{"name":"c","amount":3}],
                 "meta":{"row_count":3,"generated_date":"2026-01-02",
                         "columns":[{"name":"name","type":"text"},{"name":"amount","type":"number"}],
                         "agg":{"amount":{"sum":6.0,"avg":2.0,"max":3.0,"min":1.0}}},
                 "label":"매출","columnMetadata":null}
                """));
    }
}
