package com.daquv.quviagent.support;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * quvi-data 와 함께 쓰는 표의 시각 칸 — 그 칸은 quvi-data 의 JDBC 시간대 벽시계로 적혀 있고, quring 의 시각은 UTC 벽시계다. 두 문이
 * 같은 줄의 시각을 견주는 칸(로그인 세션)에 이것이 없으면 한쪽이 산 세션을 끝난 것으로 센다.
 *
 * <p>트랩: 이 접속의 {@code hibernate.jdbc.time_zone} 이 UTC 라야 Timestamp 의 순간이 그대로 벽시계로 적히고 읽힌다 — JVM 시간대와는
 * 무관하다.
 */
@Converter
public class QuviDataWallClock implements AttributeConverter<LocalDateTime, Timestamp> {

    // quvi-data 의 hibernate.jdbc.time_zone 과 같은 값이어야 한다 — 시험이 quvi-data 의 설정 파일과 견준다.
    public static final ZoneId QUVI_DATA_ZONE = ZoneId.of("Asia/Seoul");

    @Override
    public Timestamp convertToDatabaseColumn(LocalDateTime utc) {
        if (utc == null) {
            return null;
        }
        LocalDateTime wall = utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(QUVI_DATA_ZONE).toLocalDateTime();
        return Timestamp.from(wall.toInstant(ZoneOffset.UTC));
    }

    @Override
    public LocalDateTime convertToEntityAttribute(Timestamp stored) {
        if (stored == null) {
            return null;
        }
        LocalDateTime wall = LocalDateTime.ofInstant(stored.toInstant(), ZoneOffset.UTC);
        return wall.atZone(QUVI_DATA_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
