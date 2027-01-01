package com.daquv.quvi.service.eval.spill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 채점 범위의 디스크 seam. 결과 칸은 디스크를 다녀와도 같은 타입·같은 값으로 되읽힌다
 * (판정이 값의 타입과 문자열 표기를 보므로 둘 다 지켜야 한다). 직렬화할 수 없는 값만 문자열로 남는다.
 */
class SpilledCellRoundTripTest {

    @TempDir
    Path dir;

    private static final class Opaque {
        @Override
        public String toString() {
            return "opaque-value";
        }
    }

    @Test
    void cellsComeBackWithTheirTypeAndValue() {
        Timestamp ts = Timestamp.valueOf("2026-10-13 09:30:15.123456789");
        List<Object[]> written = new ArrayList<>();
        written.add(new Object[]{"영업", "a😀b", "x\uD800y", "", null});
        written.add(new Object[]{1.5d, Double.NaN, -0.0d, 2.25f, 7L, 7, (short) 3, (byte) -1});
        written.add(new Object[]{new BigDecimal("-12.3400"), new BigInteger("123456789012345678901234567890"), true});
        written.add(new Object[]{ts, Date.valueOf("2026-01-31"), Time.valueOf("23:59:58"), LocalDate.of(2026, 2, 28),
                LocalDateTime.of(2026, 3, 1, 0, 0, 0, 5), LocalTime.of(12, 0, 1, 99),
                OffsetDateTime.of(2026, 4, 1, 8, 0, 0, 0, ZoneOffset.ofHours(9))});
        written.add(new Object[]{new byte[]{1, 2, 3}, UUID.fromString("3f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0")});
        written.add(null);
        written.add(new Object[0]);

        try (SpillScope scope = SpillScope.onDisk(dir, 0, 0)) {
            List<Object[]> rows = scope.newRows();
            written.forEach(rows::add);
            assertThat(((Spool<?>) rows).onDisk()).isTrue();

            List<Object[]> read = new ArrayList<>();
            rows.forEach(read::add);
            assertThat(read).hasSameSizeAs(written);
            for (int r = 0; r < written.size(); r++) {
                Object[] w = written.get(r);
                Object[] g = read.get(r);
                if (w == null) {
                    assertThat(g).isNull();
                    continue;
                }
                assertThat(g).hasSameSizeAs(w);
                for (int c = 0; c < w.length; c++) {
                    if (w[c] == null) {
                        assertThat(g[c]).isNull();
                    } else {
                        assertThat(g[c]).as("row %d col %d", r, c).hasSameClassAs(w[c]);
                        assertThat(g[c]).as("row %d col %d", r, c).isEqualTo(w[c]);
                        // byte[] 의 toString 은 객체마다 다르다 — 힙에서도 같은 값으로 보지 않던 칸이다.
                        if (!(w[c] instanceof byte[])) {
                            assertThat(String.valueOf(g[c])).isEqualTo(String.valueOf(w[c]));
                        }
                    }
                }
            }
            assertThat(Double.doubleToRawLongBits((Double) read.get(1)[2]))
                    .isEqualTo(Double.doubleToRawLongBits(-0.0d));
            assertThat(((Timestamp) read.get(3)[0]).getNanos()).isEqualTo(123456789);
        }
    }

    @Test
    void aValueThatCannotBeSerializedComesBackAsItsText() {
        try (SpillScope scope = SpillScope.onDisk(dir, 0, 0)) {
            List<Object[]> rows = scope.newRows();
            rows.add(new Object[]{new Opaque()});
            assertThat(rows.get(0)[0]).isEqualTo("opaque-value");
        }
    }
}
