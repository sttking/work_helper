package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.FieldList;
import com.google.cloud.bigquery.FieldValue;
import com.google.cloud.bigquery.FieldValueList;
import com.google.cloud.bigquery.LegacySQLTypeName;
import com.google.cloud.bigquery.Schema;
import com.google.cloud.bigquery.TableResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `BigQueryService` 의 BQ-specific contract:
 *            (1) `toSqlResult`: BQ 의 nested 타입은 <b>조인 키가
 *                아니므로</b> 캐리어에서 헤더 소스 타입 + 텍스트 값으로
 *                보존된다(적재 시 VARCHAR 로 접힘):
 *                  - REPEATED (ARRAY<T>) → 헤더 `ColumnType.LIST`, 값은 텍스트(String)
 *                  - RECORD (STRUCT) → 헤더 `ColumnType.STRUCT`, 값은 텍스트(String)
 *                  - ARRAY<STRUCT> → 헤더 `LIST`(REPEATED 우선), 값은 텍스트
 *                  - null nested → null (defensive, 자리 보존)
 *            (2) `toSqlResult`: BQ `INTERVAL`/`JSON` 은 `VARCHAR` 로 접히지 않고 헤더 `ColumnType.INTERVAL`/
 *                `ColumnType.JSON` + 소스 표기 문자열 값이 된다 — federation 적재가 그 타입으로 싣게.
 *                ⚠️ 캐리어 이행 전에는 nested 를 Java 컨테이너(List/Map)로 재귀 변환했으나(그 invariant
 *                는 삭제됨), 이제 헤더가 소스 타입을 무손실로 싣고 값은 텍스트로 보존한다.
 *
 *            (3) `toSqlResult`: BQ `TIMESTAMP` 의 원시 값은 에폭 초 숫자 텍스트다 — 시간대 있는 순간(UTC `OffsetDateTime`)
 *                으로 바뀌어야 TIMESTAMPTZ 적재가 읽는다. `DATETIME` 은 시간대 없는 ISO 텍스트 그대로.
 *
 *          Purpose: refactor-safety — `getBigQueryClient` 가 invalid
 *          credential path 에서 RuntimeException 으로 fail-fast (silent null client 방지) — 키 폴더 밖 경로는
 *          경로를 싣지 않고 거절하고, 키 칸이 비면 ADC 로 떨어지지 않고 거절한다.
 */
@ExtendWith(MockitoExtension.class)
public class BigQueryServiceTest {

    @InjectMocks
    private BigQueryService bigQueryService;

    @BeforeEach
    public void setUp() {
        ReflectionTestUtils.setField(bigQueryService, "bigQueryRegion", "asia-northeast3");
    }

    // --- executeQuery: integration-like tests skipped (requires actual BigQuery client) ---

