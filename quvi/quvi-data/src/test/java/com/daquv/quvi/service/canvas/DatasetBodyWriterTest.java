package com.daquv.quvi.service.canvas;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * refactor-safety: 문자열 값 컬럼의 수치 판정과 집계가 평범한 10진 표기에만 반응하고, 같은 행을 받은 대화 화면(canvas-iframe.js)과
 * 같은 meta 를 쓴다 — 공용 fixture 를 web_quvi 의 report-dataset-meta-matches-file.test.mjs 도 돌린다.
 */
class DatasetBodyWriterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode write(Object[]... rows) throws IOException {
        StringWriter out = new StringWriter();
        try (JsonGenerator gen = MAPPER.getFactory().createGenerator(out)) {
            DatasetBodyWriter writer = new DatasetBodyWriter(gen, List.of(new ColumnHeader("v", ColumnType.OTHER)),
                    LocalDate.of(2026, 1, 2));
            for (Object[] row : rows) {
                writer.row(row);
            }
            writer.finish("label", null);
        }
        return MAPPER.readTree(out.toString()).path("meta");
    }

    @Test
    @DisplayName("문자열 값이 모두 10진 표기면 number 로 보고 합산한다")
    void plainDecimalStringsAreNumbers() throws IOException {
        JsonNode meta = write(new Object[]{"1"}, new Object[]{" -2.5 "}, new Object[]{".5"}, new Object[]{"1e2"});

        assertThat(meta.path("columns").get(0).path("type").asText()).isEqualTo("number");
        assertThat(meta.path("agg").path("v").path("sum").asDouble()).isEqualTo(99.0);
    }

    @Test
    @DisplayName("NaN·Infinity·타입 글자·16진 float·범위를 넘는 지수는 수치가 아니라 text 로 남는다")
    void javaOnlyFloatSpellingsStayText() throws IOException {
        for (String text : List.of("NaN", "Infinity", "-Infinity", "10d", "3f", "0x1p3", "1e999")) {
            JsonNode meta = write(new Object[]{"1"}, new Object[]{text});

            assertThat(meta.path("columns").get(0).path("type").asText()).as(text).isEqualTo("text");
            assertThat(meta.path("agg").has("v")).as(text).isFalse();
        }
    }

    @Test
    @DisplayName("공용 fixture 의 행마다 대화 화면과 같은 meta 를 쓴다")
    void metaMatchesSharedFixture() throws IOException {
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/canvas/dataset-meta-cases.json")) {
            fixture = MAPPER.readTree(in);
        }
        LocalDate today = LocalDate.ofInstant(Instant.parse(fixture.path("now").asText()), ProductZone.ZONE);
        for (JsonNode c : fixture.path("cases")) {
            List<ColumnHeader> columns = new ArrayList<>();
            for (JsonNode col : c.path("columns")) {
                columns.add(new ColumnHeader(col.path("name").asText(), ColumnType.valueOf(col.path("type").asText())));
            }
            StringWriter out = new StringWriter();
            try (JsonGenerator gen = MAPPER.getFactory().createGenerator(out)) {
                DatasetBodyWriter writer = new DatasetBodyWriter(gen, columns, today);
                for (JsonNode row : c.path("rows")) {
                    writer.row(MAPPER.convertValue(row, Object[].class));
                }
                writer.finish("label", null);
            }

            assertThat(MAPPER.readTree(out.toString()).path("meta")).as(c.path("name").asText())
                    .isEqualTo(c.path("meta"));
        }
    }
}
