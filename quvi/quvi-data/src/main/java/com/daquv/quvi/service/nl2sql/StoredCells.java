package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQuery;
import java.util.Date;
import java.util.List;

/**
 * 결과 저장소의 행 하나를 저장할 때 칸에 들어 있던 값으로 되읽는다. 행은 앱 ObjectMapper 가 JSON 으로 썼다 — 날짜·시각은
 * 글자, 수는 JSON 수가 되므로 그대로 읽으면 날짜는 String, 소수는 Double 이다. {@link #asWritten} 은 컬럼 타입이
 * 날짜·시각·DECIMAL·부동소수인 칸을 글자의 꼴과 타입으로 되살리고, {@link #exactDecimals} 는 DECIMAL 칸만 되살린다.
 * 나머지 칸은 종전 읽기와 같다. 한 번의 읽기에서만 쓴다 — 스레드 안전하지 않다.
 *
 * <p>함정: 되살리지 못하는 꼴은 읽은 그대로 둔다. 문자열 컬럼의 {@code '2024-01-01'} 은 문자열이다 — 타입을 보지 않고
 * 글자만 보고 바꾸면 코드값이 날짜가 된다.
 */
final class StoredCells {

    private final ObjectReader reader;
    private final List<ColumnHeader> columns;
    // Timestamp 는 mapper 의 날짜 형식과 시간대로 쓰였다 — 같은 형식으로 되읽어야 같은 순간이 된다. JVM 시간대로 읽으면
    // JVM 시간대가 mapper 시간대와 다른 서버에서 몇 시간 밀린다.
    private final DateFormat utilDates;
    private final boolean decimalsOnly;

    private StoredCells(ObjectMapper writer, List<ColumnHeader> columns, boolean decimalsOnly) {
        // 소수를 double 로 접기 전에 받는다 — DECIMAL 칸은 쓴 글자 그대로의 BigDecimal 이어야 한다.
        this.reader = writer.readerFor(Object[].class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.columns = columns;
        this.utilDates = (DateFormat) writer.getDateFormat().clone();
        this.utilDates.setLenient(false);
        this.decimalsOnly = decimalsOnly;
    }

    /** 힙의 결과와 같은 칸 — 칸의 타입과 글자를 견주는 소비자(채점)용. */
    static StoredCells asWritten(ObjectMapper writer, List<ColumnHeader> columns) {
        return new StoredCells(writer, columns, false);
    }

    /**
     * DECIMAL 칸만 쓴 그대로의 BigDecimal 이고 날짜·시각은 쓴 글자 그대로다 — 값을 보이거나 세는 소비자(행 page·내려받기·
     * 데이터 응답)용. 날짜까지 되살리면 내려받기 파일의 글자가 바뀐다 — Timestamp 의 글자에는 초 아래 {@code .0} 이 붙는다.
     */
    static StoredCells exactDecimals(ObjectMapper writer, List<ColumnHeader> columns) {
        return new StoredCells(writer, columns, true);
    }

    Object[] read(String json) throws JsonProcessingException {
        Object[] row = reader.readValue(json);
        if (row == null) return null;
        for (int c = 0; c < row.length; c++) {
            ColumnType type = c < columns.size() ? columns.get(c).type() : ColumnType.OTHER;
            row[c] = restore(row[c], type);
        }
        return row;
    }

    private Object restore(Object v, ColumnType type) {
        if (v == null) return null;
        if (type == ColumnType.DECIMAL) return v instanceof Number n ? exact(n) : v;
        if (decimalsOnly) return v instanceof BigDecimal d ? Double.valueOf(d.toString()) : v;
        switch (type) {
            case REAL:
                // 32-bit 값을 double 로 두면 0.1f 와 0.1 이 다른 수가 된다 — 쓴 글자(가장 짧은 float 표기)로 되읽는다.
                return v instanceof Number || nonFinite(v) ? Float.valueOf(v.toString()) : v;
            case DATE:
            case TIME:
            case TIME_TZ:
            case TIMESTAMP:
            case TIMESTAMP_TZ:
                return v instanceof String s ? temporal(s) : v;
            default:
                // 종전 읽기와 같게 — 다른 컬럼의 소수는 double 이다.
                return v instanceof BigDecimal d ? Double.valueOf(d.toString())
                        : type == ColumnType.DOUBLE && nonFinite(v) ? Double.valueOf(v.toString()) : v;
        }
    }

    private static BigDecimal exact(Number n) {
        if (n instanceof BigDecimal d) return d;
        if (n instanceof BigInteger i) return new BigDecimal(i);
        return BigDecimal.valueOf(n.longValue());
    }

    // mapper 는 NaN·Infinity 를 글자로 쓴다.
    private static boolean nonFinite(Object v) {
        return v instanceof String s && (s.equals("NaN") || s.equals("Infinity") || s.equals("-Infinity"));
    }

    /**
     * 글자의 꼴이 그 값을 쓴 타입이다 — java.time 값은 ISO 꼴로, java.util.Date 계열은 mapper 의 날짜 형식으로 쓰였다.
     * 같은 꼴을 두 타입이 쓰는 자리는 조립 엔진이 돌려주는 타입으로 고른다: 날짜만은 LocalDate, 시각만은 LocalTime
     * (java.sql.Date·Time 과 글자가 같다).
     */
    private Object temporal(String s) {
        Object parsed = parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME, OffsetDateTime::from);
        if (parsed instanceof OffsetDateTime odt) {
            // mapper 는 offset 을 자기 시간대로 옮겨 쓴다 — 원래 offset 은 남지 않았다. 순간은 그대로이고, 조립 엔진은
            // 시간대 있는 시각을 UTC 로 돌려준다.
            return odt.withOffsetSameInstant(ZoneOffset.UTC);
        }
        if (parsed == null) parsed = parse(s, DateTimeFormatter.ISO_LOCAL_DATE_TIME, LocalDateTime::from);
        if (parsed == null) parsed = parse(s, DateTimeFormatter.ISO_LOCAL_DATE, LocalDate::from);
        if (parsed == null) parsed = parse(s, DateTimeFormatter.ISO_OFFSET_TIME, OffsetTime::from);
        if (parsed == null) parsed = parse(s, DateTimeFormatter.ISO_LOCAL_TIME, LocalTime::from);
        if (parsed == null) parsed = utilDate(s);
        return parsed != null ? parsed : s;
    }

    private static <T> T parse(String s, DateTimeFormatter format, TemporalQuery<T> query) {
        try {
            TemporalAccessor parsed = format.parse(s);
            return query.queryFrom(parsed);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /**
     * 함정: 초 아래 자리는 되살리지 못한다 — mapper 의 날짜 형식이 초까지만 쓴다. 되읽은 Timestamp 는 초 아래가 0 이다.
     */
    private Timestamp utilDate(String s) {
        ParsePosition at = new ParsePosition(0);
        Date parsed = utilDates.parse(s, at);
        return parsed != null && at.getErrorIndex() < 0 && at.getIndex() == s.length()
                ? new Timestamp(parsed.getTime()) : null;
    }
}
