package com.daquv.quvi.service.setup;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-13: the first-run DB type list filtered by "has a JDBC driver", so BigQuery (connects
 * by SDK, reachable directly) was missing and a first install could not pick it.
 */
class SetupConnectableDbTypesTest {

    @Test
    @DisplayName("직결로 붙는 DB 는 SDK 로 붙어도 설치 목록에 선다")
    void sdk_dialects_are_directly_reachable() {
        assertThat(DbSource.directlyReachable(DbType.BIGQUERY)).isTrue();
        assertThat(DbSource.directlyReachable(DbType.POSTGRESQL)).isTrue();
        assertThat(DbSource.directlyReachable(null)).isFalse();
    }
}
