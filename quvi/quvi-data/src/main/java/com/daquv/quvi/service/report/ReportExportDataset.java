package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.service.canvas.DatasetBodyWriter;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializable;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.function.IntFunction;

/**
 * 내보내기 재료의 dataset 하나 — 응답이 쓰이는 동안 화면과 같은 page 경로를 끝까지 넘기며 행을 흘린다. 힙에는 page 하나만 선다.
 *
 * <p>함정: 직렬화가 page 를 읽는다. 응답 stream 이 아닌 곳(값으로 바꾸기·로그)에서 직렬화하면 그 자리에서 전체 행을 모은다.
 */
final class ReportExportDataset implements JsonSerializable {

    private final ReportDatasetPageDto head;
    private final IntFunction<ReportDatasetPageDto> pages;
    private final Clock clock;

    /** @param head 컬럼·label·columnMetadata 를 쥔 page — 행은 쓰지 않는다 */
    ReportExportDataset(ReportDatasetPageDto head, IntFunction<ReportDatasetPageDto> pages) {
        this(head, pages, Clock.system(ProductZone.ZONE));
    }

    /** @param clock 그 시간대의 오늘이 meta 의 {@code generated_date} 가 된다 */
    ReportExportDataset(ReportDatasetPageDto head, IntFunction<ReportDatasetPageDto> pages, Clock clock) {
        this.head = head;
        this.pages = pages;
        this.clock = clock;
    }

    @Override
    public void serialize(JsonGenerator gen, SerializerProvider serializers) throws IOException {
        List<ColumnHeader> columns = head.getColumns() == null ? List.of() : head.getColumns();
        DatasetBodyWriter body = new DatasetBodyWriter(gen, columns, LocalDate.now(clock));
        long written = 0;
        for (int page = 0; ; page++) {
            ReportDatasetPageDto dto = pages.apply(page);
            List<Object[]> rows = dto.getRows() == null ? List.of() : dto.getRows();
            for (Object[] row : rows) {
                body.row(row);
            }
            written += rows.size();
            if (rows.isEmpty() || written >= dto.getTotalRows()) {
                break;
            }
        }
        body.finish(head.getLabel(), head.getColumnMetadata());
    }

    @Override
    public void serializeWithType(JsonGenerator gen, SerializerProvider serializers, TypeSerializer typeSer)
            throws IOException {
        serialize(gen, serializers);
    }
}
