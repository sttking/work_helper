package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaListDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.config.observability.SlowLogProperties;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.util.Strings;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * DB introspection 공개 API.
 * 공개 메서드의 시그니처는 외부 caller(InformationSchemaController, SlImportService, SlExportImportService,
 * SchemaSyncService, SlVersionSerializer)의 안정성을 위해 변경 금지.
 *
 * 실제 방언별 구현은 IntrospectionStrategy 구현체들에 위임한다 (strategy 패턴).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InformationSchemaService {

    private final DbSourceRepository dbConnectionRepository;
    private final List<IntrospectionStrategy> strategies;
    private final ProxyIntrospectionStrategy proxyIntrospectionStrategy;
    private final SlowLogProperties slowLogProperties;

    private Map<DbType, IntrospectionStrategy> byType;

    @PostConstruct
    void init() {
        Map<DbType, IntrospectionStrategy> map = new EnumMap<>(DbType.class);
        for (IntrospectionStrategy s : strategies) {
            for (DbType t : s.supportedTypes()) {
                IntrospectionStrategy prev = map.put(t, s);
                if (prev != null) {
                    throw new IllegalStateException(
                            "Duplicate IntrospectionStrategy for " + t + ": "
                                    + prev.getClass().getSimpleName() + " vs " + s.getClass().getSimpleName());
                }
            }
        }
        this.byType = map;
        log.info("Registered IntrospectionStrategy mappings: {}", map.keySet());
    }

    public List<DbTableMetadataDto> getTables(Long connectionId, String schemaFilter) {
        DbSource conn = findConnection(connectionId);
        IntrospectionStrategy strategy = strategyFor(conn);
        String schema = resolveSchema(schemaFilter, conn, strategy);
        return traced("tables", connectionId, schema, "*",
                () -> strategy.listTables(conn, schema), List::size);
    }

    public DbSchemaListDto getSchemas(Long connectionId) {
        DbSource conn = findConnection(connectionId);
        IntrospectionStrategy strategy = strategyFor(conn);
        // 슬로우 신호는 table·column 목록 조회만 잰다 — schema 목록 조회는 재지 않는다.
        return strategy.listSchemas(conn)
                .map(list -> new DbSchemaListDto(true, list.stream()
                        .sorted(Comparator.comparing(DbSchemaSummaryDto::getSchemaName, String.CASE_INSENSITIVE_ORDER))
                        .toList()))
                .orElseGet(() -> new DbSchemaListDto(false, List.of()));
    }

    public List<DbColumnMetadataDto> getColumns(Long connectionId, String tableName, String schemaFilter) {
        DbSource conn = findConnection(connectionId);
        IntrospectionStrategy strategy = strategyFor(conn);
        String schema = resolveSchema(schemaFilter, conn, strategy);
        return traced("columns", connectionId, schema, tableName,
                () -> strategy.listColumns(conn, tableName, schema), List::size);
    }

    /**
     * 고객 DB 메타데이터 조회(introspection) 한 건이 임계를 넘으면 {@code SLOW INTROSPECTION} WARN 한 줄을
     * 남긴다 — 상시 슬로우 신호 원칙(observability.md I1 기본 켜짐·I2 임계 초과분만)을 그대로 따른다.
     * 앱 DB 쿼리 신호({@code SLOW QUERY})는 앱 DataSource 만 재서 이 호출을 못 보고, 발화 파이프라인의 구간
     * 시간도 SL import·목록 화면 같은 admin 경로는 덮지 않는다. 원인 추적 중에는 임계를 0 으로 내려
     * 호출 횟수까지 전량 받는다. 결과는 개수만 남긴다(이름·코멘트 없음).
     */
    private <T> T traced(String op, Long connectionId, String schema, String target,
                         Supplier<T> call, ToIntFunction<T> count) {
        if (!slowLogProperties.isEnabled()) {
            return call.get();
        }
        long start = System.nanoTime();
        try {
            T result = call.get();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            if (elapsedMs >= slowLogProperties.getIntrospectionThresholdMs()) {
                // 표식 바로 뒤 첫 <숫자>ms 가 대표 소요시간이다 — SlowEventReader 가 그렇게 읽는다.
                log.warn("SLOW INTROSPECTION {}ms {} connectionId={} schema={} target={} rows={}",
                        elapsedMs, op, connectionId, schema, target,
                        result == null ? 0 : count.applyAsInt(result));
            }
            return result;
        } catch (RuntimeException e) {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            if (elapsedMs >= slowLogProperties.getIntrospectionThresholdMs()) {
                log.warn("SLOW INTROSPECTION {}ms {} connectionId={} schema={} target={} failed: {}",
                        elapsedMs, op, connectionId, schema, target, e.getMessage());
            }
            throw e;
        }
    }

    /**
     * 지정된 커넥션의 기본 schema를 반환.
     * 사용자 입력 없이 커넥션 속성만으로 해석된 값.
     */
    public String getDefaultSchema(Long connectionId) {
        return resolveSchema(null, findConnection(connectionId));
    }

    /**
     * 지정된 커넥션의 기본 catalog(database) 한정자를 반환. import 다이얼로그의 Database 칸 prefill용.
     * schema와 달리 catalog는 아무 값이나 채우면 PostgreSQL 등에서 실행이 깨지므로,
     * {@link DbSource#resolveCatalogQualifier()}가 안전한 조합(PROXY+3part+유효 식별자)에 한해서만
     * 값을 돌려주고 그 외에는 null(= prefill 안 함, 2-part 기본)이다. serializer의 fallback과 동일 규칙.
     */
    public String getDefaultCatalog(Long connectionId) {
        return findConnection(connectionId).resolveCatalogQualifier();
    }

    /**
     * schema 결정 우선순위:
     * 1) 사용자가 명시적으로 입력한 schemaFilter
     * 2) DbSource.schemaName — 모든 DB에서 "기본 스키마" 용도로 사용 (Oracle은 owner로 해석)
     * 3) 방언별 기본값 (IntrospectionStrategy.defaultSchema) — transport 가 DEFAULT_SCHEMA 를 할 수 있을 때만
     * 4) null
     *
     * 외부 caller(SlVersionSerializer 등)를 위해 public 유지.
     */
    public String resolveSchema(String schemaFilter, DbSource conn) {
        return resolveSchema(schemaFilter, conn, strategyFor(conn));
    }

    private String resolveSchema(String schemaFilter, DbSource conn, IntrospectionStrategy strategy) {
        String given = givenSchema(schemaFilter, conn);
        if (given != null) {
            return given;
        }
        return conn.supports(DbTransport.Operation.DEFAULT_SCHEMA) ? strategy.defaultSchema(conn) : null;
    }

    /** 기본 schema 가 비는 까닭 — transport 가 방언의 관례 기본값을 쓰지 않아 비었을 때만 화면에 싣는 문장, 그 밖엔 null. */
    public String defaultSchemaWithheldReason(DbSource conn) {
        if (givenSchema(null, conn) != null) {
            return null;
        }
        DbTransport.Support support = conn.transport().support(DbTransport.Operation.DEFAULT_SCHEMA);
        return support.available() ? null : support.reason();
    }

    private static String givenSchema(String schemaFilter, DbSource conn) {
        String filter = Strings.blankToNull(schemaFilter);
        return filter != null ? filter : Strings.blankToNull(conn.getSchemaName());
    }

    private IntrospectionStrategy strategyFor(DbSource conn) {
        // PROXY transport는 dbType과 무관하게 HTTP 위임 strategy로 dispatch.
        // (각 dialect별 introspection SQL은 IntrospectionSqlTemplates에서 dbType.toDialect()로 선택됨)
        if (conn.isProxy()) {
            return proxyIntrospectionStrategy;
        }
        return Optional.ofNullable(byType.get(conn.getDbType()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Unsupported DB type: " + conn.getDbType()));
    }

    private DbSource findConnection(Long connectionId) {
        return dbConnectionRepository.findById(connectionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "DB Source 를 찾을 수 없습니다: id=" + connectionId));
    }
}
