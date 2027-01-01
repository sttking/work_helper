package com.daquv.quviagent.storedtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.TimeZone;

import org.hibernate.type.descriptor.java.LocalDateTimeJavaType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * invariant — 저장되는 글자는 DB 의 표시만 따르고 JVM 시간대를 타지 않는다. 옛 기준의 글자는 표시를 모르던 버전이 그 시간대의 JVM 에서
 * 쓰던 것과 같다 — 배포하는 동안 옛 인스턴스와 같은 DB 를 쓴다.
 * incident 2026-12-27(#12662): 배포의 TZ 를 바꾸면 저장돼 있던 시각이 모두 9시간 틀어졌다.
 *
 * Rule: DL-I26
 */
@ResourceLock(Resources.TIME_ZONE)
class StoredTimeJavaTypeTest {

    private static final LocalDateTime TIME = LocalDateTime.parse("2026-06-15T12:34:56.123456");

    private final TimeZone before = TimeZone.getDefault();

    @AfterEach
    void restore() {
        TimeZone.setDefault(before);
    }

    @ParameterizedTest
    @CsvSource({
            "utc,            Asia/Seoul,       2026-06-15T12:34:56.123456",
            "utc,            UTC,              2026-06-15T12:34:56.123456",
            "utc,            America/New_York, 2026-06-15T12:34:56.123456",
            "jvm:Asia/Seoul, Asia/Seoul,       2026-06-15T03:34:56.123456",
            "jvm:Asia/Seoul, UTC,              2026-06-15T03:34:56.123456",
            "jvm:Asia/Seoul, America/New_York, 2026-06-15T03:34:56.123456"})
    void theMarkAloneDecidesTheText(String mark, String jvm, LocalDateTime text) {
        TimeZone.setDefault(TimeZone.getTimeZone(jvm));
        StoredTimeJavaType type = new StoredTimeJavaType(StoredTimeBasis.parse(mark));

        Timestamp stored = type.unwrap(TIME, Timestamp.class, null);

        assertThat(text(stored)).isEqualTo(text);
        assertThat(type.wrap(stored, null)).isEqualTo(TIME);
    }

    @ParameterizedTest
    @CsvSource({"Asia/Seoul", "UTC", "America/New_York"})
    void theFormerBasisIsWhatTheVersionBeforeWrote(String jvm) {
        TimeZone.setDefault(TimeZone.getTimeZone(jvm));

        Timestamp before = LocalDateTimeJavaType.INSTANCE.unwrap(TIME, Timestamp.class, null);
        Timestamp now = new StoredTimeJavaType(StoredTimeBasis.writtenBy(ZoneId.of(jvm))).unwrap(TIME, Timestamp.class, null);

        assertThat(text(now)).isEqualTo(text(before));
    }

    // hibernate.jdbc.time_zone 이 UTC 인 접속이 적는 글자.
    private static LocalDateTime text(Timestamp stored) {
        return LocalDateTime.ofInstant(stored.toInstant(), ZoneOffset.UTC);
    }
}
