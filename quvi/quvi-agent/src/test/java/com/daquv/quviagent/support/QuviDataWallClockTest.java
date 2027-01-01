package com.daquv.quviagent.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Purpose: invariant — a time quring writes into a row it shares with quvi-data is on quvi-data's wall clock, the
 * zone quvi-data's own connection writes in, and reads back as the instant it was; otherwise one side counts the other's
 * live login session as hours idle.
 *
 * Rule: PID-I9
 */
class QuviDataWallClockTest {

    private static final Path QUVI_DATA_CONFIG = Path.of("..", "quvi-data", "src", "main", "resources", "application.yml");

    @Test
    @SuppressWarnings("unchecked")
    void theZoneIsTheOneQuviDatasConnectionWritesIn() throws Exception {
        Map<String, Object> root = new Yaml().load(Files.readString(QUVI_DATA_CONFIG));
        Map<String, Object> jdbc = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
                ((Map<String, Object>) root.get("spring")).get("jpa")).get("properties")).get("hibernate")).get("jdbc");

        assertThat(jdbc.get("time_zone")).isEqualTo(QuviDataWallClock.QUVI_DATA_ZONE.getId());
    }

    @Test
    void aUtcTimeIsWrittenOnQuviDatasWallClockAndReadBackAsTheSameInstant() {
        QuviDataWallClock clock = new QuviDataWallClock();
        LocalDateTime utc = LocalDateTime.of(2026, 12, 17, 3, 0);

        Timestamp stored = clock.convertToDatabaseColumn(utc);

        // 이 접속은 UTC 로 적으므로 Timestamp 의 UTC 벽시계가 표에 남는 글자다.
        assertThat(LocalDateTime.ofInstant(stored.toInstant(), ZoneOffset.UTC))
                .isEqualTo(utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(QuviDataWallClock.QUVI_DATA_ZONE).toLocalDateTime());
        assertThat(clock.convertToEntityAttribute(stored)).isEqualTo(utc);
        assertThat(clock.convertToDatabaseColumn(null)).isNull();
    }
}
