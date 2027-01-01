package com.daquv.quvi.service.canvas;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.time.LocalDate;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@code fetch('/api/datasets/dataset_N')} 의 응답 본문을 행이 오는 대로 JSON 에 쓴다 — 보고서 화면이 기대하는 모양({@code data} 는
 * 행 객체 배열)이고, 대화 화면(canvas-iframe.js 의 buildDatasetMeta)이 페이지를 접어 만드는 모양과 같다 — meta 규칙을 고치면 둘을
 * 함께 고친다(공용 fixture {@code canvas/dataset-meta-cases.json}). 행을 쥐지 않으므로 힙에는 호출자가 넘기는 행
 * 하나만 선다.
 *
 * <p>쓰는 순서는 {@code data} → {@code meta} → {@code label} → {@code columnMetadata} 다. meta 의 수치 판정과 집계는 행을 다 본 뒤에야
 * 서므로 {@code data} 앞에 올 수 없다.
 */
public final class DatasetBodyWriter {

    // Double.parseDouble 은 NaN·Infinity·"10d"·"3f"·16진 float 도 받는다 — 코드·id 문자열이 수치 컬럼이 되지 않게 평범한 10진 표기만 센다.
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

    private final JsonGenerator gen;
    private final List<ColumnHeader> columns;
    private final boolean[] anyNonNull;
    private final boolean[] nonNumeric;
    private final DoubleSummaryStatistics[] stats;
    private final String generatedDate;
    private int rowCount;

    /**
     * 생성과 함께 본문 객체와 {@code data} 배열을 연다. 이후 {@link #row} 를 여러 번, {@link #finish} 를 한 번 부른다.
     *
     * @param generatedDate meta 의 {@code generated_date} — 어느 시간대의 오늘인지는 호출자가 정한다
     */
    public DatasetBodyWriter(JsonGenerator gen, List<ColumnHeader> columns, LocalDate generatedDate) throws IOException {
        this.gen = gen;
        this.columns = columns == null ? List.of() : columns;
        this.generatedDate = generatedDate.toString();
        int n = this.columns.size();
        this.anyNonNull = new boolean[n];
        this.nonNumeric = new boolean[n];
        this.stats = new DoubleSummaryStatistics[n];
        for (int c = 0; c < n; c++) {
            stats[c] = new DoubleSummaryStatistics();
        }
        gen.writeStartObject();
        gen.writeArrayFieldStart("data");
    }

    public void row(Object[] row) throws IOException {
        rowCount++;
        gen.writeStartObject();
        for (int c = 0; c < columns.size() && row != null && c < row.length; c++) {
            Object val = row[c];
            gen.writeFieldName(columns.get(c).name());
            gen.writeObject(val);
            if (val == null) {
                continue;
            }
            anyNonNull[c] = true;
            Double number = numberOf(val);
            if (number == null) {
                nonNumeric[c] = true;
            } else {
                stats[c].accept(number);
            }
        }
        gen.writeEndObject();
    }

    public void finish(String label, Object columnMetadata) throws IOException {
        gen.writeEndArray();
        gen.writeObjectFieldStart("meta");
        writeMeta();
        gen.writeEndObject();
        gen.writeObjectField("label", label);
        gen.writeObjectField("columnMetadata", columnMetadata);
        gen.writeEndObject();
    }

    private void writeMeta() throws IOException {
        if (columns.isEmpty()) {
            gen.writeNumberField("row_count", rowCount);
            gen.writeStringField("generated_date", generatedDate);
            gen.writeArrayFieldStart("columns");
            gen.writeEndArray();
            gen.writeObjectFieldStart("agg");
            gen.writeEndObject();
            return;
        }
        boolean[] numeric = new boolean[columns.size()];
        for (int c = 0; c < columns.size(); c++) {
            // 0행이면 값으로 가릴 수 없다 — 캐리어 헤더의 소스 타입으로 가른다.
            numeric[c] = rowCount == 0 ? columns.get(c).type().isNumeric() : anyNonNull[c] && !nonNumeric[c];
        }
        gen.writeNumberField("row_count", rowCount);
        gen.writeStringField("generated_date", generatedDate);
        gen.writeArrayFieldStart("columns");
        for (int c = 0; c < columns.size(); c++) {
            gen.writeStartObject();
            gen.writeStringField("name", columns.get(c).name());
            gen.writeStringField("type", numeric[c] ? "number" : "text");
            gen.writeEndObject();
        }
        gen.writeEndArray();
        gen.writeObjectFieldStart("agg");
        // 같은 이름의 컬럼이 둘이면 행 객체에는 뒤의 값이 남는다 — 집계도 그 컬럼의 것을 싣는다.
        Map<String, Integer> lastIndex = new HashMap<>();
        for (int c = 0; c < columns.size(); c++) {
            lastIndex.put(columns.get(c).name(), c);
        }
        for (int c = 0; c < columns.size(); c++) {
            if (!numeric[c] || lastIndex.get(columns.get(c).name()) != c) {
                continue;
            }
            DoubleSummaryStatistics s = stats[c];
            boolean any = s.getCount() > 0;
            gen.writeObjectFieldStart(columns.get(c).name());
            gen.writeNumberField("sum", s.getSum());
            gen.writeNumberField("avg", any ? s.getAverage() : 0);
            gen.writeNumberField("max", any ? s.getMax() : 0);
            gen.writeNumberField("min", any ? s.getMin() : 0);
            gen.writeEndObject();
        }
        gen.writeEndObject();
    }

    private static Double numberOf(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        String str = String.valueOf(value).trim();
        if (!PLAIN_DECIMAL.matcher(str).matches()) {
            return null;
        }
        double parsed = Double.parseDouble(str);
        return Double.isInfinite(parsed) ? null : parsed;
    }
}
