package com.daquv.quvi.service.introspection;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.BigQueryService;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.LegacySQLTypeName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `BigQueryIntrospectionStrategy` 의 BQ-specific contract (다른 dialect
 *          strategy 와의 의도된 비대칭):
 *            (1) supportedTypes: BIGQUERY 단독 (InformationSchema strategy 와 비대칭 — BQ 는
 *                JDBC information_schema 가 아닌 BQ REST API 로 메타데이터 조회)
 *            (2) defaultSchema = 없음 — Database 칸은 project 라 dataset 자리에 넣지 않는다. Schema 칸(dataset)이
 *                비면 기본 dataset 이 없고 목록은 dataset 전체를 돈다
 *            (3) listTables 분기: schema 없으면 `listDatasets` → 각 dataset 별 listTables.
 *                schema 있으면 listDatasets skip 하고 단일 dataset 만
 *            (4) identifier 검증: 문자 종류는 막지 않는다(BQ 테이블명은 한글을 받는다). 백틱만
 *                거절 — BQ introspection SQL 템플릿이 dataset 을 백틱 quote 안에 그대로 잇는다
 *            (5) listColumns: schema 필수 (BQ 는 fully-qualified table id 필요 —
 *                project.dataset.table). schema null 이면 BusinessException
 *            (6) Field → DTO 매핑: STRING → varchar / INTEGER → integer (TypeMapper 정합),
 *                Field.Mode.NULLABLE → isNullable=true / REQUIRED → false, description →
 *                comment, 1-based ordinalPosition
 *
 *          google-cloud-bigquery 의 Table 객체 체인은 AutoValue/final 클래스라 mock 불가 →
 *          `BigQueryService` layer 만 mock 하고 호출 경로는 verify, DTO 매핑은 Field 입력으로 검증.
 *
 * Rule: DB-A3, PX-I6
 */
@ExtendWith(MockitoExtension.class)
class BigQueryIntrospectionStrategyTest {

    @Mock
    private BigQueryService bigQueryService;

    private BigQueryIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new BigQueryIntrospectionStrategy(bigQueryService);
    }

    @Test
    void supportedTypes_is_BIGQUERY() {
        assertThat(strategy.supportedTypes()).containsExactly(DbType.BIGQUERY);
    }

    @Test
    void defaultSchema_is_not_the_project() {
        DbSource c = conn("myproj");
        assertThat(strategy.defaultSchema(c)).isNull();
    }

    @Test
    void listTables_without_schema_enumerates_all_datasets() {
        DbSource c = conn("myproj");
        when(bigQueryService.listDatasets(c)).thenReturn(List.of("ds1", "ds2"));
        when(bigQueryService.listTables(c, "ds1")).thenReturn(List.of());
        when(bigQueryService.listTables(c, "ds2")).thenReturn(List.of());

        strategy.listTables(c, null);

        verify(bigQueryService).listDatasets(c);
        verify(bigQueryService).listTables(c, "ds1");
        verify(bigQueryService).listTables(c, "ds2");
    }

    @Test
    void listTables_with_schema_skips_listDatasets_and_uses_single_dataset() {
        DbSource c = conn("myproj");
        when(bigQueryService.listTables(c, "ds1")).thenReturn(List.of());

        strategy.listTables(c, "ds1");

        verify(bigQueryService, never()).listDatasets(c);
        verify(bigQueryService).listTables(c, "ds1");
    }

    @Test
    void listTables_rejects_backtick_in_schema() {
        DbSource c = conn("myproj");
        assertThatThrownBy(() -> strategy.listTables(c, "ds`.x"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Invalid identifier");
    }

    @Test
    void listColumns_accepts_korean_table_name() {
        DbSource c = conn("myproj");
        when(bigQueryService.getTableSchema(c, "ds1", "AI_매출"))
                .thenReturn(List.of(Field.of("id", LegacySQLTypeName.INTEGER)));

        assertThat(strategy.listColumns(c, "AI_매출", "ds1")).hasSize(1);
    }

    @Test
    void listColumns_without_schema_throws() {
        DbSource c = conn("myproj");
        assertThatThrownBy(() -> strategy.listColumns(c, "t", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("dataset(schema)");
    }

    @Test
    void listColumns_maps_fields_with_description_and_nullability_and_position() {
        DbSource c = conn("myproj");
        Field nameField = Field.newBuilder("name", LegacySQLTypeName.STRING)
                .setMode(Field.Mode.NULLABLE).setDescription("name desc").build();
        Field ageField = Field.newBuilder("age", LegacySQLTypeName.INTEGER)
                .setMode(Field.Mode.REQUIRED).build();
        when(bigQueryService.getTableSchema(c, "ds1", "t")).thenReturn(List.of(nameField, ageField));

        var cols = strategy.listColumns(c, "t", "ds1");

        assertThat(cols).hasSize(2);
        assertThat(cols.get(0).getColumnName()).isEqualTo("name");
        assertThat(cols.get(0).getIsNullable()).isTrue();
        assertThat(cols.get(0).getComment()).isEqualTo("name desc");
        assertThat(cols.get(0).getOrdinalPosition()).isEqualTo(1);
        assertThat(cols.get(0).getMappedType()).isEqualTo("varchar"); // STRING → varchar

        assertThat(cols.get(1).getColumnName()).isEqualTo("age");
        assertThat(cols.get(1).getIsNullable()).isFalse();
        assertThat(cols.get(1).getOrdinalPosition()).isEqualTo(2);
        assertThat(cols.get(1).getMappedType()).isEqualTo("integer"); // INTEGER → integer
    }

    private DbSource conn(String database) {
        return DbSource.builder().id(1L).dbType(DbType.BIGQUERY).databaseName(database).build();
    }
}
