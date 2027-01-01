package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaListDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.config.observability.SlowLogProperties;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.ProxyService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `InformationSchemaService` 의 dialect routing + schema resolution priority.
 *          dialect 별 실제 SQL 동작은 strategy 구현체 테스트 (`*IntrospectionStrategyTest`) 가
 *          담당하고 본 서비스는 *dispatch 정합성* 만 잠근다.
 *            (1) **DbType routing**: dbType=ORACLE → oracleStrategy, dbType=POSTGRESQL →
 *                pgStrategy. 다른 strategy 호출 0회 (silent multi-dispatch 차단).
 *            (2) **Unsupported dbType**: strategy 없는 type → BusinessException
 *                ("Unsupported DB type"). silent skip 차단. SDK 로 붙는 dialect(BIGQUERY)도 빠지지 않는다 —
 *                직결이면 그 dialect 에 등록된 전략으로, PROXY 면 다른 dialect 와 같이 gateway 로 간다.
 *            (3) **Connection not found**: id missing → BusinessException ("DB Connection not
 *                found"). fail-fast 진단.
 *            (4) **Schema resolution priority chain**: filter (caller 명시 인자) > schemaName
 *                (DbSource 컬럼) > `strategy.defaultSchema()` (PG → "public" 등).
 *                  - filter non-blank → 그대로 사용
 *                  - filter blank → schemaName fallback
 *                  - 양쪽 blank → strategy.defaultSchema() — transport 가 방언의 관례 기본값을 쓸 수 있을 때만.
 *                    PROXY 는 쓰지 않고(gateway 의 session 이 정한다) 그 까닭을 화면에 실을 문장으로 낸다.
 *                priority 깨지면 운영자가 admin UI 에서 schema 명시한 의도가 silent 무시됨.
 *            (5) `getDefaultSchema` 는 filter 무시 + 같은 priority chain.
 *            (6) public `resolveSchema(filter, conn)` 도 같은 priority — 외부 caller 가 같은
 *                정책 재사용 가능 (편의 API).
 *            (7) **Duplicate strategy detection**: 같은 dbType 에 두 strategy 등록 시
 *                IllegalStateException ("Duplicate IntrospectionStrategy for POSTGRESQL")
 *                bean wiring 실수 fail-fast — silent override 차단.
 *            (8) introspection 한 건이 임계(app.slow-log.introspection-threshold-ms)를 넘으면
 *                `SLOW INTROSPECTION <ms>ms …` WARN 한 줄, 넘지 않으면 아무것도 남기지 않는다
 *                (observability.md I1·I2 — 기본 켜짐, 임계 초과분만). 임계 0 이면 전량 = 호출 횟수를 센다.
 *                신호는 table·column 목록 조회만 덮는다 — schema 목록 조회는 임계 0 에서도 남기지 않는다.
 *
 * Rule: DB-A3, DB-C7, OBS-A1, OBS-C1, OBS-I2, PX-I6
 */
@ExtendWith(MockitoExtension.class)
@Isolated
class InformationSchemaServiceTest {

    @Mock
    private DbSourceRepository dbConnectionRepository;

    @Mock
    private IntrospectionStrategy pgStrategy;
    @Mock
    private IntrospectionStrategy oracleStrategy;
    @Mock
    private ProxyIntrospectionStrategy proxyStrategy;

    private InformationSchemaService service;

    @BeforeEach
    void setUp() {
        lenient().when(pgStrategy.supportedTypes()).thenReturn(Set.of(DbType.POSTGRESQL));
        lenient().when(oracleStrategy.supportedTypes()).thenReturn(Set.of(DbType.ORACLE));
        lenient().when(proxyStrategy.supportedTypes()).thenReturn(Set.of());
        service = new InformationSchemaService(dbConnectionRepository,
                List.of(pgStrategy, oracleStrategy, proxyStrategy), proxyStrategy, slowLog(0));
        service.init();
    }

    private DbSource conn(Long id, DbType type) {
        return DbSource.builder().id(id).dbType(type).databaseName("mydb").build();
    }

    // ── (8) introspection 슬로우 신호 ──

    private static SlowLogProperties slowLog(long introspectionThresholdMs) {
        return new SlowLogProperties(true, 3000, 1000, 100, introspectionThresholdMs);
    }

    private List<ILoggingEvent> captureWarnings(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(InformationSchemaService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
    }

    @Test
    void slow_introspection_logs_one_warn_line_with_elapsed_first() {
        // 임계 0 = 전량 — 원인 추적 중 호출 횟수를 세는 설정과 같다
        DbSource pgConn = conn(2L, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(2L)).thenReturn(Optional.of(pgConn));
        when(pgStrategy.listTables(eq(pgConn), any())).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("a").build(),
                DbTableMetadataDto.builder().tableName("b").build()));

        List<ILoggingEvent> warns = captureWarnings(() -> service.getTables(2L, "public"));

        assertThat(warns).extracting(ILoggingEvent::getFormattedMessage).singleElement()
                .satisfies(msg -> assertThat(msg)
                        .matches("SLOW INTROSPECTION \\d+ms tables connectionId=2 schema=public target=\\* rows=2"));
    }

    @Test
    void fast_introspection_below_threshold_logs_nothing() {
        InformationSchemaService quiet = new InformationSchemaService(dbConnectionRepository,
                List.of(pgStrategy, oracleStrategy, proxyStrategy), proxyStrategy, slowLog(60_000));
        quiet.init();
        DbSource pgConn = conn(2L, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(2L)).thenReturn(Optional.of(pgConn));
        when(pgStrategy.listTables(eq(pgConn), any())).thenReturn(List.of());

        List<ILoggingEvent> warns = captureWarnings(() -> quiet.getTables(2L, "public"));

        assertThat(warns).isEmpty();
    }

    @Test
    void schema_list_lookup_emits_no_introspection_signal() {
        DbSource pgConn = conn(2L, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(2L)).thenReturn(Optional.of(pgConn));
        when(pgStrategy.listSchemas(pgConn)).thenReturn(Optional.of(List.of(new DbSchemaSummaryDto("public", 2))));

        List<ILoggingEvent> warns = captureWarnings(() -> service.getSchemas(2L));

        assertThat(warns).isEmpty();
    }

    // ── Routing ──

    @Test
    void getTables_routes_to_strategy_by_dbType() {
        DbSource oracleConn = conn(1L, DbType.ORACLE);
        when(dbConnectionRepository.findById(1L)).thenReturn(Optional.of(oracleConn));
        List<DbTableMetadataDto> expected = List.of(DbTableMetadataDto.builder().tableName("T").build());
        when(oracleStrategy.listTables(eq(oracleConn), any())).thenReturn(expected);

        List<DbTableMetadataDto> result = service.getTables(1L, "QVDEV");

        assertThat(result).isEqualTo(expected);
        verify(oracleStrategy).listTables(oracleConn, "QVDEV");
        verify(pgStrategy, never()).listTables(any(), any());
    }

    @Test
    void getColumns_routes_to_strategy_by_dbType() {
        DbSource pgConn = conn(2L, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(2L)).thenReturn(Optional.of(pgConn));
        List<DbColumnMetadataDto> expected = List.of(DbColumnMetadataDto.builder().columnName("c").build());
        when(pgStrategy.listColumns(eq(pgConn), eq("users"), any())).thenReturn(expected);

        List<DbColumnMetadataDto> result = service.getColumns(2L, "users", "public");

        assertThat(result).isEqualTo(expected);
        verify(pgStrategy).listColumns(pgConn, "users", "public");
        verify(oracleStrategy, never()).listColumns(any(), any(), any());
    }

    @Test
    void unsupported_dbType_throws_BusinessException() {
        DbSource myConn = conn(3L, DbType.MYSQL);
        when(dbConnectionRepository.findById(3L)).thenReturn(Optional.of(myConn));

        assertThatThrownBy(() -> service.getTables(3L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Unsupported DB type");
    }

    @Test
    void sdk_dialects_route_like_any_other_dialect() {
        List<DbType> sdkTypes = Arrays.stream(DbType.values())
                .filter(t -> t.directDriver() == DbType.DirectDriver.SDK).toList();
        assertThat(sdkTypes).contains(DbType.BIGQUERY);

        long id = 4L;
        for (DbType type : sdkTypes) {
            IntrospectionStrategy sdkStrategy = mock(IntrospectionStrategy.class);
            when(sdkStrategy.supportedTypes()).thenReturn(Set.of(type));
            InformationSchemaService withSdk = serviceWith(sdkStrategy);

            DbSource direct = DbSource.builder().id(id).dbType(type).databaseName("proj").build();
            when(dbConnectionRepository.findById(id)).thenReturn(Optional.of(direct));
            withSdk.getTables(id, "ds");
            withSdk.getColumns(id, "t", "ds");
            verify(sdkStrategy).listTables(direct, "ds");
            verify(sdkStrategy).listColumns(direct, "t", "ds");
            id++;

            DbSource viaProxy = DbSource.builder().id(id).dbType(type)
                    .connectionType(ConnectionType.PROXY).databaseName("proj").build();
            when(dbConnectionRepository.findById(id)).thenReturn(Optional.of(viaProxy));
            withSdk.getTables(id, "ds");
            verify(proxyStrategy).listTables(viaProxy, "ds");
            id++;
        }
    }

    private InformationSchemaService serviceWith(IntrospectionStrategy extra) {
        InformationSchemaService s = new InformationSchemaService(dbConnectionRepository,
                List.of(pgStrategy, oracleStrategy, proxyStrategy, extra), proxyStrategy, slowLog(0));
        s.init();
        return s;
    }

    @Test
    void delegated_only_dialect_is_still_introspected_through_the_gateway() {
        DbSource dbx = DbSource.builder().id(5L).dbType(DbType.DATABRICKS)
                .connectionType(ConnectionType.PROXY).databaseName("cat").build();
        when(dbConnectionRepository.findById(5L)).thenReturn(Optional.of(dbx));
        when(proxyStrategy.listTables(eq(dbx), any())).thenReturn(List.of());

        service.getTables(5L, "s");

        verify(proxyStrategy).listTables(dbx, "s");
    }

    @Test
    void findConnection_not_found_throws() {
        when(dbConnectionRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getTables(99L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source 를 찾을 수 없습니다");
    }

    // ── resolveSchema priority: filter > schemaName > strategy.defaultSchema ──

    @Test
    void resolveSchema_prefers_explicit_filter() {
        DbSource c = conn(10L, DbType.POSTGRESQL);
        c.setSchemaName("from_column");

        when(dbConnectionRepository.findById(10L)).thenReturn(Optional.of(c));
        when(pgStrategy.listTables(eq(c), any())).thenReturn(List.of());

        service.getTables(10L, "from_filter");
        verify(pgStrategy).listTables(c, "from_filter");
    }

    @Test
    void resolveSchema_falls_back_to_schemaName_when_filter_blank() {
        DbSource c = conn(11L, DbType.POSTGRESQL);
        c.setSchemaName("from_column");

        when(dbConnectionRepository.findById(11L)).thenReturn(Optional.of(c));
        when(pgStrategy.listTables(eq(c), any())).thenReturn(List.of());

        service.getTables(11L, "   ");
        verify(pgStrategy).listTables(c, "from_column");
    }

    @Test
    void resolveSchema_falls_back_to_strategy_default_when_both_blank() {
        DbSource c = conn(12L, DbType.POSTGRESQL);
        c.setSchemaName(null);

        when(dbConnectionRepository.findById(12L)).thenReturn(Optional.of(c));
        when(pgStrategy.defaultSchema(c)).thenReturn("public");
        when(pgStrategy.listTables(eq(c), any())).thenReturn(List.of());

        service.getTables(12L, null);
        verify(pgStrategy).listTables(c, "public");
    }

    @Test
    void getDefaultSchema_ignores_filter_and_uses_priority_chain() {
        DbSource c = conn(13L, DbType.POSTGRESQL);
        c.setSchemaName(null);
        when(dbConnectionRepository.findById(13L)).thenReturn(Optional.of(c));
        when(pgStrategy.defaultSchema(c)).thenReturn("public");

        assertThat(service.getDefaultSchema(13L)).isEqualTo("public");
    }

    // ── getDefaultCatalog: import Database 칸 prefill 게이트 ──
    // schema 기본값과 달리 catalog 는 아무 값이나 채우면 PG 에서 깨지므로, PROXY+3part+유효 식별자에만 값.

    @Test
    void getDefaultCatalog_returns_databaseName_for_custom_3part_family() {
        DbSource c = DbSource.builder().id(20L)
                .dbType(DbType.DATABRICKS)
                .connectionType(ConnectionType.PROXY)
                .databaseName("prod_catalog").build();
        when(dbConnectionRepository.findById(20L)).thenReturn(Optional.of(c));

        assertThat(service.getDefaultCatalog(20L)).isEqualTo("prod_catalog");
    }

    @Test
    void getDefaultCatalog_null_for_jdbc_connection() {
        // 일반 JDBC(PG) — catalog prefill 금지(PG 는 채우면 cross-database 오류)
        DbSource c = conn(21L, DbType.POSTGRESQL); // connectionType=null → JDBC
        when(dbConnectionRepository.findById(21L)).thenReturn(Optional.of(c));

        assertThat(service.getDefaultCatalog(21L)).isNull();
    }

    @Test
    void getDefaultCatalog_null_for_custom_non_family_dialect() {
        // PROXY 이어도 3-part family 가 아니면 catalog 안 붙음
        DbSource c = DbSource.builder().id(22L)
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY)
                .databaseName("mydb").build();
        when(dbConnectionRepository.findById(22L)).thenReturn(Optional.of(c));

        assertThat(service.getDefaultCatalog(22L)).isNull();
    }

    @Test
    void getDefaultCatalog_null_for_invalid_identifier_label() {
        // PROXY+family 지만 databaseName 이 표시 label("Custom API", 공백 포함) → 무효 → null
        DbSource c = DbSource.builder().id(23L)
                .dbType(DbType.SNOWFLAKE)
                .connectionType(ConnectionType.PROXY)
                .databaseName("Custom API").build();
        when(dbConnectionRepository.findById(23L)).thenReturn(Optional.of(c));

        assertThat(service.getDefaultCatalog(23L)).isNull();
    }

    @Test
    void publicResolveSchema_uses_same_priority() {
        DbSource c = conn(14L, DbType.POSTGRESQL);
        c.setSchemaName("s");

        assertThat(service.resolveSchema(null, c)).isEqualTo("s");
        assertThat(service.resolveSchema("f", c)).isEqualTo("f");
    }

    @Test
    void delegated_source_with_empty_schema_field_presumes_no_dialect_default_and_says_why() {
        DbSource proxied = DbSource.builder().id(16L).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY).databaseName("mydb").build();
        lenient().when(proxyStrategy.defaultSchema(proxied)).thenReturn("public");

        assertThat(service.resolveSchema(null, proxied)).isNull();
        assertThat(service.defaultSchemaWithheldReason(proxied))
                .isNotBlank()
                .isEqualTo(DbTransport.PROXY.support(DbTransport.Operation.DEFAULT_SCHEMA).reason());
    }

    @Test
    void schema_field_still_qualifies_on_a_delegated_source_and_nothing_is_withheld() {
        DbSource proxied = DbSource.builder().id(17L).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY).databaseName("mydb").build();
        proxied.setSchemaName("sales");

        assertThat(service.resolveSchema(null, proxied)).isEqualTo("sales");
        assertThat(service.defaultSchemaWithheldReason(proxied)).isNull();
    }

    @Test
    void direct_source_with_empty_schema_field_takes_the_dialect_default_and_withholds_nothing() {
        DbSource c = conn(18L, DbType.POSTGRESQL);
        when(pgStrategy.defaultSchema(c)).thenReturn("public");

        assertThat(service.resolveSchema(null, c)).isEqualTo("public");
        assertThat(service.defaultSchemaWithheldReason(c)).isNull();
    }

    // 2026-11-13 test 서버: SDK dialect 를 schema 조회에서 뺐더니 기본 schema 해석·SQL 편집기 목록·자동완성까지
    // "Unsupported DB type: BIGQUERY" 로 막혀 BigQuery Universe 의 listTable·GetTableSchema·분석 근거가 사라졌다.
    @Test
    void sdk_dialect_resolves_schema_and_lists_through_its_strategy() {
        IntrospectionStrategy bqStrategy = mock(IntrospectionStrategy.class);
        when(bqStrategy.supportedTypes()).thenReturn(Set.of(DbType.BIGQUERY));
        when(bqStrategy.defaultSchema(any())).thenReturn(null);
        InformationSchemaService withBq = serviceWith(bqStrategy);

        DbSource bq = DbSource.builder().id(15L).dbType(DbType.BIGQUERY).databaseName("proj").build();
        bq.setSchemaName("ds");
        when(dbConnectionRepository.findById(15L)).thenReturn(Optional.of(bq));

        assertThat(withBq.resolveSchema(null, bq)).isEqualTo("ds");
        assertThat(withBq.resolveSchema("f", bq)).isEqualTo("f");
        assertThat(withBq.getDefaultSchema(15L)).isEqualTo("ds");

        bq.setSchemaName(" ");
        assertThat(withBq.resolveSchema(null, bq)).isNull();
        withBq.getTables(15L, "ds");
        verify(bqStrategy).listTables(bq, "ds");
    }

    // ── getSchemas: 목록을 낼 수 없는 연결은 "빈 목록" 이 아니라 "못 냄" 으로 ──

    @Test
    void getSchemas_proxy_connection_is_not_listable() {
        // 실제 ProxyIntrospectionStrategy — proxy 에 schema 목록 경로가 없어 화면은 직접 입력으로 간다.
        ProxyIntrospectionStrategy realProxy = new ProxyIntrospectionStrategy(mock(ProxyService.class));
        InformationSchemaService withRealProxy = new InformationSchemaService(dbConnectionRepository,
                List.of(pgStrategy, oracleStrategy), realProxy, slowLog(0));
        withRealProxy.init();
        DbSource c = DbSource.builder().id(30L).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY).databaseName("mydb").build();
        when(dbConnectionRepository.findById(30L)).thenReturn(Optional.of(c));

        DbSchemaListDto result = withRealProxy.getSchemas(30L);

        assertThat(result.isListable()).isFalse();
        assertThat(result.getSchemas()).isEmpty();
    }

    @Test
    void getSchemas_lists_by_name_ignoring_case() {
        DbSource c = conn(31L, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(31L)).thenReturn(Optional.of(c));
        when(pgStrategy.listSchemas(c)).thenReturn(Optional.of(List.of(
                new DbSchemaSummaryDto("sales", 3), new DbSchemaSummaryDto("HR", 1),
                new DbSchemaSummaryDto("Fin", 2))));

        DbSchemaListDto result = service.getSchemas(31L);

        assertThat(result.isListable()).isTrue();
        assertThat(result.getSchemas()).extracting(DbSchemaSummaryDto::getSchemaName)
                .containsExactly("Fin", "HR", "sales");
    }

    // ── init: duplicate strategy registration ──

    @Test
    void init_detects_duplicate_strategy_for_same_dbType() {
        IntrospectionStrategy a = mock(IntrospectionStrategy.class);
        IntrospectionStrategy b = mock(IntrospectionStrategy.class);
        lenient().when(a.supportedTypes()).thenReturn(Set.of(DbType.POSTGRESQL));
        lenient().when(b.supportedTypes()).thenReturn(Set.of(DbType.POSTGRESQL));

        InformationSchemaService dup = new InformationSchemaService(dbConnectionRepository,
                List.of(a, b), proxyStrategy, slowLog(0));
        assertThatThrownBy(dup::init)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate IntrospectionStrategy for POSTGRESQL");
    }
}
