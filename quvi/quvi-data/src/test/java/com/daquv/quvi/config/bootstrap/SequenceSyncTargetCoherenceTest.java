package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-20 prod 기동 실패. {@code v2.9.11/006} 이 prompt·tool·response format
 * 오버레이 표를 걷었는데 {@code SequenceSyncRunner} 의 목록에 그 셋이 남아, 없는 테이블에
 * {@code SELECT MAX(id)} 를 날리고 fail-fast 로 앱이 섰다.
 *
 * <p>이 목록은 changelog 와 나란히 사는 두 번째 스키마 선언인데 대조하는 것이 아무것도 없었다.
 * 테스트 프로파일은 {@code liquibase.enabled=false} 라 changelog 를 안 태우고, 그나마 태우는
 * 테스트들은 이 목록을 안 본다.
 */
class SequenceSyncTargetCoherenceTest {

    @Test
    void everySyncTarget_survivesTheWholeChangelog() throws Exception {
        Set<String> tables = actualTables();

        List<String> missing = new ArrayList<>();
        for (SequenceSyncRunner.SeqInfo seq : SequenceSyncRunner.CORE_SEQUENCES) {
            if (!tables.contains(seq.tableName().toUpperCase())) {
                missing.add(seq.tableName());
            }
        }

        assertThat(missing)
                .as("sync 대상 테이블이 changelog 를 다 돈 스키마에 없다 — 기동이 fail-fast 로 막힌다")
                .isEmpty();
    }

    @Test
    void everySyncSequence_survivesTheWholeChangelog() throws Exception {
        Set<String> sequences = names("SELECT SEQUENCE_NAME FROM INFORMATION_SCHEMA.SEQUENCES");

        List<String> missing = new ArrayList<>();
        for (SequenceSyncRunner.SeqInfo seq : SequenceSyncRunner.CORE_SEQUENCES) {
            if (!sequences.contains(seq.sequenceName().toUpperCase())) {
                missing.add(seq.sequenceName());
            }
        }

        assertThat(missing)
                .as("sync 대상 시퀀스가 changelog 를 다 돈 스키마에 없다 — 기동이 fail-fast 로 막힌다")
                .isEmpty();
    }

    private static Set<String> actualTables() throws Exception {
        return names("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES");
    }

    private static Set<String> names(String sql) throws Exception {
        Set<String> names = new HashSet<>();
        try (Connection conn = AppliedChangelog.open();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                names.add(rs.getString(1).toUpperCase());
            }
        }
        return names;
    }
}
