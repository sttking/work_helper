package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.google.cloud.bigquery.DatasetId;
import com.google.cloud.bigquery.QueryJobConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-13: BigQuery jobs ran with no time limit (JDBC carries the statement cap in three
 * layers) and without the source's Schema as default dataset, so an unqualified table name that runs on JDBC failed on
 * BigQuery. Every query job is built in one place; this locks what that place sets.
 */
class BigQueryQueryConfigTest {

    private static DbSource bigQuery(String project, String dataset) {
        DbSource conn = DbSource.builder().id(1L).dbType(DbType.BIGQUERY).databaseName(project).build();
        conn.setSchemaName(dataset);
        return conn;
    }

    @Test
    @DisplayName("job 마다 실행 상한과 Schema 칸의 기본 dataset 을 건다")
    void job_carries_time_limit_and_default_dataset() {
        QueryJobConfiguration config = new BigQueryService()
                .queryConfig(bigQuery("proj", "sales"), "SELECT * FROM orders", 600_000L).build();

        assertThat(config.getJobTimeoutMs()).isEqualTo(600_000L);
        assertThat(config.getDefaultDataset()).isEqualTo(DatasetId.of("proj", "sales"));
        assertThat(config.useLegacySql()).isFalse();
    }

    @Test
    @DisplayName("Schema 칸이 비면 기본 dataset 이 없다 — project 를 dataset 자리에 넣지 않는다")
    void no_dataset_means_no_default_dataset() {
        QueryJobConfiguration config = new BigQueryService()
                .queryConfig(bigQuery("proj", " "), "SELECT 1", null).build();

        assertThat(config.getDefaultDataset()).isNull();
        assertThat(config.getJobTimeoutMs()).isNull();
    }
}
