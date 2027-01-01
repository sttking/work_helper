package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-12 "이번달/지난달 입출금 비교"에 respondent 가 7·8월 데이터를
 *            "2026-09 / 2026-10"으로 답한 건. 숫자는 정확했고 기간 라벨만 틀렸다. 원인은 이 렌더러의
 *            mapper(설정 없는 {@code JsonMappers.DEFAULT})가 {@code Timestamp} 를 에폭 밀리초 정수로
 *            내보낸 것 — 봉투에 헤더 타입이 없어 LLM 은 그 정수가 날짜인 줄도 몰랐다. 잠그는 것:
 *            (1) 날짜/시각 셀은 사람이 읽는 문자열로 나가고 숫자 셀은 숫자로 남는다,
 *                offset 을 가진 java.time 값이 봉투를 0행으로 무너뜨리지 않는다. 그 밖에 직렬화하지 못하는 셀이
 *                있어도 실제 행 수와 표시하지 못한 사실이 실려 0행 결과로 읽히지 않는다.
 *
 *          Purpose: invariant — ExecuteSql 응답은 표본이 아니라 page 다. 결과가 한 page 에 다 들면 page 표시 없는
 *            plain 봉투, 더 있으면 다음 자리(nextOffset)를 준다. 이어 읽기로 닿는 끝에서는 다음 자리 대신
 *            읽을 수 없다고 밝힌다 — 빠진 행이 없는 것처럼 보이면 agent 는 보이는 행으로 나머지를 짐작한다.
 *            (2) 글자 예산이 있으면 그 안에 드는 행(최소 한 행), 없으면 2×size 행이 한 page 다.
 *
 *          출력은 {@code {"columns":[..],"rows":[[..]..],"rowCount":n}} — 셀은 columns 순서의 자리로 읽는다.
 *
 * Rule: NR-I8
 */
class ResultPresentationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** header [id(INTEGER), v(VARCHAR)] + positional 행 id=i, v="v"+i. */
    private static SqlResult idRows(int n) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add(new Object[]{i, "v" + i});
        }
        return new SqlResult(
                List.of(new ColumnHeader("id", ColumnType.INTEGER),
                        new ColumnHeader("v", ColumnType.VARCHAR)),
                rows);
    }

    // ── (1) 날짜/시각 셀 표시 [incident 잠금] ─────────────────────────────────────

    @Test
    void temporalCells_renderAsReadableStrings_notEpochMillis() throws Exception {
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("기준월", ColumnType.TIMESTAMP),
                        new ColumnHeader("입금액", ColumnType.INTEGER)),
                List.<Object[]>of(
                        // 2026-07-01 00:00 KST — 사고 당시 1782831600000 으로 나가던 값
                        new Object[]{Timestamp.valueOf(LocalDateTime.of(2026, 7, 1, 0, 0)), 3200},
                        new Object[]{Timestamp.valueOf(LocalDateTime.of(2026, 8, 1, 0, 0)), 5100}));

        JsonNode qr = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, rows.rowCount(), rows.rowCount(),
                PresentationConfig.PRODUCTION)).get("rows");

        assertThat(qr.get(0).get(0).isNumber()).isFalse();
        assertThat(qr.get(0).get(0).asText()).isEqualTo("2026-07-01");
        assertThat(qr.get(1).get(0).asText()).isEqualTo("2026-08-01");
        // 숫자는 숫자로 남는다 — 날짜 정규화가 metric 컬럼까지 문자열로 만들면 안 된다.
        assertThat(qr.get(0).get(1).isNumber()).isTrue();
        assertThat(qr.get(0).get(1).asInt()).isEqualTo(3200);
    }

    @Test
    void temporalCells_keepTimePart_whenNotMidnight() throws Exception {
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("거래시각", ColumnType.TIMESTAMP),
                        new ColumnHeader("영업일", ColumnType.DATE)),
                List.<Object[]>of(new Object[]{
                        Timestamp.valueOf(LocalDateTime.of(2026, 7, 1, 9, 30)),
                        Date.valueOf(LocalDate.of(2026, 7, 1))}));

        JsonNode row = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, rows.rowCount(), rows.rowCount(),
                PresentationConfig.PRODUCTION)).get("rows").get(0);

        assertThat(row.get(0).asText()).isEqualTo("2026-07-01 09:30");
        assertThat(row.get(1).asText()).isEqualTo("2026-07-01");
    }

    /**
     * PROXY 트랜스포트는 {@code TIMESTAMP_TZ} 를 {@link OffsetDateTime} 으로 되살린다. mapper 에
     * JavaTimeModule 이 없어 직렬화가 던지면 catch 가 봉투를 통째로 0행으로 만든다 — 오답보다 나쁜
     * 조용한 무응답이라 같이 잠근다.
     */
    @Test
    void offsetDateTimeCell_doesNotCollapseEnvelopeToZeroRows() throws Exception {
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("발생시각", ColumnType.TIMESTAMP_TZ)),
                List.<Object[]>of(new Object[]{
                        OffsetDateTime.of(2026, 7, 1, 0, 0, 0, 0, ZoneOffset.ofHours(9))}));

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, rows.rowCount(), rows.rowCount(),
                PresentationConfig.PRODUCTION));

        assertThat(node.get("rowCount").asInt()).isEqualTo(1);
        assertThat(node.get("rows").size()).isEqualTo(1);
        // offset 은 값의 일부라 남는다 (자정 축약도 하지 않는다).
        assertThat(node.get("rows").get(0).get(0).asText())
                .isEqualTo("2026-07-01 00:00+09:00");
    }

    // Jackson 이 직렬화하지 못하는 셀 — 빈 rows 에 rowCount 0 을 주면 agent 는 행이 없다고 답한다.
    @Test
    void unserializableCell_keepsTrueRowCount_andSaysRowsWereNotShown() throws Exception {
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("id", ColumnType.INTEGER),
                        new ColumnHeader("payload", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1, new Object()}, new Object[]{2, new Object()}));

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, 2, 2, PresentationConfig.PRODUCTION));

        assertThat(node.get("rowCount").asInt()).isEqualTo(2);
        assertThat(node.get("rows").size()).isZero();
        assertThat(node.get("columns").get(1).asText()).isEqualTo("payload");
        assertThat(node.get("notice").asText()).contains("전체 2행", "행이 없다는 뜻이 아닙니다");
    }

    // ── (2) 전체 보기 예산 ─────────────────────────────────────────────────────

    private static PresentationConfig pageBudget(int maxChars) {
        return PresentationConfig.PRODUCTION.toBuilder().fullViewMaxChars(maxChars).build();
    }

    @Test
    void page_wholeResultFits_isPlainEnvelope() throws Exception {
        SqlResult rows = idRows(40);

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, 40, 40, pageBudget(100_000)));

        assertThat(node.get("rows").size()).isEqualTo(40);
        assertThat(node.has("offset")).isFalse();
        assertThat(node.has("nextOffset")).isFalse();
    }

    @Test
    void page_zeroRows_saysItIsAValidResult_andWhatToDoNext() throws Exception {
        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(idRows(0), 0, 0, 0, PresentationConfig.PRODUCTION));

        assertThat(node.get("rowCount").asInt()).isZero();
        assertThat(node.get("rows").size()).isZero();
        assertThat(node.get("notice").asText()).contains("정상 결과", "같은 SQL 을 다시 보내지 않습니다", "추측하지 않습니다");
        assertThat(node.has("offset")).isFalse();
    }

    @Test
    void page_nonEmptyResult_hasNoZeroRowNotice() throws Exception {
        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(idRows(3), 0, 3, 3, PresentationConfig.PRODUCTION));

        assertThat(node.has("notice")).isFalse();
    }

    @Test
    void page_withoutBudget_isTwiceSampleSizeRows_andPointsToTheNext() throws Exception {
        SqlResult rows = idRows(18);

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, 18, 18, PresentationConfig.PRODUCTION));

        assertThat(node.get("rows").size()).isEqualTo(10);
        assertThat(node.get("rows").get(9).get(0).asInt()).isEqualTo(9);
        assertThat(node.get("rowCount").asInt()).isEqualTo(18);
        assertThat(node.get("nextOffset").asInt()).isEqualTo(10);
    }

    @Test
    void page_lastPage_hasOffsetButNoNext() throws Exception {
        SqlResult all = idRows(18);
        SqlResult fromTen = new SqlResult(all.columns(), all.rows().subList(10, 18));

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(fromTen, 10, 18, 18, PresentationConfig.PRODUCTION));

        assertThat(node.get("rows").get(0).get(0).asInt()).isEqualTo(10);
        assertThat(node.get("rows").size()).isEqualTo(8);
        assertThat(node.get("offset").asInt()).isEqualTo(10);
        assertThat(node.has("nextOffset")).isFalse();
    }

    @Test
    void page_budget_stopsAtTheRowThatOverflows_butShowsAtLeastOne() throws Exception {
        SqlResult rows = idRows(40);

        JsonNode tight = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, 40, 40, pageBudget(60)));
        JsonNode tiny = MAPPER.readTree(ResultPresentation.renderPage(rows, 0, 40, 40, pageBudget(1)));

        assertThat(tight.get("rows").size()).isBetween(2, 39);
        assertThat(tight.get("nextOffset").asInt()).isEqualTo(tight.get("rows").size());
        assertThat(tiny.get("rows").size()).isEqualTo(1);
    }

    @Test
    void page_atTheEndOfWhatIsReachable_saysTheRestCannotBeRead() throws Exception {
        SqlResult all = idRows(1000);
        SqlResult tail = new SqlResult(all.columns(), all.rows().subList(990, 1000));

        JsonNode node = MAPPER.readTree(ResultPresentation.renderPage(tail, 990, 5_000, 1000,
                PresentationConfig.PRODUCTION));

        assertThat(node.get("rows").size()).isEqualTo(10);
        assertThat(node.has("nextOffset")).isFalse();
        assertThat(node.get("notice").asText()).contains("1000").contains("4000");
    }
}
