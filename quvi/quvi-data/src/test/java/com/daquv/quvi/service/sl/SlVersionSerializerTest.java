package com.daquv.quvi.service.sl;

import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.JsonMaps.listAt;
import static com.daquv.quvi.fixture.JsonMaps.mapAt;
import static com.daquv.quvi.service.sl.SlTestFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `SlVersionSerializer.serialize` 의 SL → manifest JSON 형식 contract.
 *          이 JSON 이 SQL 분석의 입력 (`semantic_layer` 인자) 이라 파서
 *          rewriting / comparison_sites 추출 contract 와 정합 필수.
 *            (1) Top-level keys: `semantic_tables / expressions / join_graph / saved_queries`
 *                — `saved_queries` 는 빈 list (legacy reserved key, removal 시 client breaking).
 *            (2) **EXCLUDED visibility 은 `elements` 에서 제외** — 분석 입력에 새지 않도록. 대신
 *                `inactive_elements` 에 물리 이름과 남은 Masking·암호화 값만 실린다.
 *            (3) `node_relation` 매핑: `alias` ↔ tableName, `schema_name` ↔ schemaName,
 *                `database` ↔ dbName. fully-qualified table identifier 조립.
 *            (4) **빈 문자열 → null 정규화**: blank description / column 은 manifest 에 null
 *                로 들어가도록 (빈 문자열이면 식별자 0-length 로 오해된다).
 *            (5) join 없으면 `join_graph` 가 *null* (빈 객체 아님 — 분석이 `if join_graph`
 *                분기에서 short-circuit).
 *            (6) join edge 는 `name` + `expr` 만 — legacy `join_type`·`description` 키 출력 금지
 *                (v1.6.0 single-expr schema 직접 적용. 남기면 분석이 ignore 한다 해도
 *                manifest 가 dual-spec 상태로 drift).
 *            (7) `node_relation.database`(catalog) 유도:
 *                model.dbName override > PROXY+3part(BigQuery/Snowflake/Databricks) DbSource 의
 *                databaseName(유효 식별자일 때) > null(2-part). 일반 JDBC/PG 는 미주입, 무효
 *                식별자(label)는 유도 안 함.
 *
 * Rule: SL-I16
 */
@ExtendWith(MockitoExtension.class)
class SlVersionSerializerTest {

    @Mock
    private SemanticTableRepository tableRepository;

    @Mock
    private SemanticColumnRepository columnRepository;

    @Mock
    private SemanticExpressionRepository expressionRepository;

    @Mock
    private SemanticJoinRepository joinRepository;

    @Mock
    private SemanticAccessRuleRepository accessRuleRepository;

    @Mock
    private DbSourceRepository dbConnectionRepository;

    @Mock
    private UniverseSourceRepository universeSourceRepository;

    @Mock
    private InformationSchemaService informationSchemaService;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private ColumnDescriptionHelper columnDescriptionHelper;

    @Mock
    private LayerVersionRepository layerVersionRepository;

    @InjectMocks
    private SlVersionSerializer serializer;

    // Access Rule 없음이 기본값 — 모델당 N행, 미설정이면 직렬화 안 함. 모델이 있는 테스트에서만
    // 호출되므로 lenient (모델 없는 테스트는 tableIds.isEmpty() 단락으로 미호출).
    @BeforeEach
    void stubNoAccess() {
        lenient().when(accessRuleRepository
                .findByVersionIdAndTableIdInOrderByAccessRuleIdAsc(anyLong(), anyList()))
                .thenReturn(List.of());
    }

    // ===== serialize =====

    @Test
    @DisplayName("serialize는 semantic_tables, expressions, join_graph, saved_queries를 포함한다")
    void serialize_producesCorrectTopLevelKeys() {
        // Given
        stubEmptyVersion();

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        assertThat(result).containsKeys("semantic_tables", "expressions", "join_graph", "saved_queries");
        assertThat((List<?>) result.get("saved_queries")).isEmpty();
    }