    @Test
    public void testGetBigQueryClient_InvalidCredentials_ThrowsRuntimeException() {
        // Given
        DbSource dbConnection = DbSource.builder()
                .id(999L)
                .databaseName("nonexistent-project")
                .dbUserPw("/nonexistent/path/key.json")
                .build();

        // When & Then
        assertThatThrownBy(() -> bigQueryService.getBigQueryClient(dbConnection))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    public void testGetBigQueryClient_KeyFileOutsideKeyFolder_RefusedWithoutItsPath() {
        DbSource dbConnection = DbSource.builder()
                .id(998L)
                .databaseName("nonexistent-project")
                .dbUserPw("/nonexistent/path/key.json")
                .build();

        assertThatThrownBy(() -> bigQueryService.getBigQueryClient(dbConnection))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source 키 폴더")
                .hasMessageNotContaining("/nonexistent/path");
    }

    @Test
    public void testGetBigQueryClient_EmptyKeySlot_RefusesApplicationDefaultCredentials() {
        DbSource dbConnection = DbSource.builder()
                .id(997L)
                .databaseName("nonexistent-project")
                .build();

        assertThatThrownBy(() -> bigQueryService.getBigQueryClient(dbConnection))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("QUVI_BIGQUERY_ADC_ENABLED");
    }

    // --- toSqlResult: nested BQ 타입 → LIST/STRUCT 헤더 + 텍스트 값 ---
    // ⚠️ 캐리어 이행으로 nested → Java 컨테이너(List/Map) 재귀 변환은 삭제됐다. 이제 헤더가 소스 타입
    //    (LIST/STRUCT)을 무손실로 싣고 값은 텍스트로 보존된다(조인 키 아님 — 적재 시 VARCHAR).

    @Test
    public void testToSqlResult_RepeatedField_HeaderIsListValueIsText() {
        // Given: ARRAY<STRING>
        Field arrayField = Field.newBuilder("tags", LegacySQLTypeName.STRING)
                .setMode(Field.Mode.REPEATED)
                .build();
        Schema schema = Schema.of(arrayField);

        FieldValueList row = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.REPEATED, Arrays.asList(
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "a"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "b")
                ))),
                FieldList.of(arrayField)
        );

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        // When
        SqlResult result = BigQueryService.toSqlResult(tableResult);

        // Then: 헤더 소스 타입 LIST, 값은 텍스트(String)로 보존
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.LIST);
        assertThat(result.value(result.rows().get(0), "tags")).isInstanceOf(String.class);
    }

    @Test
    public void testToSqlResult_Struct_HeaderIsStructValueIsText() {
        // Given: STRUCT<name STRING, age INT64>
        Field nameSub = Field.of("name", LegacySQLTypeName.STRING);
        Field ageSub = Field.of("age", LegacySQLTypeName.INTEGER);
        Field structField = Field.newBuilder("person", LegacySQLTypeName.RECORD, nameSub, ageSub)
                .setMode(Field.Mode.NULLABLE)
                .build();
        Schema schema = Schema.of(structField);

        FieldValueList structValue = FieldValueList.of(
                Arrays.asList(
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "alice"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "30")
                ),
                FieldList.of(nameSub, ageSub)
        );
        FieldValueList row = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.RECORD, structValue)),
                FieldList.of(structField)
        );

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        // When
        SqlResult result = BigQueryService.toSqlResult(tableResult);

        // Then: 헤더 소스 타입 STRUCT, 값은 텍스트(더는 Java Map 으로 재귀 변환하지 않음)
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.STRUCT);
        assertThat(result.value(result.rows().get(0), "person")).isInstanceOf(String.class);
    }

    @Test
    public void testToSqlResult_ArrayOfStructs_HeaderIsListValueIsText() {
        // Given: ARRAY<STRUCT<...>> — REPEATED 가 STRUCT 보다 우선 → 헤더 LIST
        Field titleSub = Field.of("title", LegacySQLTypeName.STRING);
        Field orderSub = Field.of("order", LegacySQLTypeName.INTEGER);
        Field stepsField = Field.newBuilder("steps", LegacySQLTypeName.RECORD, titleSub, orderSub)
                .setMode(Field.Mode.REPEATED)
                .build();
        Schema schema = Schema.of(stepsField);

        FieldList stepSubFields = FieldList.of(titleSub, orderSub);
        FieldValue elem1 = FieldValue.of(FieldValue.Attribute.RECORD, FieldValueList.of(
                Arrays.asList(
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "first"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "1")
                ),
                stepSubFields
        ));
        FieldValue elem2 = FieldValue.of(FieldValue.Attribute.RECORD, FieldValueList.of(
                Arrays.asList(
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "second"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "2")
                ),
                stepSubFields
        ));
        FieldValueList row = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.REPEATED, Arrays.asList(elem1, elem2))),
                FieldList.of(stepsField)
        );

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        // When
        SqlResult result = BigQueryService.toSqlResult(tableResult);

        // Then: REPEATED 우선 → LIST, 값은 텍스트
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.LIST);
        assertThat(result.value(result.rows().get(0), "steps")).isInstanceOf(String.class);
    }

    @Test
    public void testToSqlResult_NullRepeated_ValueIsNull() {
        // Given: null ARRAY<STRING> — 자리는 지키되 값은 null (defensive)
        Field arrayField = Field.newBuilder("tags", LegacySQLTypeName.STRING)
                .setMode(Field.Mode.REPEATED)
                .build();
        Schema schema = Schema.of(arrayField);

        FieldValueList row = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.PRIMITIVE, null)),
                FieldList.of(arrayField)
        );

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        // When
        SqlResult result = BigQueryService.toSqlResult(tableResult);

        // Then: 헤더는 LIST(스키마 보존), 값은 null
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.LIST);
        assertThat(result.value(result.rows().get(0), "tags")).isNull();
    }

    @Test
    public void testToSqlResult_NestedStruct_HeaderIsStructValueIsText() {
        // Given: STRUCT<inner STRUCT<value STRING>> — 최상위 STRUCT 헤더, 값은 텍스트(재귀 변환 없음)
        Field valueLeaf = Field.of("value", LegacySQLTypeName.STRING);
        Field innerStruct = Field.newBuilder("inner", LegacySQLTypeName.RECORD, valueLeaf)
                .setMode(Field.Mode.NULLABLE)
                .build();
        Field outerStruct = Field.newBuilder("outer", LegacySQLTypeName.RECORD, innerStruct)
                .setMode(Field.Mode.NULLABLE)
                .build();
        Schema schema = Schema.of(outerStruct);

        FieldValueList innerVal = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.PRIMITIVE, "deep")),
                FieldList.of(valueLeaf)
        );
        FieldValueList outerVal = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.RECORD, innerVal)),
                FieldList.of(innerStruct)
        );
        FieldValueList row = FieldValueList.of(
                Collections.singletonList(FieldValue.of(FieldValue.Attribute.RECORD, outerVal)),
                FieldList.of(outerStruct)
        );

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        // When
        SqlResult result = BigQueryService.toSqlResult(tableResult);

        // Then
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.STRUCT);
        assertThat(result.value(result.rows().get(0), "outer")).isInstanceOf(String.class);
    }

    @Test
    public void testToSqlResult_IntervalAndJson_HeaderKeepsTypeValueIsSourceText() {
        Field interval = Field.of("wait", LegacySQLTypeName.INTERVAL);
        Field json = Field.of("doc", LegacySQLTypeName.JSON);
        Schema schema = Schema.of(interval, json);
        FieldValueList row = FieldValueList.of(
                Arrays.asList(FieldValue.of(FieldValue.Attribute.PRIMITIVE, "1-2 -3 4:5:6.5"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "{\"a\":[1,2]}")),
                FieldList.of(interval, json));

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        SqlResult result = BigQueryService.toSqlResult(tableResult);

        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.INTERVAL);
        assertThat(result.columns().get(1).type()).isEqualTo(ColumnType.JSON);
        assertThat(result.value(result.rows().get(0), "wait")).isEqualTo("1-2 -3 4:5:6.5");
        assertThat(result.value(result.rows().get(0), "doc")).isEqualTo("{\"a\":[1,2]}");
    }

    @Test
    public void testToSqlResult_Timestamp_ValueIsUtcInstantNotEpochText() {
        Field ts = Field.of("created", LegacySQLTypeName.TIMESTAMP);
        Field dt = Field.of("local", LegacySQLTypeName.DATETIME);
        Schema schema = Schema.of(ts, dt);
        FieldValueList row = FieldValueList.of(
                Arrays.asList(FieldValue.of(FieldValue.Attribute.PRIMITIVE, "1.700000000123456E9"),
                        FieldValue.of(FieldValue.Attribute.PRIMITIVE, "2023-11-14T22:13:20.123456")),
                FieldList.of(ts, dt));

        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(schema);
        when(tableResult.iterateAll()).thenReturn(Collections.singletonList(row));

        SqlResult result = BigQueryService.toSqlResult(tableResult);

        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.TIMESTAMP_TZ);
        assertThat(result.value(result.rows().get(0), "created"))
                .isEqualTo(OffsetDateTime.parse("2023-11-14T22:13:20.123456Z"));
        assertThat(result.value(result.rows().get(0), "local")).isEqualTo("2023-11-14T22:13:20.123456");
    }
}
