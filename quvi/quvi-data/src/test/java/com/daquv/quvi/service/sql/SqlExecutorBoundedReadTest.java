package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — {@code SqlExecutor.drainBounded} 의 input → output 회귀 신호.
 * chat DB 탐색의 읽기 4경로(미리보기·컬럼 통계·SQL 편집기·내려받기)가 전부 이 코어를 지나므로,
 * 여기서 truncation 판정이나 offset skip 이 한 칸 어긋나면 네 화면이 동시에 거짓말을 한다.
 *
 * <p>잠그는 것: (a) 한도 초과 판정은 <b>한도 다음 행의 실재</b>로 하고 그 행은 넘기지 않는다,
 * (b) 정확히 한도만큼일 때는 끊긴 게 아니다(off-by-one), (c) offset 이 결과 끝을 넘으면 빈 페이지이지
 * 잘린 게 아니다, (d) 0행이어도 헤더는 산다.
 *
 * <p>(d) 가 중요한 이유: RLS 가 컬럼을 걷어낸 결과의 스키마를 화면이 알아야 하고, 0행이라고 헤더를
 * 빼면 표가 컬럼 없이 렌더된다.
 *
 * Rule: PX-I4
 */
class SqlExecutorBoundedReadTest {

    /** 컬럼 2개(문자·정수) × {@code totalRows} 행. 값은 행 번호를 실어 순서를 검증할 수 있게 한다. */
    private static ResultSet resultSetWithRows(int totalRows) throws Exception {
        ResultSetMetaData md = mock(ResultSetMetaData.class);
        when(md.getColumnCount()).thenReturn(2);
        when(md.getColumnLabel(1)).thenReturn("name");
        when(md.getColumnType(1)).thenReturn(Types.VARCHAR);
        when(md.getColumnLabel(2)).thenReturn("seq");
        when(md.getColumnType(2)).thenReturn(Types.INTEGER);
        when(md.getPrecision(anyInt())).thenReturn(0);
        when(md.getScale(anyInt())).thenReturn(0);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(md);
        AtomicInteger cursor = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() <= totalRows);
        when(rs.getObject(1)).thenAnswer(inv -> "row" + cursor.get());
        when(rs.getObject(2)).thenAnswer(inv -> cursor.get());
        return rs;
    }

    /** 헤더 1회 + batch 를 순서대로 기록하는 handler. */
    private static final class Recording implements SqlExecutor.RowBatchHandler {
        private List<ColumnHeader> columns;
        private int headerCalls;
        private final List<Object[]> rows = new ArrayList<>();
        private final List<Integer> batchSizes = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> cols) {
            headerCalls++;
            columns = cols;
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            batchSizes.add(batch.size());
            rows.addAll(batch);
        }
    }

    private static List<Integer> seqValues(Recording rec) {
        return rec.rows.stream().map(r -> (Integer) r[1]).toList();
    }

    @Test
    @DisplayName("한도 다음 행이 있으면 truncated=true 이고 그 행은 넘기지 않는다")
    void detectsTruncationWithoutEmittingTheExtraRow() throws Exception {
        Recording rec = new Recording();
        boolean truncated = SqlExecutor.drainBounded(resultSetWithRows(10), 3, 0, 500, rec);

        assertThat(truncated).isTrue();
        assertThat(rec.rows).hasSize(3);
        assertThat(seqValues(rec)).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("정확히 한도만큼이면 끊긴 게 아니다")
    void exactlyMaxRowsIsNotTruncated() throws Exception {
        Recording rec = new Recording();
        boolean truncated = SqlExecutor.drainBounded(resultSetWithRows(3), 3, 0, 500, rec);

        assertThat(truncated).isFalse();
        assertThat(rec.rows).hasSize(3);
    }

    @Test
    @DisplayName("offset 은 앞 행을 건너뛰고, 한도는 건너뛴 뒤부터 센다")
    void offsetSkipsLeadingRows() throws Exception {
        Recording rec = new Recording();
        boolean truncated = SqlExecutor.drainBounded(resultSetWithRows(10), 3, 4, 500, rec);

        assertThat(truncated).isTrue();
        assertThat(seqValues(rec)).containsExactly(5, 6, 7);
    }

    @Test
    @DisplayName("offset 이 결과 끝을 넘으면 빈 페이지 — 잘린 것이 아니다")
    void offsetPastEndIsEmptyPageNotTruncation() throws Exception {
        Recording rec = new Recording();
        boolean truncated = SqlExecutor.drainBounded(resultSetWithRows(2), 5, 10, 500, rec);

        assertThat(truncated).isFalse();
        assertThat(rec.rows).isEmpty();
        // 헤더는 살아야 한다 — offset 이 넘쳤다고 컬럼을 잃으면 표가 컬럼 없이 렌더된다.
        assertThat(rec.headerCalls).isEqualTo(1);
        assertThat(rec.columns).hasSize(2);
    }

    @Test
    @DisplayName("0행이어도 헤더는 정확히 1회 — 소스 타입까지")
    void headerSurvivesEmptyResult() throws Exception {
        Recording rec = new Recording();
        boolean truncated = SqlExecutor.drainBounded(resultSetWithRows(0), 100, 0, 500, rec);

        assertThat(truncated).isFalse();
        assertThat(rec.headerCalls).isEqualTo(1);
        assertThat(rec.columns).extracting(ColumnHeader::name).containsExactly("name", "seq");
        assertThat(rec.columns).extracting(ColumnHeader::type)
                .containsExactly(ColumnType.VARCHAR, ColumnType.INTEGER);
        assertThat(rec.rows).isEmpty();
    }

    @Test
    @DisplayName("batchSize 단위로 흘린다 — 전량을 한 번에 모으지 않는다")
    void emitsInBatches() throws Exception {
        Recording rec = new Recording();
        SqlExecutor.drainBounded(resultSetWithRows(10), 7, 0, 3, rec);

        // 3 + 3 + 1 — 마지막 잔여 batch 까지 흘린다.
        assertThat(rec.batchSizes).containsExactly(3, 3, 1);
        assertThat(rec.rows).hasSize(7);
    }

    @Test
    @DisplayName("buffered(PROXY) 절단도 cursor 경로와 같은 판정을 한다")
    void bufferedDrainMatchesCursorSemantics() throws Exception {
        List<ColumnHeader> columns = List.of(
                new ColumnHeader("name", ColumnType.VARCHAR),
                new ColumnHeader("seq", ColumnType.INTEGER));
        List<Object[]> rows = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            rows.add(new Object[]{"row" + i, i});
        }
        SqlResult result = new SqlResult(columns, rows);

        Recording capped = new Recording();
        assertThat(SqlExecutor.drainBuffered(result, 3, 0, 500, capped)).isTrue();
        assertThat(seqValues(capped)).containsExactly(1, 2, 3);

        Recording offsetPage = new Recording();
        assertThat(SqlExecutor.drainBuffered(result, 3, 4, 500, offsetPage)).isTrue();
        assertThat(seqValues(offsetPage)).containsExactly(5, 6, 7);

        Recording exact = new Recording();
        assertThat(SqlExecutor.drainBuffered(result, 10, 0, 500, exact)).isFalse();

        Recording pastEnd = new Recording();
        assertThat(SqlExecutor.drainBuffered(result, 5, 99, 500, pastEnd)).isFalse();
        assertThat(pastEnd.rows).isEmpty();
        assertThat(pastEnd.headerCalls).isEqualTo(1);
    }

    @Test
    @DisplayName("BoundedRead 는 상한 없는 사용을 거부한다")
    void boundedReadRequiresPositiveMaxRows() {
        assertThatThrownBy(() -> new SqlExecutor.BoundedRead(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SqlExecutor.BoundedRead(List.of(), -1, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("PROXY 로 위임하는 bounded read 는 bind 값을 실으면 보내기 전에 거부한다")
    void proxyBoundedReadRefusesBindParameters() {
        // gateway payload 는 SQL string 하나다 — 여기서 거부하지 않으면 `?` 가 남은 문장이 값 없이 나가고
        // gateway 문법 오류로만 드러난다(2026-10 code review #2083).
        SqlExecutor executor = new SqlExecutor(mock(JdbcTemplateResolver.class), mock(BigQueryService.class),
                mock(SalesforceService.class), mock(ProxyService.class), JdbcSubjectSessions.off(), 0);
        DbSource proxy = DbSource.builder().connectionType(ConnectionType.PROXY)
                .dbType(DbType.POSTGRESQL).build();

        assertThatThrownBy(() -> executor.streamBounded(new ExecutableSql("SELECT 1"), proxy,
                new SqlExecutor.BoundedRead(List.of("a"), 10, 0, 0), "wf", "u", new Recording(), Exemption.because("test")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bind parameter");
    }

    @Test
    @DisplayName("BoundedRead 는 음수 offset·비양수 batchSize 를 기본값으로 접는다")
    void boundedReadNormalizesDefaults() {
        SqlExecutor.BoundedRead spec = new SqlExecutor.BoundedRead(List.of("a"), 10, -5, 0);

        assertThat(spec.offset()).isZero();
        assertThat(spec.batchSize()).isEqualTo(500);
        assertThat(spec.params()).containsExactly("a");
    }

    @Test
    @DisplayName("드라이버 캡은 한도+1 이되, 한도가 Integer.MAX_VALUE 면 넘치지 않고 그대로다")
    void driverRowCapDoesNotOverflow() {
        assertThat(SqlExecutor.driverRowCap(10)).isEqualTo(11);
        assertThat(SqlExecutor.driverRowCap(Integer.MAX_VALUE - 1)).isEqualTo(Integer.MAX_VALUE);
        assertThat(SqlExecutor.driverRowCap(Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    @DisplayName("커서 상한은 offset+한도 이되, 합이 int 를 넘으면 Integer.MAX_VALUE 에서 멈춘다")
    void cursorCapDoesNotOverflow() {
        assertThat(SqlExecutor.cursorCap(5, 10)).isEqualTo(15);
        assertThat(SqlExecutor.cursorCap(0, Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
        assertThat(SqlExecutor.cursorCap(1, Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }
}