    @Test
    @DisplayName("Semantic Table 이 1000개를 넘는 Version 도 column·Access Rule 을 IN 한도 안에서 묻고 전량 직렬화한다")
    void serialize_asksInChunksWhenVersionHasOver1000Tables() {
        // property — Oracle 은 IN 인자가 1000개를 넘으면 실패한다
        int tableCount = 1_100;
        List<SemanticTable> tables = new ArrayList<>();
        for (long id = 1; id <= tableCount; id++) {
            tables.add(createTable(id, "T" + id, "t" + id));
        }
        List<Integer> askedSizes = new ArrayList<>();
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(tables);
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), anyList())).thenAnswer(call -> {
            List<Long> ids = call.getArgument(1);
            askedSizes.add(ids.size());
            return ids.stream().map(id -> createColumn(id * 10, id, "c" + id, "c" + id)).toList();
        });
        when(accessRuleRepository.findByVersionIdAndTableIdInOrderByAccessRuleIdAsc(eq(VERSION_ID), anyList()))
                .thenAnswer(call -> {
                    List<Long> ids = call.getArgument(1);
                    askedSizes.add(ids.size());
                    return List.of();
                });
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        List<Map<String, Object>> serialized = listAt(serializer.serialize(VERSION_ID), "semantic_tables");

        assertThat(serialized).hasSize(tableCount);
        assertThat(serialized).allSatisfy(t -> assertThat(listAt(t, "columns")).hasSize(1));
        assertThat(askedSizes).isNotEmpty().allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
        assertThat(askedSizes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(tableCount * 2);
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("EXCLUDED 타입 element는 직렬화에서 제외된다")
    void serialize_excludesColumnsWithExcludedType() {
        // Given
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn included = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn excluded = createColumn(11L, 1L, "region",
                ColumnVisibility.EXCLUDED, "string", "region");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of(included, excluded));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        List<Map<String, Object>> models = listAt(result, "semantic_tables");
        Map<String, Object> orderTable = models.get(0);
        List<Map<String, Object>> elements = listAt(orderTable, "columns");

        assertThat(elements).hasSize(1);
        assertThat(elements.get(0).get("name")).isEqualTo("amount");
    }

    @Test
    @DisplayName("숨긴 element 는 inactive 칸에만 실린다 — 물리 이름과 남은 Masking·암호화 값을 들고")
    void serialize_carriesInactiveColumnsApart() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn included = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn excluded = createColumn(11L, 1L, "region",
                ColumnVisibility.EXCLUDED, "string", "region_cd");
        ReflectionTestUtils.setField(excluded, "encKey", "PA");
        ReflectionTestUtils.setField(excluded, "maskLevel", MaskLevel.HIDE_FROM_USERS);

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L)))
                .thenReturn(List.of(included, excluded));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        Map<String, Object> orderTable = listAt(serializer.serialize(VERSION_ID), "semantic_tables").get(0);
        List<Map<String, Object>> inactive = listAt(orderTable, "inactive_columns");

        assertThat(listAt(orderTable, "columns")).extracting(e -> e.get("name")).containsExactly("amount");
        assertThat(inactive).hasSize(1);
        assertThat(inactive.get(0)).containsEntry("column", "region_cd").containsEntry("enc_key", "PA")
                .containsEntry("mask_level", "HIDE_FROM_USERS").containsEntry("visibility", "EXCLUDED");
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("INCLUDED 타입 element가 모두 elements에 포함된다")
    void serialize_includesAllActiveVisibilities() {
        // Given
        SemanticTable model = createTable(1L, "Products", "products");
        SemanticColumn dim = createDimension(10L, 1L, "category", "category");
        SemanticColumn msr = createColumn(11L, 1L, "price", "price");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of(dim, msr));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        List<Map<String, Object>> models = listAt(result, "semantic_tables");
        Map<String, Object> productModel = models.get(0);
        List<Map<String, Object>> elements = listAt(productModel, "columns");

        assertThat(elements).hasSize(2);
        assertThat(elements).extracting(e -> e.get("name"))
                .containsExactlyInAnyOrder("category", "price");
    }

    /** 가산성은 질의 경로에 소비자가 없다 — 이 manifest 는 프롬프트·SQL 조립의 입력이라, 실리는 순간 역할 사전 분류가 된다. */
    @Test
    @DisplayName("가산성은 manifest 에 실리지 않는다 — 선언 유무가 직렬화 결과를 바꾸지 않는다")
    void serialize_additivityNeverReachesManifest() {
        SemanticTable model = createTable(1L, "Products", "products");
        SemanticColumn declared = createColumn(11L, 1L, "price", "price");
        declared.updateAdditivity(ColumnAdditivity.NON_ADDITIVE.name());
        SemanticColumn undeclared = createColumn(11L, 1L, "price", "price");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of(declared));
        Map<String, Object> withDeclared = serializer.serialize(VERSION_ID);
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of(undeclared));
        Map<String, Object> withUndeclared = serializer.serialize(VERSION_ID);

        assertThat(withDeclared).isEqualTo(withUndeclared);
        assertThat(withDeclared.toString()).doesNotContainIgnoringCase("additiv");
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("model의 tableName/schemaName/dbName이 node_relation에 매핑된다")
    void serialize_tableContainsNodeRelation() {
        // Given
        SemanticTable model = createTableFull(1L, VERSION_ID, "Orders",
                "Order data", "mydb", "public", "orders");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        List<Map<String, Object>> models = listAt(result, "semantic_tables");
        Map<String, Object> nodeRelation = mapAt(models.get(0), "node_relation");
        assertThat(nodeRelation.get("alias")).isEqualTo("orders");
        assertThat(nodeRelation.get("schema_name")).isEqualTo("public");
        assertThat(nodeRelation.get("database")).isEqualTo("mydb");
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("빈 문자열 description/expr은 null로 변환된다")
    void serialize_blankFieldsBecomesNull() {
        // Given
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "");
        ReflectionTestUtils.setField(element, "column", "  ");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(1L))).thenReturn(List.of(element));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        List<Map<String, Object>> models = listAt(result, "semantic_tables");
        List<Map<String, Object>> elements = listAt(models.get(0), "columns");
        assertThat(elements.get(0).get("description")).isNull();
        assertThat(elements.get(0).get("column")).isNull();
    }

    @Test
    @DisplayName("조인이 없으면 join_graph는 null이다")
    void serialize_joinGraphNullWhenNoJoins() {
        // Given
        stubEmptyVersion();

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        assertThat(result.get("join_graph")).isNull();
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("조인 edge에 name, expr(설명 주석 포함)이 포함되고 join_type·description 키는 출력되지 않는다")
    void serialize_joinEdgeFields() {
        // Given
        SemanticJoin join = createJoinFull(1L, VERSION_ID,
                "LEFT JOIN Products ON Orders.product_id = Products.id", "Join description");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(join));

        // When
        Map<String, Object> result = serializer.serialize(VERSION_ID);

        // Then
        Map<String, Object> joinGraph = mapAt(result, "join_graph");
        List<Map<String, Object>> edges = listAt(joinGraph, "edges");
        Map<String, Object> edge = edges.get(0);

        assertThat(edge.get("name")).isEqualTo("join_1");
        assertThat(edge.get("expr"))
                .isEqualTo("/* Join description */\nLEFT JOIN Products ON Orders.product_id = Products.id");
        assertThat(edge).doesNotContainKeys("join_type", "description");
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("설명 주석이 없으면 edge 의 expr 은 SQL 그대로다")
    void serialize_joinNullDescription() {
        SemanticJoin join = createJoinFull(1L, VERSION_ID,
                "CROSS JOIN calendar", null);

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(join));

        Map<String, Object> result = serializer.serialize(VERSION_ID);
        Map<String, Object> joinGraph = mapAt(result, "join_graph");
        List<Map<String, Object>> edges = listAt(joinGraph, "edges");
        assertThat(edges.get(0).get("expr")).isEqualTo("CROSS JOIN calendar");
        assertThat(edges.get(0)).doesNotContainKey("description");
    }

    // ===== catalog(database) DbSource 유도 =====

    @Test
    @DisplayName("model.dbName이 없으면 PROXY+3part 연결의 databaseName이 catalog로 유도된다")
    void serialize_customPlus3part_derivesCatalogFromConnection() {
        // Given: PROXY+BigQuery DbSource(유효 catalog databaseName), model은 dbName 미설정
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("my-proj");
        stubTableWithConnection(createTable(1L, "Orders", "orders"), conn);

        // When / Then
        assertThat(catalogOf(serializer.serialize(VERSION_ID))).isEqualTo("my-proj");
    }

    @Test
    @DisplayName("일반 JDBC(PostgreSQL) 연결은 databaseName이 있어도 catalog를 주입하지 않는다")
    void serialize_jdbcConnection_noCatalogInjection() {
        // Given: JDBC PostgreSQL — URL이 이미 DB를 스코프(PG는 catalog 채우면 cross-database 오류)
        DbSource conn = ConnectionFixtures.createConnection(
                Long.valueOf(DB_CONNECTION_ID), DbType.POSTGRESQL);
        conn.setDatabaseName("salesdb");
        stubTableWithConnection(createTable(1L, "Orders", "orders"), conn);

        // When / Then: 게이트 제외 → catalog null(2-part)
        assertThat(catalogOf(serializer.serialize(VERSION_ID))).isNull();
    }

    @Test
    @DisplayName("model.dbName override는 연결 fallback보다 우선한다")
    void serialize_tableDbName_overridesConnectionCatalog() {
        // Given: PROXY+BigQuery DbSource catalog=conn-proj, 그러나 model에 dbName=model-proj
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("conn-proj");
        SemanticTable model = createTableFull(1L, VERSION_ID, "Orders", null, "model-proj", "public", "orders");
        stubTableWithConnection(model, conn);

        // When / Then
        assertThat(catalogOf(serializer.serialize(VERSION_ID))).isEqualTo("model-proj");
    }

    @Test
    @DisplayName("연결 databaseName이 유효 식별자가 아니면(예: 표시 label) catalog로 유도하지 않는다")
    void serialize_invalidCatalogIdentifier_notDerived() {
        // Given: PROXY+BigQuery DbSource 이지만 databaseName이 공백 포함 label
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("Custom API");
        stubTableWithConnection(createTable(1L, "Orders", "orders"), conn);

        // When / Then: 깨진 3-part 방출 방지 → null
        assertThat(catalogOf(serializer.serialize(VERSION_ID))).isNull();
    }

    @Test
    @DisplayName("manifest 는 그 version 의 Universe 가 묶은 DB 소스 수를 싣는다 — semantic table 이 한 소스에만 있어도")
    void serialize_carriesTheUniverseSourceCount() {
        stubTableWithConnection(createTable(1L, "Orders", "orders"), ConnectionFixtures.createProxyConnection());
        when(layerVersionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(1L).build()));
        when(universeSourceRepository.findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(1L, UniverseSourceKind.DB))
                .thenReturn(List.of(binding(), binding()));

        assertThat(serializer.serialize(VERSION_ID)).containsEntry("universe_source_count", 2);
    }

    // ===== Helper =====

    private void stubTableWithConnection(SemanticTable model, DbSource conn) {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(VERSION_ID, List.of(model.getTableId()))).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(universeSourceRepository.findById(UNIVERSE_SOURCE_ID)).thenReturn(Optional.of(binding()));
        when(dbConnectionRepository.findById(Long.valueOf(DB_CONNECTION_ID))).thenReturn(Optional.of(conn));
    }

    /** 좌표가 가리키는 binding — sourceId 가 곧 그 소스의 DbSource 이다. */
    private static UniverseSource binding() {
        return UniverseSource.builder()
                .universeId(1L)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(Long.valueOf(DB_CONNECTION_ID))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static String catalogOf(Map<String, Object> manifest) {
        List<Map<String, Object>> models = (List<Map<String, Object>>) manifest.get("semantic_tables");
        Map<String, Object> nodeRelation = (Map<String, Object>) models.get(0).get("node_relation");
        return (String) nodeRelation.get("database");
    }

    private void stubEmptyVersion() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
    }
}
