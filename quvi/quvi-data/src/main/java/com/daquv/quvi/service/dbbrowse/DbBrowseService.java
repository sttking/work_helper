package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import java.util.LinkedHashMap;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.dto.dbbrowse.ColumnStatsDto;
import com.daquv.quvi.dto.dbbrowse.CompletionColumnsDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseTablesDto;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.dbbrowse.ShapedSqlDto;
import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TableExportRequest;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.dbbrowse.TableRemarkRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlCompiler;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ConvertedSqlRejectedException;
import com.daquv.quvi.service.sql.CrossSourceRejectedException;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.DialectSyntax;
import com.daquv.quvi.service.sql.ResultRowCap;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlTemplatePlaces;
import com.daquv.quvi.service.sql.TableExportWriter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.ParseException;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.util.SqlText;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * chat 사용자용 DB 탐색(테이블 목록 + 데이터 미리보기 + SQL 편집기 실행).
 *
 * <p>대상은 <b>호출자의 Universe 가 묶은 DB 소스</b> 중 하나다. 화면이 {@code universeSourceId}(binding)로
 * 지목하고, 지목이 없으면 기본 좌표(소스가 하나뿐이면 그것, 아니면 범위의 첫 소스)로 간다. 지목을 connectionId 가
 * 아니라 binding 으로 받는 것이 경계다 — binding 은 자기가 속한 Universe 를 들고 있어 호출자 범위와
 * 대조할 수 있고, 그 대조는 {@code DbSourceService.designatedDbSource} 한 곳에 있다. connectionId 를
 * 그대로 받으면 대조할 대상이 없어 chat 사용자가 범위 밖 DB 를 읽는 통로가 된다.
 *
 * <p>⚠️ 대화(NL2SQL) 경로는 이 지목을 쓰지 않는다 — 그쪽은 문장이 갈 소스를 참조 semantic table 이 정하므로
 * 하나로 묶으면 여러 소스에 걸친 답이 깨진다. 그래서 대화가 만든 SQL 을 편집기에서 다시 돌리면 화면이
 * 고른 소스로 간다 — 같은 SQL 이 아닐 수 있다.
 *
 * <p><b>RLS fail-closed</b>: 미리보기는 raw {@code SELECT *} 라 NL2SQL 경로({@code ExecuteSqlHandler})가
 * 거는 권한 셰이핑을 그냥 지나칠 수 있다. 그러면 대화로는 못 보는 행을 테이블 미리보기로 보게 된다.
 * 그래서 같은 셰이핑({@link AccessShaper})을 태우고, 거부되거나 placeholder 가 남으면 실행하지 않는다.
 *
 * <p><b>이 클래스는 SQL 을 만들고, 실행은 하지 않는다.</b> 읽기 5경로(미리보기·컬럼 통계·편집기·
 * 테이블 내려받기·SQL 결과 내려받기)가 모두 {@link SqlExecutor#streamBounded} 를 탄다 — transport
 * 분기(JDBC/BigQuery)와 bounded-heap 을 실제로 만드는 dialect 커서 셋업이 거기 있다. ⛔ 여기서 {@code PreparedStatement}
 * 를 직접 열지 말 것: 그렇게 재구현하면 PostgreSQL {@code autoCommit=false} · MySQL
 * {@code fetchSize=MIN_VALUE} 가 빠져 드라이버가 결과를 통째로 버퍼링한다(행을 sink 로 흘려도 무의미).
 *
 * <p><b>transport 3종(JDBC · BigQuery · PROXY) 모두 지원한다.</b> PROXY 도 임의 SELECT 실행
 * ({@code POST /sql} — 타입까지 실린 결과 캐리어)과 스키마 introspection({@code /schema})을 제공하므로
 * JDBC 에서 되는 것이 PROXY 에서 안 될 이유가 없다. 차이는 <b>행 상한을 어디서 거나</b> 하나뿐이고
 * ({@link DbSource#requiresRowCapInSql()}) 그 상한은 {@link RowCap} 으로 SQL 조립에 녹아 있다 —
 * {@code qualify}/{@code castToString} 이 이미 방언별로 갈리는 것과 같은 자리다.
 *
 * <p>⚠️ 단 PROXY 은 gateway 가 결과를 통째로 materialize 해 돌려주므로, <b>SQL 에 상한을 빠뜨리면
 * 큰 테이블 한 번이 힙을 넘긴다</b>. 새 조회 경로를 더할 때 {@code RowCap} 을 함께 넣을 것.
 *
 * <p>Code Mapping(코드값 → 라벨)은 <b>의도적으로 적용하지 않는다</b> — 대화 경로와 다른 점이다. DB 모드는
 * 테이블에 실제로 든 값을 보는 도구고, 컬럼 필터가 {@link #castToString} 기준 문자열 비교라 라벨을
 * 보여주면 화면의 값과 필터가 걸리는 값이 어긋난다. RLS 는 반대로 보안 통제라 두 경로를 맞춘다.
 */
@Slf4j
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class DbBrowseService {

    /** 한 번에 내려주는 미리보기 행 수 기본값 / 상한. */
    public static final int DEFAULT_PREVIEW_ROWS = 300;
    private static final int MAX_PREVIEW_ROWS = 1000;

    /**
     * 이어보기(offset) 상한. JDBC 경로는 앞 offset 행을 읽고 버리는 방식이라 offset 이 커질수록
     * 페이지마다 비용이 선형으로 늘고, BigQuery 는 페이지마다 스캔 바이트로 과금된다. 미리보기가
     * 무한정 테이블을 훑는 도구가 되지 않도록 여기서 끊는다 — 전체 조회는 대화(NL2SQL) 소관이다.
     */
    private static final int MAX_PREVIEW_OFFSET = 10_000;

    /** SQL 편집기 입력 길이 상한. 편집기에 붙여넣을 만한 쿼리는 다 들어가고, 파서에 메가바이트를 던지는 건 막는다. */
    private static final int MAX_SQL_LENGTH = 20_000;

    /**
     * 컬럼 필터 팝오버에 내려주는 값 종류 상한. 체크박스로 고를 수 있는 규모의 끝이기도 하고,
     * 카디널리티가 큰 컬럼(주문번호 등)에서 전체 목록을 실어 보내지 않으려는 상한이기도 하다.
     */
    private static final int MAX_DISTINCT_VALUES = 200;

    /**
     * 자동완성 컬럼 요청 한 번에 보는 테이블 수 상한. 셰이핑이 걸린 테이블은 하나당 DB 조회가 한 번이라,
     * 조인이 많은 문장 하나가 요청을 오래 붙잡지 않게 한다.
     */
    private static final int MAX_COMPLETION_TABLES = 20;

    /**
     * 내려받기 행 상한. 파일을 바이트 배열로 만들어 내려주는 구조라 <b>파일 크기가 곧 서버 힙</b>이다 —
     * 무제한으로 두면 큰 테이블 하나가 프로세스를 넘어뜨린다. 여기서 끊기면 파일명에 표시한다.
     */
    private static final int MAX_EXPORT_ROWS = 100_000;

    /** 내려받기 batch 크기. 한 번에 힙에 얹히는 행 수 — 너무 크면 sink 로 흘리는 의미가 줄어든다. */
    private static final int EXPORT_BATCH_ROWS = 500;

    /**
     * SQL 결과 파일의 이름(확장자 앞) 겸 xlsx 시트명. 테이블 내려받기는 테이블명을 쓰지만 임의 SELECT 엔
     * 이름이 없다 — 사용자 SQL 에서 뽑아 쓰면 파일명·시트명 제약(길이·금지문자)을 여기서 다시 지어야 한다.
     */
    private static final String QUERY_EXPORT_NAME = "sql_result";

    /** 필터·정렬을 얹을 때 base SQL 을 감싸는 서브쿼리 별칭. MySQL 은 derived table 에 별칭을 요구한다. */
    private static final String ALIAS = "quvi_src";

    /**
     * 방언별 행 상한 조각 — {@code SELECT} 목록 앞({@code prefix})과 문장 끝({@code suffix}) 중 하나만 찬다.
     *
     * <p>둘로 나눈 이유는 MSSQL 이다: {@code TOP (n)} 은 SELECT 목록 자리라 문장 끝에 덧붙일 수 없다.
     * 그래서 <b>SQL 을 조립하는 쪽이</b> 상한을 제 자리에 넣는다 — 나중에 서브쿼리로 감싸 붙이면
     * 정렬이 한 겹 내려가 "상위 N" 이 아닌 임의의 N 이 잘려 나온다.
     */
    record RowCap(String prefix, String suffix) {

        /** 조각의 정본은 {@link DialectSyntax#rowCap} 이다 — 방언 분기가 두 벌이 되면 조용히 갈린다. */
        static RowCap of(DbSource conn, int rows) {
            DialectSyntax.RowCap cap = DialectSyntax.rowCap(conn, rows);
            return new RowCap(cap.prefix(), cap.suffix());
        }

        boolean isNone() {
            return prefix.isEmpty() && suffix.isEmpty();
        }
    }

    /**
     * 식별자 guard — SELECT 문에 이름을 직접 끼우므로 여기서 막지 못하면 injection 이 된다. 방언 quote 를 닫거나
     * 이름 둘로 읽힐 수 있는 글자(인용부호, 공백, {@code ;}, {@code .}, 제어 문자)가 든 이름은 요청째 거부한다.
     */
    // 허용 목록이 아니라 거부 목록인 이유: 글자 체계는 보지 않는다 — 고객 카탈로그에는 한글 이름도, 매출(원) 같은
    // 괄호·기호가 든 이름도 있고, 막힌 이름은 PROXY 에서 미리보기·필터·내려받기가 아예 안 된다. 감싸는 인용부호가
    // 안의 같은 부호를 escape 하지 않으니 부호는 셋 다 막는다. \ 는 BigQuery 가 백틱 안에서 escape 로 읽어 닫는
    // 부호를 삼킨다.
    private static final Pattern IDENTIFIER_BREAKER = Pattern.compile("[\"'`\\\\;.\\s\\p{Z}\\p{Cc}]");

    // 감싸지 않는 방언(Sybase ASE)은 맨이름으로 실리니 연산자·괄호·- 도 이름을 가른다 — 맨이름 글자만 받는다.
    private static final Pattern BARE_IDENTIFIER = Pattern.compile("^[\\p{L}\\p{N}_$#@]+$");

    private final DbSourceService dbConnectionService;
    private final UniverseSourceViewService universeSourceViewService;
    private final SettingService settingService;
    private final InformationSchemaService informationSchemaService;
    private final SqlExecutor sqlExecutor;
    private final SemanticSqlGateway semanticSqlGateway;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final TableRemarkService tableRemarkService;
    private final AccessShapingService accessShapingService;
    private final ReverseCodeMappingApplier reverseCodeMappingApplier;

    // null 이면 판정 없이 돈다 — Query Guard 가 없는 배포, 그리고 이 서비스를 손으로 세우는 test 들.
    private final ObjectProvider<QueryGuardGateService> queryGate;

    public DbBrowseService(DbSourceService dbConnectionService, UniverseSourceViewService universeSourceViewService,
                           SettingService settingService, InformationSchemaService informationSchemaService,
                           SqlExecutor sqlExecutor, SemanticSqlGateway semanticSqlGateway,
                           PhysicalSqlGateway physicalSqlGateway, TableRemarkService tableRemarkService,
                           AccessShapingService accessShapingService,
                           ReverseCodeMappingApplier reverseCodeMappingApplier) {
        this(dbConnectionService, universeSourceViewService, settingService, informationSchemaService, sqlExecutor,
                semanticSqlGateway, physicalSqlGateway, tableRemarkService, accessShapingService,
                reverseCodeMappingApplier, null);
    }

    /**
     * 호출자의 Universe 가 묶은 DB 소스 전부 — 화면의 소스 선택 목록.
     *
     * <p>운영자 콘솔의 {@code /universes/{id}/sources} 와 같은 소스를 다루되 <b>모양이 다르다</b>:
     * 접속 좌표도 연결 id 도 싣지 않는다({@link DbBrowseSourceDto}). universeId 도 받지 않는다 —
     * 이 표면의 범위는 호출자 신원에서만 유도된다.
     *
     * <p>비활성 소스도 뺀 채로 주지 않는다 — 그 소스에 박힌 저장물을 화면이 알아봐야 지목을 그대로 보내고,
     * 그래야 {@code DbSourceService.designatedDbSource} 가 "비활성" 으로 거부한다(빼면 화면이 지목을
     * 버리고 기본 좌표, 곧 다른 DB 에서 돈다). 고르는 자리에 활성 소스만 두는 것은 화면 몫이다.
     */
    public List<DbBrowseSourceDto> listSources(String userId) {
        return universeSourceViewService.customerDbSourcesOf(settingService.universeIdOf(userId));
    }

    public DbBrowseTablesDto listTables(String userId, Long universeSourceId, String schemaFilter) {
        DbSource conn = requireConnection(userId, universeSourceId);
        String schema = schemaFilter != null && !schemaFilter.isBlank()
                ? schemaFilter
                : informationSchemaService.getDefaultSchema(conn.getId());
        List<DbTableMetadataDto> tables = informationSchemaService.getTables(conn.getId(), schema);
        return new DbBrowseTablesDto(
                // 지목이 없었으면 서버가 고른 좌표를 여기서 알려준다 — 화면은 이후 요청에 이 값을 싣는다.
                dbConnectionService.bindingIdForTurn(userId, universeSourceId),
                conn.getDbType() != null ? conn.getDbType().name() : null,
                conn.getDatabaseName(),
                schema,
                tables,
                tableRemarkService.remarksOf(conn.getId(), schema));
    }

    /**
     * 테이블 비고 저장. 관리자 판정은 컨트롤러가 하고, 여기서는 지목한 소스가 호출자 범위 안인지만 본다 —
     * 목록을 볼 수 없는 테이블에 비고를 달 수는 없다.
     *
     * @return 저장된 비고, 지웠으면 null
     */
    public String saveTableRemark(String userId, TableRemarkRequest request) {
        DbSource conn = requireConnection(userId, request.universeSourceId());
        validateIdentifier(conn, request.table(), "table");
        String schema = resolveSchema(conn, request.schema());
        return tableRemarkService.save(conn.getId(), schema, request.table(), request.remark());
    }

    public TablePreviewDto preview(String userId, TablePreviewRequest request) {
        DbSource conn = requireConnection(userId, request.universeSourceId());
        String tableName = request.table();
        validateIdentifier(conn, tableName, "table");
        String schema = resolveSchema(conn, request.schema());

        // 실행 전 존재 확인 — 없는 테이블에 SELECT 를 날려 드라이버 에러 문구를 그대로 노출하는 대신
        // 여기서 끊는다. 컬럼 코멘트도, 필터·정렬 컬럼 검증도 이 결과에서 한다.
        List<DbColumnMetadataDto> columnMeta = requireColumns(conn, schema, tableName);

        int rowLimit = clampLimit(request.limit());
        int rowOffset = clampOffset(request.offset());
        PreviewWindow window = previewWindow(conn, rowOffset, rowLimit, request.sort());
        refuseEncryptedColumns(conn, userId, tableName, request.filters(), request.sort());
        Assembled assembled = assemble(conn, userId, tableName, schema, columnMeta, request.filters(), request.sort(),
                window.cap());
        PhysicalSqlGateway.Shaped shaped = assembled.shaped();
        Decorated decorated = assembled.decorated();

        PreviewCollector collected = new PreviewCollector();
        SqlExecutor.RowBatchHandler sink = masked(collected, tableMasker(conn, userId, columnMeta));
        ExecutableSql sql = assembled.sql();
        // 제품이 짠 문장도 고객 DB 를 붙잡는 것은 같다 — 필터·정렬이 실린 실제 문장을 판정한다.
        QueryGuardGateService.Admission admission = admitted(conn, userId, sql);
        boolean truncated = productStatement(() -> admission.run(clearance -> sqlExecutor.streamBounded(sql, conn,
                new SqlExecutor.BoundedRead(decorated.params(), rowLimit, window.skippedByDriver(), 0),
                browseContext(tableName), userId, sink, clearance)));

        return new TablePreviewDto(
                schema,
                tableName,
                withCatalog(collected.columns(), columnMeta),
                collected.rows(),
                // 0행 page 에 "더 있음" 을 붙이면 offset 이 늘지 않아 다음 page 를 부르는 쪽이 멈추지 않는다.
                truncated && !collected.rows().isEmpty(),
                shaped.accessApplied(),
                AccessNotices.build(shaped.accessApplied(), shaped.distortionContexts()),
                AccessDisclosure.of(shaped.accessRules()));
    }

    /**
     * 한 컬럼의 값 종류 + 값별 행 수 (필터 팝오버 재료).
     *
     * <p>⚠️ 컬럼 하나당 <b>전체 스캔 한 번</b>이다 — 미리보기 페이지와 달리 상한 없이 GROUP BY 를 돌린다.
     * 필터 아이콘을 눌렀을 때만 호출하는 이유가 이것이다. 결과 행만 {@link #MAX_DISTINCT_VALUES} 에서 끊는다.
     *
     * <p>현재 걸린 다른 컬럼의 필터는 반영하지 않는다(항상 테이블 원본 기준) — 반영하면 필터를 하나 걸 때마다
     * 나머지 팝오버의 후보 목록이 바뀌어, 방금 뭘 골랐는지와 무관하게 목록이 흔들린다.
     */
    public ColumnStatsDto columnStats(String userId, Long universeSourceId, String schemaFilter,
                                      String tableName, String column) {
        DbSource conn = requireConnection(userId, universeSourceId);
        validateIdentifier(conn, tableName, "table");
        String schema = resolveSchema(conn, schemaFilter);
        List<DbColumnMetadataDto> columnMeta = requireColumns(conn, schema, tableName);
        String resolvedColumn = requireKnownColumn(conn, column, columnMeta);
        // 값 목록은 그 컬럼의 값 전부다 — 가려야 하는 컬럼이면 목록 자체를 내지 않는다.
        SensitiveMasker.BatchMasker masker = tableMasker(conn, userId, columnMeta);
        if (masker != null && masker.columnPlan(List.of(new ColumnHeader(resolvedColumn, ColumnType.OTHER)))
                .containsKey(0)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "가려진 컬럼은 값 목록을 볼 수 없습니다.");
        }

        RowCap cap = RowCap.of(conn, MAX_DISTINCT_VALUES + 1);
        PhysicalSqlGateway.Shaped shaped;
        ExecutableSql sql;
        if (flat(conn)) {
            // 집계 결과는 다음 page 를 받을 수 없다 — 상한을 문장에 싣지 않으면 묶음이 한 page 를 넘는 field 는 Salesforce 가 거절한다.
            shaped = assembledGate(conn, userId, "SELECT " + resolvedColumn + ", COUNT(Id) FROM " + tableName
                    + " GROUP BY " + resolvedColumn + " ORDER BY COUNT(Id) DESC LIMIT " + (MAX_DISTINCT_VALUES + 1));
            refuseEncryptedColumn(conn, userId, tableName, resolvedColumn);
            sql = shaped.sql();
        } else {
            shaped = assembledGate(conn, userId, tableName, schema);
            refuseEncryptedColumn(conn, userId, tableName, resolvedColumn);
            // 값을 문자열로 CAST 해 묶는다 — 필터 비교도 같은 CAST 를 쓰므로 여기 목록에서 고른 값이
            // 그대로 걸린다. 타입별 바인딩 추론(문자열 "123" 을 int 컬럼에 바인드 등)이 필요 없어진다.
            String valueExpr = castToString(conn, ALIAS + "." + quoteIdentifier(conn, resolvedColumn));
            // 바깥 SELECT 는 값과 건수만 낸다 — 키가 걸린 컬럼은 위에서 거절했으므로 안쪽 SELECT * 의 복호화 목록은 결과 셀에 닿지 않는다.
            sql = shaped.sql().wrappedWithoutDecrypt(
                    "SELECT " + cap.prefix()
                            + valueExpr + " AS quvi_value, COUNT(*) AS quvi_count FROM (\n",
                    "\n) " + ALIAS + " GROUP BY " + valueExpr + " ORDER BY COUNT(*) DESC" + cap.suffix());
        }

        PreviewCollector grouped = new PreviewCollector();
        QueryGuardGateService.Admission admission = admitted(conn, userId, sql);
        boolean truncated = productStatement(() -> admission.run(clearance -> sqlExecutor.streamBounded(sql, conn,
                new SqlExecutor.BoundedRead(MAX_DISTINCT_VALUES),
                browseContext(tableName), userId, grouped, clearance)));
        List<ColumnStatsDto.ValueCount> values = grouped.rows().stream()
                .map(row -> new ColumnStatsDto.ValueCount(
                        row[0] == null ? null : String.valueOf(row[0]), toLong(row[1])))
                .toList();
        return new ColumnStatsDto(resolvedColumn, values, truncated, shaped.accessApplied(),
                AccessNotices.build(shaped.accessApplied(), shaped.distortionContexts()),
                AccessDisclosure.of(shaped.accessRules()));
    }

    // 제품이 짠 문장의 DB 거부는 드라이버 원문을 내지 않는다 — 사람이 쓴 문장(SQL 편집기·보고서 질의)만 원문이 고칠 단서다.
    // 원문은 바꾼 예외의 cause 로 남지만 오류 로그에는 오류 ID·길이·SQLState 만 찍힌다. 같은 SQL_EXECUTION_FAILED 라도 실행 전 거절
    // (실행 주체 전환·중지)은 그 사람이 할 일을 적은 문장이라 바꾸지 않는다. DB Proxy 의 질의 실패는 gateway 가 실은 DB 원문이다.
    private static <T> T productStatement(Supplier<T> run) {
        try {
            return run.get();
        } catch (StatementRefusedException e) {
            throw new BusinessException(ExceptionMessage.BROWSE_QUERY_FAILED, e.getMessage(), e);
        } catch (BusinessException e) {
            if (e.getExceptionMessage() != ExceptionMessage.PROXY_QUERY_FAILED) throw e;
            throw new BusinessException(ExceptionMessage.BROWSE_QUERY_FAILED, e.getMessage(), e);
        }
    }

    /**
     * 편집기 자동완성의 컬럼 후보 — 테이블마다 <b>이 사용자가 결과로 받을 컬럼</b>만.
     *
     * <p>카탈로그를 그대로 내보내지 않는다: 권한 셰이핑이 컬럼을 걷어내는 규칙이 있으면 카탈로그 목록은
     * 그 컬럼의 이름까지 알려준다. 셰이핑이 걸린 테이블만 행 0개 조회로 결과 헤더를 받아 거기 있는
     * 이름으로 좁힌다 — 걸리지 않은 테이블까지 조회하면 입력 한 번에 테이블 수만큼 DB 를 두드린다.
     *
     * <p>이름은 호출자가 목록에서 받은 카탈로그 철자여야 한다(대소문자 접기는 여기서 하지 않는다).
     */
    public CompletionColumnsDto completionColumns(String userId, Long universeSourceId,
            String schemaFilter, List<String> tables) {
        DbSource conn = requireConnection(userId, universeSourceId);
        String schema = resolveSchema(conn, schemaFilter);
        Set<String> requested = new LinkedHashSet<>();
        for (String table : tables == null ? List.<String>of() : tables) {
            // 편집 중인 문장에서 뽑힌 이름이라 반쯤 쓴 것도 온다 — 거부하지 않고 건너뛴다.
            if (isGuarded(conn, table)) {
                requested.add(table);
            }
            if (requested.size() == MAX_COMPLETION_TABLES) break;
        }

        // 셰이퍼는 요청당 하나 — 테이블마다 만들면 입력 한 번에 manifest 를 테이블 수만큼 읽는다.
        AccessShaper shaper = completionShaper(conn, userId);
        List<CompletionColumnsDto.TableColumns> result = new ArrayList<>();
        for (String table : requested) {
            List<DbColumnMetadataDto> meta = informationSchemaService.getColumns(conn.getId(), table, schema);
            if (meta.isEmpty()) continue;
            List<DbColumnMetadataDto> visible = visibleColumns(conn, userId, schema, table, meta, shaper);
            if (visible.isEmpty()) continue;
            result.add(new CompletionColumnsDto.TableColumns(table, schema, visible.stream()
                    .map(c -> new CompletionColumnsDto.Column(c.getColumnName(), nativeType(c),
                            Strings.blankToNull(c.getComment()), isNumericCatalogType(c)))
                    .toList()));
        }
        return new CompletionColumnsDto(result);
    }

    // 카탈로그 타입은 introspection 이 이미 정규화해 둔 mappedType 으로 판정한다 — vendor 이름을 여기서 다시 훑으면
    // 정규화 규칙(POINT·INTERVAL 제외 등)이 두 벌이 된다.
    private static boolean isNumericCatalogType(DbColumnMetadataDto meta) {
        String mapped = meta.getMappedType();
        return "integer".equals(mapped) || "number".equals(mapped);
    }

    // null 이면 관문이 테이블마다 스스로 만든다 — 만들다 실패했을 때의 판정을 관문 한 자리에 둔다.
    private AccessShaper completionShaper(DbSource conn, String userId) {
        try {
            return accessShapingService.shaperForConnection(conn, userId).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 이 사람의 Access Rule 이 걸린 테이블의 결과 헤더에 있는 컬럼 이름 — DB 의 이름이다.
     *
     * @return 규칙이 걸리지 않으면 empty(DB 를 조회하지 않는다). 통째로 막혔거나 헤더를 못 받으면 빈 목록
     */
    public Optional<List<String>> shapedColumnNames(String userId, Long universeSourceId, String schemaFilter,
            String table) {
        DbSource conn = requireConnection(userId, universeSourceId);
        validateIdentifier(conn, table, "table");
        return shapedHeader(conn, userId, resolveSchema(conn, schemaFilter), table, completionShaper(conn, userId));
    }

    private List<DbColumnMetadataDto> visibleColumns(DbSource conn, String userId, String schema,
            String table, List<DbColumnMetadataDto> meta, AccessShaper shaper) {
        Optional<List<String>> header = shapedHeader(conn, userId, schema, table, shaper);
        if (header.isEmpty()) return meta;
        Set<String> names = new HashSet<>();
        header.get().forEach(name -> names.add(name.toLowerCase(Locale.ROOT)));
        return meta.stream()
                .filter(c -> c.getColumnName() != null
                        && names.contains(c.getColumnName().toLowerCase(Locale.ROOT)))
                .toList();
    }

    private Optional<List<String>> shapedHeader(DbSource conn, String userId, String schema, String table,
            AccessShaper shaper) {
        PhysicalSqlGateway.Shaped shaped = physicalSqlGateway.shaped(
                "SELECT * FROM " + qualify(conn, schema, table), conn, userId,
                SqlExecutionOption.EXECUTE, "db-browse:" + conn.getId(), shaper);
        // 통째로 막힌 테이블은 컬럼 이름도 후보로 내주지 않는다 — 실행해 봐야 거부될 문장을 돕는 셈이다.
        if (shaped.rejected()) return Optional.of(List.of());
        if (!shaped.accessApplied()) return Optional.empty();
        // 감쌀 수 없는 방언은 결과 헤더만 받는 문장을 짤 수 없다 — 무엇이 보이는지 모르면 후보를 비운다.
        if (flat(conn)) return Optional.of(List.of());

        RowCap cap = RowCap.of(conn, 1);
        ExecutableSql headerOnly = shaped.sql().wrapped(
                "SELECT " + cap.prefix() + "* FROM (\n",
                "\n) " + ALIAS + " WHERE 1 = 0" + cap.suffix());
        PreviewCollector collected = new PreviewCollector();
        try {
            admitted(conn, userId, headerOnly).run(clearance -> sqlExecutor.streamBounded(headerOnly, conn,
                    new SqlExecutor.BoundedRead(1), browseContext(table), userId, collected, clearance));
        } catch (RuntimeException e) {
            // 헤더를 못 받으면(Query Guard 가 막은 것도) 무엇이 보이는지 모른다 — 카탈로그로 물러서지 않고 후보를 비운다.
            // 테이블 하나의 실패로 같은 요청의 다른 테이블 후보까지 잃지 않게 예외는 여기서 멈춘다.
            log.warn("[db-browse] completion header query failed — connectionId={}, table={}, reason={}",
                    conn.getId(), table, e.toString());
            return Optional.of(List.of());
        }
        return Optional.of(collected.columns().stream()
                .map(TablePreviewDto.PreviewColumn::name)
                .filter(Objects::nonNull)
                .toList());
    }

    /**
     * 내려받을 파일 하나 — 조회는 끝났고 {@code body} 가 완성본을 응답에 흘린다.
     *
     * <p>계약: {@code body} 는 한 번 부른다 — writer 의 임시 파일을 그 안에서 지우므로, 부르지 않으면 파일이 남는다.
     */
    public record Export(String filename, String contentType, StreamingResponseBody body) {
    }

    /**
     * 테이블 데이터를 CSV/xlsx 파일로 만들어 돌려준다.
     *
     * <p>미리보기와 <b>같은 관문</b>을 지난다(매핑된 DbSource · 컬럼 실재 확인 · RLS fail-closed · 필터/정렬).
     * 다른 점은 페이지가 아니라 {@link #MAX_EXPORT_ROWS} 까지 한 번에 읽는다는 것과, 행을 힙에 모으지
     * 않고 파일 writer 로 바로 흘린다는 것뿐이다. 화면이 보내는 필터·정렬을 그대로 태우므로 "보고 있는
     * 것이 파일로 나간다".
     *
     * <p>⚠️ BigQuery 는 행 상한과 무관하게 스캔한 바이트로 과금한다 — 큰 테이블 export 는 전체
     * 스캔 비용이다.
     */
    public Export export(String userId, TableExportRequest request) {
        DbSource conn = requireConnection(userId, request.universeSourceId());
        String tableName = request.table();
        validateIdentifier(conn, tableName, "table");
        String schema = resolveSchema(conn, request.schema());
        List<DbColumnMetadataDto> columnMeta = requireColumns(conn, schema, tableName);

        RowCap cap = RowCap.of(conn, MAX_EXPORT_ROWS + 1);
        refuseEncryptedColumns(conn, userId, tableName, request.filters(), request.sort());
        Assembled assembled = assemble(conn, userId, tableName, schema, columnMeta, request.filters(), request.sort(),
                cap);
        Decorated decorated = assembled.decorated();
        SensitiveMasker.BatchMasker masker = tableMasker(conn, userId, columnMeta);

        ExecutableSql sql = assembled.sql();
        // 판정이 writer 보다 먼저다 — 막혀서 던지면 만든 writer 의 임시 파일을 지울 자리가 없다.
        return admitted(conn, userId, sql).run(clearance -> writeExport(conn, userId, sql, decorated.params(),
                TableExportWriter.of(request.format(), tableName, request.headerNames()),
                tableName, browseContext(tableName), masker, null, clearance));
    }

    /**
     * SQL 편집기 결과를 CSV/xlsx 파일로 만들어 돌려준다.
     *
     * <p>{@link #query} 와 <b>같은 관문</b>을 지난다(SELECT-only · 단일 statement · RLS fail-closed) —
     * 다른 점은 표시 상한이 아니라 {@link #MAX_EXPORT_ROWS} 까지 읽고 행을 파일 writer 로 흘린다는 것뿐이다.
     *
     * <p>⚠️ <b>화면에 뜬 결과를 파일로 바꾸는 것이 아니라 SQL 을 다시 실행한다</b> — 그 사이 데이터가
     * 바뀌었으면 파일과 화면이 다르고, 비싼 조회는 비용도 한 번 더 든다. 그럼에도 재실행인 이유:
     * 화면에 온 것은 표시 상한(수백 행)까지 잘린 결과라 그걸로 파일을 만들면 "전체"가 아니다.
     * 그래서 화면이 보내는 SQL 은 <b>실제로 실행했던 그 SQL</b> 이어야 한다 — 사용자가 실행 뒤 편집기에서
     * 고쳐 놓은 문장을 보내면 화면에 없는 결과가 파일로 나간다.
     */
    public Export exportQuery(String userId, SqlExportRequest request) {
        DbSource conn = requireConnection(userId, request.universeSourceId());

        // 화면이 보낸 것은 사용자가 쓴 문장이므로 여기서도 같은 관문을 지나야 한다 — 후처리를
        // 빼면 화면에 뜬 표를 만든 문장과 파일을 만드는 문장이 갈린다.
        Long versionId = resolvedVersionId(conn, userId, null);
        Gated gated = editorGate(conn, userId, request.sql(), versionId);

        RowCap cap = RowCap.of(conn, sqlCapRows(gated.executable().sql(), conn, MAX_EXPORT_ROWS + 1L));
        ExecutableSql capped = capUserSql(gated.executable().sql(), cap);
        SensitiveMasker.BatchMasker masker = editorMasker(conn, userId, gated);
        ReverseCodeMappingApplier.BatchMapper mapper = reverseMapper(conn, userId, versionId, gated);
        QueryGuardGateService.Admission admission = admitted(conn, userId, capped);
        try {
            return admission.run(clearance -> writeExport(conn, userId, capped, List.of(),
                    TableExportWriter.of(request.format(), QUERY_EXPORT_NAME), QUERY_EXPORT_NAME,
                    browseContext("sql-editor"), masker, mapper, clearance));
        } catch (RuntimeException e) {
            throw columnDeniedOr(gated, touchesMasked(conn, userId, gated, false), e);
        }
    }

    // 열 권한이 걸린 문장이 DB 의 "그런 컬럼 없음" 으로 죽으면 실행 실패가 아니라 실행 전 판정과 같은 등급의 권한 거부다 — 목록을
    // filler 가 채우는 배포에서는 이것이 유일한 신호라, 실행 실패로 흘리면 같은 위반이 배포마다 권한 거부와 깨진 질의로 갈린다.
    // 행을 거르는 규칙이 걸렸거나 보는 사람에게 가리는 컬럼을 짚은 문장의 거부는 DB 원문을 뺀다 — 그 원문은 4xx 본문으로 화면에
    // 그대로 나간다.
    private static RuntimeException columnDeniedOr(Gated gated, boolean touchesMasked, RuntimeException error) {
        RuntimeException denied = AccessDenialGrade.refusalFromDbError(gated.executable(),
                gated.rewritten().names(), error);
        if (denied == null && touchesMasked) {
            denied = AccessDenialGrade.withoutMaskedValues(error);
        }
        return denied != null ? denied : error;
    }

    /**
     * 편집기 문장은 사람이 쓴 그대로 고객 DB 로 나간다 — 그 DB Source 의 Query Guard 판정을 받는다. 행 상한은 돌려줄 행 수를
     * 묶을 뿐 DB 를 얼마나 붙잡는지는 묶지 않는다. 막히면 편집기의 실행 실패처럼 예외다.
     */
    private QueryGuardGateService.Admission admitted(DbSource conn, String userId, ExecutableSql sql) {
        QueryGuardGateService gate = queryGate == null ? null : queryGate.getIfAvailable();
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(gate, sql, conn, userId, null,
                QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            log.info("[db-browse] Query Guard gate BLOCK - connectionId={}, reason={}", conn.getId(),
                    admission.decision().getErrorMessageText());
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, blockedMessage(admission.decision()));
        }
        return admission;
    }

    // 맨 거절은 같은 SQL 의 재시도를 부른다 — 이 DB Source 에서 통과한 가장 가까운 안전 SQL 을 고칠 본보기로 함께 싣는다.
    private static String blockedMessage(QueryGuardGateService.QueryGuardGateDecision decision) {
        StringBuilder message = new StringBuilder(decision.getErrorMessageText());
        List<Neighbor> neighbors = decision.getNeighbors() == null ? List.of() : decision.getNeighbors();
        if (!neighbors.isEmpty()) {
            message.append("\n이 DB Source 에서 통과한 가장 가까운 안전 SQL 을 본보기로 고쳐 다시 실행하세요:");
            for (Neighbor n : neighbors) {
                message.append("\n- ").append(n.safeSql());
            }
        }
        return message.toString();
    }

    /**
     * 조회를 돌려 파일 하나를 완성한다 — 두 내려받기 경로가 공유하는 뒷부분. 상한에서 끊긴 사실을
     * 파일명에 남기는 것도 여기다: 경로마다 표기가 갈리면 잘린 파일을 전체로 믿게 된다.
     *
     * @param name 확장자를 뺀 파일명.
     * @param writer 실패면 이 메서드가, 성공이면 돌려준 {@link Export#body()} 가 닫는다(finish/discard). 호출 직전에 만들
     *        것 — 생기는 순간 임시 파일을 쥐므로, 던질 수 있는 준비(Masking 사전·역매핑)를 writer 뒤에 두면 그 예외에서는
     *        아무도 discard 하지 않는다.
     */
    private Export writeExport(DbSource conn, String userId, ExecutableSql sql,
                               List<Object> params,
                               TableExportWriter writer, String name, String context,
                               SensitiveMasker.BatchMasker masker,
                               ReverseCodeMappingApplier.BatchMapper mapper, ExecutionClearance clearance) {
        try {
            boolean truncated = sqlExecutor.streamBounded(sql, conn,
                    new SqlExecutor.BoundedRead(params, MAX_EXPORT_ROWS, 0, EXPORT_BATCH_ROWS),
                    context, userId, relabeled(masked(writer, masker), mapper), clearance);

            String filename = name
                    + (truncated ? "_first" + MAX_EXPORT_ROWS : "")
                    + "." + writer.extension();
            // 조회는 여기서 끝낸다 — 잘림이 파일명에 들고, 조회 실패가 상태 코드로 가려면 응답을 열기 전이어야 한다.
            // 완성본만 body 가 응답에 바로 흘린다(byte[] 로 받으면 파일 전체를 힙에 한 벌 더 든다).
            return new Export(filename, writer.contentType(), out -> {
                try {
                    writer.finish(out);
                } catch (RuntimeException | IOException e) {
                    writer.discard();
                    throw e;
                }
            });
        } catch (RuntimeException e) {
            // 조회가 중간에 깨져도 임시 파일은 남기지 않는다.
            writer.discard();
            throw e;
        }
    }

    /**
     * 사용자가 직접 입력한 SQL 실행 (chat 화면의 SQL 편집기).
     *
     * <p>미리보기와 다른 점은 SQL 의 출처뿐이고, 통과해야 하는 관문은 오히려 더 많다. <b>순서가 곧
     * 계약</b>이다 — 뒤의 관문은 앞의 관문이 내놓은 문장을 본다:
     * <ol>
     *   <li><b>semantic layer 관문</b> — 이름(semantic table→실테이블 + schema/database 한정)·값(코드명→코드값)·
     *       소스(참조 semantic table 이 이 연결의 것인지). 편집기에는 대화가 만든 문장이 그대로 붙여 넣어지는데,
     *       그 문장은 SL 어휘로 쓰여 있다.</li>
     *   <li><b>SELECT-only / 단일 statement</b> — {@link SqlCompiler} 판정. 검증을 못 했으면
     *       실행하지 않는다(fail-closed). 미리보기는 SQL 을 서버가 만들지만 여기 SQL 은 아무도 안 봤다.</li>
     *   <li><b>권한 셰이핑</b> — 미리보기와 같은 경로. 편집기가 RLS 우회로가 되면 미리보기에 건 관문이
     *       무의미해진다(대화로 못 보는 행을 SQL 로 보게 된다).</li>
     * </ol>
     *
     * <p>대상은 화면이 고른 소스 하나다 — 편집기라 해도 SQL 안에서 다른 DbSource 로 건너갈 수는 없다.
     */
    public SqlQueryResultDto query(String userId, Long universeSourceId, String sql, Integer limit) {
        DbSource conn = requireConnection(userId, universeSourceId);

        Long versionId = resolvedVersionId(conn, userId, null);
        Gated gated = editorGate(conn, userId, sql, versionId);

        int rowLimit = clampLimit(limit);
        RowCap cap = RowCap.of(conn, sqlCapRows(gated.executable().sql(), conn, rowLimit + 1L));

        PreviewCollector result = new PreviewCollector();
        ExecutableSql capped = capUserSql(gated.executable().sql(), cap);
        ReverseCodeMappingApplier.BatchMapper mapper = reverseMapper(conn, userId, versionId, gated);
        QueryGuardGateService.Admission admission = admitted(conn, userId, capped);
        boolean truncated;
        try {
            truncated = admission.run(clearance -> sqlExecutor.streamBounded(capped,
                    conn, new SqlExecutor.BoundedRead(rowLimit), browseContext("sql-editor"), userId,
                    relabeled(masked(result, editorMasker(conn, userId, gated)), mapper), clearance));
        } catch (RuntimeException e) {
            throw columnDeniedOr(gated, touchesMasked(conn, userId, gated, false), e);
        }
        result.retypeLabeled(mapper);
        boolean shaped = gated.executable().accessApplied();
        return new SqlQueryResultDto(result.columns(), result.rows(), truncated, shaped,
                AccessNotices.build(shaped, gated.executable().distortionContexts()),
                AccessDisclosure.of(gated.executable().accessRules()),
                toResolvedNames(gated.rewritten()));
    }

    /**
     * 편집기가 이 문장을 돌릴 때 DB 로 보내는 문장 — 요청자의 Access Rule 이 걸린 채다. 읽기 전용 표시용이라
     * 이 결과를 다시 실행에 넣지 않는다: 셰이핑본은 다시 셰이핑되지 않는다. 실행은 늘 {@link #query} 가
     * 사용자가 쓴 문장에서 새로 셰이핑한다.
     */
    public ShapedSqlDto shapedSql(String userId, Long universeSourceId, String sql) {
        DbSource conn = requireConnection(userId, universeSourceId);
        SemanticSqlGateway.Executable executable = editorGate(conn, userId, sql, null).executable();
        // 같은 규칙이 문장 안 여러 자리에 주입돼도 화면에는 한 줄이다 — 자리는 table 이름으로 다시 짚는다.
        Set<ShapedSqlDto.Rule> rules = new LinkedHashSet<>();
        for (AccessShaper.AppliedRule applied : executable.accessRules()) {
            rules.add(new ShapedSqlDto.Rule(applied.table(), applied.semanticTable(), applied.type(),
                    applied.description()));
        }
        return new ShapedSqlDto(executable.sql().sql(), executable.accessApplied(),
                executable.accessPlaceholders(), List.copyOf(rules));
    }

    /**
     * 편집기의 문장을 다시 돌릴 것으로 보관할 형태 — 편집기가 같은 소스에서 돌릴 때 거는 이름 해소까지 건 본문이고,
     * 셰이핑 전이다. 편집기에는 Semantic Layer 이름으로 쓴 문장이 들어오는데, 그대로 보관하면 semantic table·semantic column 이름이
     * 바뀐 뒤 다른 것을 가리킨다. 파라미터·날짜 자리는 풀지 않고 남긴다. 거부는 편집기처럼 예외다.
     *
     * @param universeSourceId 풀 소스 — 저장물이 박은 실행 좌표, 비었으면 문장이 읽는 semantic table 로 유도한 소스. 기본 소스로
     *        대신하지 않는다 — 소스가 여럿인 범위에서 첫 소스로 풀면 다른 소스의 표를 짚은 문장이 거부된다
     * @return 소스가 없으면 받은 그대로 — 소스가 갈린 문장이거나 semantic table 을 짚지 않은 문장이다. 자리를 되돌리지 못해도 받은 그대로다
     */
    public String storedForm(String userId, Long universeSourceId, String sql) {
        if (universeSourceId == null) {
            return sql;
        }
        Optional<DbSource> conn = dbConnectionService.dbSourceOfBinding(userId, universeSourceId);
        if (conn.isEmpty()) {
            return sql;
        }
        // 거부는 편집기가 돌릴 문장으로 판정한다 — sentinel 을 넣은 문장은 리터럴 밖의 자리 때문에 거부될 수 있다.
        String expanded = requireRouted(storedRewrite(conn.get(), userId, sql)).sql();
        SqlTemplatePlaces places = SqlTemplatePlaces.hold(sql);
        if (places.held().isEmpty()) {
            return expanded;
        }
        // 되돌린 문장이 오늘 편집기가 돌릴 문장과 같을 때만 보관한다 — 리터럴 밖의 자리는 sentinel 이 컬럼 이름으로 읽혀 다르게 풀릴 수 있다.
        return storedFormOn(conn.get(), userId, places.sql())
                .flatMap(places::release)
                .filter(kept -> GoldSqlTemplateResolver.resolveWithTrace(kept).sql().equals(expanded))
                .orElse(sql);
    }

    /**
     * {@link #storedForm} 과 같은 관문을 호출자가 저장물의 좌표로 가린 연결 위에서 건다. 거부는 예외가 아니라 empty 다.
     */
    public Optional<String> storedFormOn(DbSource conn, String userId, String sql) {
        SemanticSqlGateway.Rewritten rewritten = storedRewrite(conn, userId, sql);
        return rewritten.rejected() ? Optional.empty() : Optional.ofNullable(rewritten.sql());
    }

    private SemanticSqlGateway.Rewritten storedRewrite(DbSource conn, String userId, String sql) {
        // 길이 상한(MAX_SQL_LENGTH)은 걸지 않는다 — 저장이 받아 온 길이를 여기서 좁히지 않는다.
        String trimmed = SqlText.stripStatementTerminator(sql);
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(trimmed)
                .userId(userId)
                .attributes(RequestAttributeContext.current())
                .connection(conn)
                .option(SqlExecutionOption.EXECUTE)
                .logCtx("db-browse-save:" + conn.getId())
                .browsesDatabase(true)
                .build();
        return semanticSqlGateway.rewrite(request);
    }

    /**
     * 저장된 NL2SQL 항목의 문장을 다시 읽는다 — 결과 저장소가 첫 page 만 보관하므로 그 밖의 행은 여기서 온다.
     * 편집기와 <b>같은 관문</b>(Semantic Layer·SELECT-only·권한 셰이핑)과 같은 Masking 을 이 요청자로 새로 건다 —
     * 두 벌이 되면 편집기에 붙여 넣은 문장과 결과 표의 다음 page 가 다른 행을 보인다.
     *
     * <p><b>계약</b>: {@code conn} 은 호출자가 이미 권한을 가린 연결이다 — 여기서 열람자의 범위를 대조하지 않는다
     * (운영자는 다른 Universe 의 turn 을 연다). 거부는 편집기처럼 예외다.
     *
     * <p>편집기와 같이 Code Mapping 역매핑을 건다 — 저장본 첫 page 가 라벨이므로 다음 page 도 라벨이어야 한다.
     *
     * @param versionId 셰이핑·역매핑이 볼 version. null 이면 연결의 Universe main(사람이 여는 page·내려받기).
     *                  turn 과 대조하거나 turn 을 잇는 소비자(채점·재개)는 turn 이 돈 version 을 넘긴다 — 창 안
     *                  행이 그 version 으로 셰이핑돼 저장됐으므로, main 으로 읽으면 창 밖 행만 다른 규칙이 된다.
     * @param mask false 면 가리지 않은 원본 — 사람에게 가지 않는 소비자(채점·재개)용
     * @return 한도에서 끊겼는지
     */
    public boolean readStoredStatement(DbSource conn, String userId, String sql, Long versionId, int offset,
                                       int maxRows, boolean mask, SqlExecutor.RowBatchHandler sink) {
        return prepareStoredStatement(conn, userId, sql, versionId, mask).read(offset, maxRows, sink);
    }

    /**
     * {@link #readStoredStatement} 의 앞 절반 — 관문·Masking 사전·Code Mapping 사전을 여기서 다 읽는다. 돌려준
     * {@link StoredStatement#read} 는 원격 DB 만 읽으므로, 요청 thread 밖(내려받기 stream)에서 불러도 신원·권한
     * 속성·JPA 에 기대지 않는다. 거부는 여기서 예외다 — stream 을 열기 전에 상태 코드로 돌려주게.
     */
    public StoredStatement prepareStoredStatement(DbSource conn, String userId, String sql, Long versionId,
                                                  boolean mask) {
        return prepareStoredStatement(conn, userId, sql, versionId, mask, false);
    }

    /**
     * Permit 로 연 다시 읽기 — Hide from everyone 컬럼만 가리고 Hide from users·Hide on screens 컬럼은 원본으로 둔다. 관문·역매핑은
     * {@link #prepareStoredStatement} 와 같다. 계약: Permit 를 쥐었는지는 부르는 쪽이 판정했다.
     */
    public StoredStatement prepareLiftedStoredStatement(DbSource conn, String userId, String sql) {
        return prepareStoredStatement(conn, userId, sql, null, true, true);
    }

    private StoredStatement prepareStoredStatement(DbSource conn, String userId, String sql, Long versionId,
                                                   boolean mask, boolean lifted) {
        Long resolvedVersionId = resolvedVersionId(conn, userId, versionId);
        Gated gated = storedGate(conn, userId, sql, resolvedVersionId);
        StoredStatement statement = statementOf(conn, userId, resolvedVersionId, gated, mask, lifted);
        // 저장 문장을 다시 읽는 것도 고객 DB 로 나가는 실행이다. 창·상한을 씌우기 전 원문을 판정한다 — 창은 그 문장이 DB 를
        // 붙잡는 비용을 바꾸지 않고, 원문으로 판정해야 page 마다 다른 문장이 pool 에 쌓이지 않는다. 판정은 여기(요청 thread)서
        // 끝낸다: 막히면 stream 을 열기 전에 상태 코드로 돌려준다.
        statement.admission = admitted(conn, userId, gated.executable().sql());
        return statement;
    }

    /**
     * 두 사람이 저장된 문장을 지금 똑같이 읽는가 — 어느 쪽에도 Access Rule 이 걸리지 않고 관문이 같은 실행 문장을 내면 같은
     * 행이다. Masking 은 보는 쪽이 따로 건다. 어느 한쪽이라도 거부되면 false.
     */
    public boolean readsAlike(DbSource conn, String sql, String userA, String userB) {
        try {
            SemanticSqlGateway.Executable a = storedGate(conn, userA, sql, null).executable();
            SemanticSqlGateway.Executable b = storedGate(conn, userB, sql, null).executable();
            // 규칙이 걸린 문장은 같아 보여도 같다고 하지 않는다 — 관문은 규칙의 변수를 이 요청의 속성으로 채우므로 다른 사람의
            // 셰이핑을 여기서 재현할 수 없다. 저장본은 그 turn 의 속성으로 걸러진 행이다.
            return !restricted(a) && !restricted(b) && a.sql().equals(b.sql());
        } catch (BusinessException e) {
            return false;
        }
    }

    private static boolean restricted(SemanticSqlGateway.Executable e) {
        return e.accessApplied() || !e.accessRules().isEmpty() || !e.deniedColumns().isEmpty();
    }

    private Gated storedGate(DbSource conn, String userId, String sql, Long versionId) {
        String trimmed = sql == null ? "" : SqlText.stripStatementTerminator(sql);
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "다시 읽을 SQL이 없습니다.");
        }
        // 길이 상한(MAX_SQL_LENGTH)은 걸지 않는다 — 사람이 붙여 넣은 문장이 아니라 이미 실행된 문장이다.
        return gate(conn, userId, trimmed, versionId, "nl2sql-reread:" + conn.getId(), false);
    }

    /**
     * agent 가 쓴 문장을 그 agent 가 보는 version 위의 관문에 태운다. 관문·Masking 은 편집기와, 역매핑은 저장본 다시 읽기와
     * 같다 — 질의 agent 의 {@code ExecuteSql} 처럼 결과가 라벨로 온다. 편집기와 달리 문장이 짚은 semantic table 의 DB Source 로 옮겨
     * 간다 — {@code conn} 은 semantic table 을 짚지 않은 문장이 도는 기본 자리다. 거부는 편집기처럼 예외다.
     *
     * <p>실행은 {@link AgentSqlService} 가 Query Guard 를 지나 한다 — 여기서 읽는 문을 따로 두면 그 판정을 건너뛰는 길이
     * 하나 더 생긴다.
     *
     * @param versionId       null 이면 연결의 Universe main
     * @param keepDecimal     true 면 {@code BigDecimal} 셀을 문자열로 바꾸지 않고 그대로 싣는다 — 값으로 계산하는 호출자용
     */
    AgentStatement agentStatement(DbSource conn, String userId, String sql, Long versionId,
                                  boolean keepDecimal) {
        Long resolvedVersionId = resolvedVersionId(conn, userId, versionId);
        Gated gated = gate(conn, userId, normalizeSql(sql), resolvedVersionId, "agent-sql:" + conn.getId(), true,
                false);
        DbSource runOn = gated.rewritten().connection() != null ? gated.rewritten().connection() : conn;
        return new AgentStatement(runOn, userId, resolvedVersionId, gated, keepDecimal);
    }

    /**
     * 읽기 전용이 아닌 agent 문장이 어느 DB Source 로 가는지와 이름 해소가 무엇을 바꾸는지 — 실행문은 만들지 않는다. 쓰기는 이름을
     * 풀지 않고 쓴 그대로 돌므로, 이 결과는 소스 판정과 semantic 이름을 썼는지 보는 데만 쓴다. agent 문장처럼 짚은 semantic
     * table 의 DB Source 로 옮겨 간다.
     *
     * @param versionId 이미 푼 version — {@link #resolvedVersionId}
     */
    SemanticSqlGateway.Rewritten writeRoute(DbSource conn, String userId, String sql, Long versionId) {
        return semanticSqlGateway.rewriteWrite(SemanticSqlRequest.builder()
                .sql(sql)
                .userId(userId)
                .versionId(versionId)
                .attributes(RequestAttributeContext.current())
                .connection(conn)
                .option(SqlExecutionOption.EXECUTE)
                .logCtx("agent-write:" + conn.getId())
                .followsSource(true)
                .build());
    }

    /** @param mapper null 이면 라벨로 덮을 Code Mapping 이 없다 */
    record Presented(SqlExecutor.RowBatchHandler handler, ReverseCodeMappingApplier.BatchMapper mapper) {
    }

    /** 관문을 지난 agent 문장 — 한 page 를 읽거나, 같은 행을 다른 자리(보관)로 흘릴 때 사람에게 낼 처리를 빌려준다. */
    final class AgentStatement {

        private final DbSource conn;
        private final String userId;
        private final Long versionId;
        private final Gated gated;
        private final boolean keepDecimal;

        private AgentStatement(DbSource conn, String userId, Long versionId, Gated gated, boolean keepDecimal) {
            this.conn = conn;
            this.userId = userId;
            this.versionId = versionId;
            this.gated = gated;
            this.keepDecimal = keepDecimal;
        }

        /** 이 문장이 실제로 도는 연결. */
        DbSource connection() {
            return conn;
        }

        ExecutableSql executable() {
            return gated.executable().sql();
        }

        SemanticSqlGateway.Rewritten rewritten() {
            return gated.rewritten();
        }

        /** 관문이 문장에 건 셰이핑 — 무엇이 걸렸는지(고지·규칙)를 이 문장 밖에서 모으는 쪽이 읽는다. */
        SemanticSqlGateway.Executable shaping() {
            return gated.executable();
        }

        /** 열 권한이 걸린 이 문장의 실행이 "그런 컬럼 없음" 으로 죽었으면 그 판정, 아니면 null. */
        AccessDenialGrade.ColumnDenied columnDenied(Throwable error) {
            return AccessDenialGrade.fromDbError(AccessDenialGrade.columnRuleTables(gated.executable()),
                    gated.rewritten().names(), error);
        }

        boolean touchesMasked() {
            return DbBrowseService.this.touchesMasked(conn, userId, gated, false);
        }

        /**
         * Query Guard 가 판정할 문장. 행 상한을 SQL 에 넣는 transport 는 상한을 두른 문장이 DB 에 닿으므로 그 문장이다.
         * 그 밖의 transport 는 원문이다 — 상한을 드라이버가 걸어 원문이 그대로 닿는다.
         */
        ExecutableSql judgedSql(int offset, int maxRows) {
            return conn.requiresRowCapInSql() ? readPlan(executable(), conn, offset, maxRows).sql() : executable();
        }

        SqlQueryResultDto read(int offset, int maxRows, ExecutionClearance clearance) {
            PreviewCollector result = collector();
            boolean truncated = statementOf(conn, userId, versionId, gated, true).read(offset, maxRows, result,
                    clearance);
            return resultOf(result, truncated);
        }

        PreviewCollector collector() {
            return new PreviewCollector(keepDecimal);
        }

        /**
         * {@code sink} 앞에 라벨과 읽는 사람의 Masking 을 끼운다 — 부를 때마다 새것이다(역매핑이 읽는 동안 라벨로 덮은 컬럼을
         * 누적하고, 그것이 {@link Presented#mapper()} 에 남는다).
         */
        Presented presented(SqlExecutor.RowBatchHandler sink) {
            ReverseCodeMappingApplier.BatchMapper mapper = reverseMapper(conn, userId, versionId, gated);
            return new Presented(relabeled(masked(sink, editorMasker(conn, userId, gated)), mapper), mapper);
        }

        SqlQueryResultDto resultOf(PreviewCollector result, boolean truncated) {
            boolean shaped = gated.executable().accessApplied();
            return new SqlQueryResultDto(result.columns(), result.rows(), truncated, shaped,
                    AccessNotices.build(shaped, gated.executable().distortionContexts()),
                    AccessDisclosure.of(gated.executable().accessRules()),
                    toResolvedNames(gated.rewritten()));
        }
    }

    private StoredStatement statementOf(DbSource conn, String userId, Long versionId, Gated gated,
                                        boolean mask) {
        return statementOf(conn, userId, versionId, gated, mask, false);
    }

    private StoredStatement statementOf(DbSource conn, String userId, Long versionId, Gated gated,
                                        boolean mask, boolean lifted) {
        return new StoredStatement(conn, userId, gated,
                mask ? editorMasker(conn, userId, gated, lifted) : null,
                mask && touchesMasked(conn, userId, gated, lifted),
                reverseMapper(conn, userId, versionId, gated));
    }

    // 관문(이름 해소)과 라벨이 같은 version 을 봐야 한다 — 각자 main 을 풀면 그 사이 main commit 이 둘을 가른다.
    Long resolvedVersionId(DbSource conn, String userId, Long versionId) {
        return semanticSqlGateway.resolveVersionId(SemanticSqlRequest.builder()
                .userId(userId).connection(conn).versionId(versionId).build());
    }

    /**
     * 결과를 라벨로 되돌리는 역매핑 — 편집기·편집기 내보내기·저장본 다시 읽기·agent 읽기가 같은 것을 건다. 한 경로만 빠지면
     * 같은 문장이 답 표에서는 라벨, 그 경로에서는 코드로 보인다. 읽는 동안 매핑된 컬럼을 누적하므로 읽기 한 번에 하나씩 만든다.
     *
     * @param versionId 같은 요청의 관문에 넘긴 값 — {@link #resolvedVersionId} 로 푼 것이어야 한다
     */
    private ReverseCodeMappingApplier.BatchMapper reverseMapper(DbSource conn, String userId, Long versionId,
                                                                Gated gated) {
        return reverseCodeMappingApplier.newBatchMapper(userId, versionId, new ReverseCodeMappingApplier.Evidence(
                gated.rewritten().selectAliasTrace(), gated.rewritten().concatenations(), null));
    }

    /** 관문을 지난 저장 문장 — 한 번 읽는다(역매핑이 읽는 동안 매핑된 컬럼을 누적한다). */
    public final class StoredStatement {

        private final DbSource conn;
        private final String userId;
        private final Gated gated;
        private final ExecutableSql sql;
        private final SensitiveMasker.BatchMasker masker;
        // 실패한 뒤가 아니라 만들 때 가린다 — 요청 thread 밖의 stream 은 Masking 사전을 읽지 못한다.
        private final boolean touchesMasked;
        private final ReverseCodeMappingApplier.BatchMapper mapper;
        private final List<String> accessNotices;
        private final List<Map<String, Object>> accessRules;
        // null 이면 부르는 쪽이 판정해 증표를 넘긴다(agent 읽기).
        private QueryGuardGateService.Admission admission;
        // 부르는 쪽이 흘리기 전에 이미 세었다 — stream 이 또 세면 문장이 세 번 돈다.
        private boolean counted;

        private StoredStatement(DbSource conn, String userId, Gated gated,
                                SensitiveMasker.BatchMasker masker, boolean touchesMasked,
                                ReverseCodeMappingApplier.BatchMapper mapper) {
            SemanticSqlGateway.Executable executable = gated.executable();
            this.conn = conn;
            this.userId = userId;
            this.gated = gated;
            this.sql = executable.sql();
            this.masker = masker;
            this.touchesMasked = touchesMasked;
            this.mapper = mapper;
            this.accessNotices = AccessNotices.build(executable.accessApplied(), executable.distortionContexts());
            this.accessRules = AccessDisclosure.of(executable.accessRules());
        }

        /**
         * 이 문장에 이 요청자로 새로 건 셰이핑의 고지 — 다시 읽은 행을 사람에게 돌려주는 응답이 행과 함께 싣는다. 그 turn 의 고지는
         * 물은 사람과 그때의 규칙으로 판정한 것이라 대신할 수 없다. 셰이핑이 없었으면 빈 목록이다.
         */
        public List<String> accessNotices() {
            return accessNotices;
        }

        /** 이 문장에 실제로 들어간 Access Rule 의 사용자용 사본 — 셰이핑이 없었으면 {@code null}. */
        public List<Map<String, Object>> accessRules() {
            return accessRules;
        }

        /**
         * 한 번 읽는다. 첫 page 는 실측을 남기고, 창을 씌워 다시 도는 이어 읽기는 판정만 잇는다 — 그 시간은 문장의 비용이 아니다.
         *
         * @return 한도에서 끊겼는지
         */
        public boolean read(int offset, int maxRows, SqlExecutor.RowBatchHandler sink) {
            QueryGuardGateService.Admission judged = judged();
            try {
                return judged.run(Clock.systemUTC(), offset <= 0, clearance -> read(offset, maxRows, sink, clearance));
            } catch (RuntimeException e) {
                throw columnDeniedOr(gated, touchesMasked, e);
            }
        }

        /**
         * 행 전부를 흘린다 — 판정만 잇고 실측은 남기지 않는다: 받는 쪽(내려받기 응답)의 속도가 시간에 들어 문장의 비용이 아니고,
         * 흘리는 thread 에서 실측을 쓰지 않아야 이 읽기가 JPA 에 기대지 않는다.
         *
         * <p>상한이 없으니 끊김은 소스(PROXY gateway)가 앞 행만 줬다는 뜻뿐이다 — 받은 행은 전체가 아니라 거부한다. 이미 흘린
         * 행은 거둘 수 없으므로, 부르는 쪽은 소스가 끊은 줄 미리 아는 항목을 이 앞에서 거른다.
         */
        public void stream(SqlExecutor.RowBatchHandler sink) {
            QueryGuardGateService.Admission judged = judged();
            boolean cut;
            try {
                cut = judged.run(Clock.systemUTC(), false, clearance -> {
                    if (!counted) {
                        requireUnderRowCap(clearance);
                    }
                    return read(0, Integer.MAX_VALUE, sink, clearance);
                });
            } catch (RuntimeException e) {
                throw columnDeniedOr(gated, touchesMasked, e);
            }
            if (cut) {
                throw SqlExecutor.sourceCutRefusal();
            }
        }

        /**
         * {@link #stream} 이 흘리기 전에 하는 셈을 지금 한다 — 내려받기는 응답을 열기 전에 요청 thread 에서 부른다: stream 안의
         * 거절은 이미 연 파일 응답이라 상태 코드와 사유로 돌아가지 못한다. 부른 뒤의 stream 은 다시 세지 않는다.
         */
        public void requireUnderRowCap() {
            QueryGuardGateService.Admission judged = judged();
            try {
                judged.run(Clock.systemUTC(), false, clearance -> {
                    requireUnderRowCap(clearance);
                    return null;
                });
            } catch (RuntimeException e) {
                throw columnDeniedOr(gated, touchesMasked, e);
            }
            counted = true;
        }

        /**
         * 결과 행 상한이 있으면 흘리기 전에 한 번 끝까지 세어 본다 — 흘린 행은 거둘 수 없어, 상한을 넘는 결과를 흘리다 거절하면 잘린
         * 파일이 나간다. 문장이 두 번 돈다. ⚠️ 두 읽기 사이에 행이 늘어 상한을 넘으면 두 번째 읽기가 흘리던 중에 거절된다.
         */
        private void requireUnderRowCap(ExecutionClearance clearance) {
            if (ResultRowCap.of(sql, conn) == ResultRowCap.NONE) {
                return;
            }
            ReadPlan plan = readPlan(sql, conn, 0, Integer.MAX_VALUE);
            sqlExecutor.streamBounded(plan.sql(), conn,
                    new SqlExecutor.BoundedRead(List.of(), Integer.MAX_VALUE, plan.skippedByDriver(), EXPORT_BATCH_ROWS),
                    browseContext("nl2sql-reread-count"), userId, new SqlExecutor.RowBatchHandler() {
                        @Override
                        public void onHeader(List<ColumnHeader> columns) {
                        }

                        @Override
                        public void onBatch(List<Object[]> batch) {
                        }
                    }, clearance);
        }

        private QueryGuardGateService.Admission judged() {
            if (admission == null) {
                throw new IllegalStateException("판정 없이 만든 저장 문장은 부르는 쪽의 ExecutionClearance 로 읽는다.");
            }
            return admission;
        }

        boolean read(int offset, int maxRows, SqlExecutor.RowBatchHandler sink, ExecutionClearance clearance) {
            SqlExecutor.RowBatchHandler handler = relabeled(masked(sink, masker), mapper);
            ReadPlan plan = readPlan(sql, conn, offset, maxRows);
            boolean truncated = sqlExecutor.streamBounded(plan.sql(), conn,
                    new SqlExecutor.BoundedRead(List.of(), maxRows, plan.skippedByDriver(), EXPORT_BATCH_ROWS),
                    browseContext("nl2sql-reread"), userId, handler, clearance);
            retypeLabeled(sink);
            return truncated;
        }

        private void retypeLabeled(SqlExecutor.RowBatchHandler sink) {
            if (sink instanceof PreviewCollector collected) {
                collected.retypeLabeled(mapper);
            }
        }
    }

    private record PreviewWindow(RowCap cap, int skippedByDriver) {
    }

    /**
     * 미리보기 한 page 를 읽을 행 조각과 드라이버가 건너뛸 앞 행 수. 조각에는 "더 있음" 을 판정할 한 행이 함께 든다.
     *
     * <p>PROXY 의 뒤 page 는 건너뛰기를 문장에 싣는다 — gateway 는 받은 문장에 제 상한을 걸므로, 앞 행부터 읽게 두면
     * 그 상한이 요청한 구간 앞에서 끊어 뒤 page 가 늘 빈 채 "더 있음" 으로 온다. 조각은 {@link #decorate} 가 짠 최외곽
     * SELECT 에 걸리고 정렬도 거기 있으므로 rowWindowTail 이 먼저다. 문장 안에서 건너뛸 수 없는 방언(ASE)과 JDBC·BigQuery
     * 는 앞 행까지 읽어 드라이버에서 건너뛴다.
     */
    private static PreviewWindow previewWindow(DbSource conn, int offset, int rows,
                                               TablePreviewRequest.SortSpec sort) {
        if (offset > 0 && conn.requiresRowCapInSql()) {
            DbType dbType = conn.getDbType();
            boolean ordered = sort != null && sort.column() != null && !sort.column().isBlank();
            Optional<RowCap> window = DialectSyntax.rowWindowTail(dbType, offset, rows + 1L, ordered)
                    .map(tail -> new RowCap("", " " + tail))
                    .or(() -> DialectSyntax.rowWindow(dbType, offset, rows + 1L)
                            .map(w -> new RowCap(w.prefix(), w.suffix())));
            if (window.isPresent()) {
                return new PreviewWindow(window.get(), 0);
            }
        }
        return new PreviewWindow(RowCap.of(conn, offset + rows + 1), offset);
    }

    /** 한 page 를 읽으려 DB 로 보내는 문장과, 그 문장이 앞에서 건너뛰지 못해 드라이버가 버릴 행 수. */
    private record ReadPlan(ExecutableSql sql, int skippedByDriver) {
    }

    private static ReadPlan readPlan(ExecutableSql sql, DbSource conn, int offset, int maxRows) {
        int safeOffset = Math.max(0, offset);
        // + 1 — "더 있음" 을 판정할 한 행. 결과 행 상한이 있으면 창을 SQL 에 싣지 않는다: 창만 받으면 앞 행부터 센 결과 전체를
        // 모른다.
        Optional<ExecutableSql> windowed = safeOffset == 0 || ResultRowCap.of(sql, conn) > ResultRowCap.NONE
                ? Optional.empty()
                : windowUserSql(sql, conn, safeOffset, (long) maxRows + 1);
        if (windowed.isPresent()) {
            return new ReadPlan(windowed.get(), 0);
        }
        // 드라이버는 앞 offset 행을 읽고 버린다 — SQL 상한도 offset 을 포함해야 마지막 page 가 안 잘린다.
        return new ReadPlan(capUserSql(sql, RowCap.of(conn, sqlCapRows(sql, conn, (long) safeOffset + maxRows + 1))),
                safeOffset);
    }

    /**
     * SQL 에 넣을 행 상한 — {@code rows} 와, 결과 행 상한이 있으면 그 다음 행까지 중 큰 것. SQL 에 상한을 넣는 transport(PROXY)는
     * 받은 행으로만 결과 행 상한을 판정하므로({@link SqlExecutor#streamBounded}) 상한 다음 행이 와야 넘었는지 안다. 그 행들이 힙에
     * 드는 것은 gateway 가 결과를 통째로 materialize 하는 transport 의 대가다.
     */
    private static int sqlCapRows(ExecutableSql sql, DbSource conn, long rows) {
        long rowCap = ResultRowCap.of(sql, conn);
        long probe = rowCap > ResultRowCap.NONE ? rowCap + 1 : 0;
        return (int) Math.min(Math.max(rows, probe), Integer.MAX_VALUE);
    }

    /**
     * 사용자 SQL 에 행 창(앞 {@code offset} 행 건너뛰기 + {@code rows} 행까지)을 실어 DB 가 건너뛰게 한다. 실을 수
     * 없으면 empty — 호출자는 드라이버에서 건너뛴다.
     *
     * <p>최외곽 질의 끝에 덧붙이는 것이 먼저다: 감싸지 않으므로 사용자의 {@code ORDER BY} 가 그 자리에서 창을
     * 정한다. 감싸기는 PROXY 에서만 쓴다 — gateway 가 결과를 통째로 materialize 하므로 SQL 에 창이 없으면 앞 행이
     * 힙에 쌓이고, 그 transport 는 이미 {@link #capUserSql} 로 감싸고 있어 정렬 보장이 그보다 내려가지 않는다.
     * JDBC·BigQuery 는 감싸지 않는다 — 정렬이 서브쿼리로 내려가고(MariaDB 는 버린다, MSSQL 은 거부한다) 같은
     * 이름의 출력 컬럼 둘이 {@code SELECT *} 에서 거부되어, 드라이버로 읽던 문장이 깨지거나 다른 순서가 된다.
     */
    private static Optional<ExecutableSql> windowUserSql(ExecutableSql sql, DbSource conn, long offset,
                                                         long rows) {
        DbType dbType = conn.getDbType();
        Optional<String> tail = outermostOrder(sql.sql(), conn)
                .flatMap(ordered -> DialectSyntax.rowWindowTail(dbType, offset, rows, ordered));
        if (tail.isPresent()) {
            // 줄바꿈 — 문장이 줄 주석으로 끝나도 창이 먹히지 않게.
            return Optional.of(sql.wrapped("", "\n" + tail.get()));
        }
        if (!conn.requiresRowCapInSql()) {
            return Optional.empty();
        }
        return DialectSyntax.rowWindow(dbType, offset, rows)
                .map(w -> sql.wrapped("SELECT " + w.prefix() + "* FROM (\n", "\n) quvi_editor_q" + w.suffix()));
    }

    /**
     * 덧붙인 행 창과 겹치거나 그 뒤에 와야 하는 최외곽 절 — 이 중 하나라도 있으면 덧붙이지 않는다. ORDER BY 뒤
     * 절이 새로 생겨도 {@link #outermostOrder} 의 끝자리 대조가 막는다.
     */
    private static final List<String> TRAILING_CLAUSES = List.of("top", "limit", "offset", "fetch", "settings",
            "format", "distribute", "cluster", "sort", "compute", "locks", "isolation", "optimizeFor", "browse",
            "plan");

    /**
     * 최외곽 질의 끝에 행 창을 덧붙일 수 있으면 그 질의가 {@code ORDER BY} 로 끝나는지, 덧붙일 수 없으면 empty.
     * 읽지 못한 문장도 empty 다 — 끝이 어디인지 모르는 채로 붙이면 문법 오류이거나 다른 절에 먹힌다.
     */
    private static Optional<Boolean> outermostOrder(String sql, DbSource conn) {
        Expression root;
        try {
            root = SqlAst.parseOne(sql, Dialect.of(conn.resolveDialect()));
        } catch (ParseException | IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!(root instanceof Select || root instanceof SetOperation) || !root.hasSpan()) {
            return Optional.empty();
        }
        for (String key : TRAILING_CLAUSES) {
            if (root.arg(key) != null) {
                return Optional.empty();
            }
        }
        // 최외곽 질의의 마지막 글자가 마지막 자식 절의 끝이어야 한다 — 자식으로 남지 않은 꼬리가 있으면 그 뒤에 붙는다.
        Expression last = null;
        for (Expression child : root.children()) {
            if (!child.hasSpan()) {
                return Optional.empty();
            }
            if (last == null || child.end() > last.end()) {
                last = child;
            }
        }
        if (last == null || last.end() != root.end()) {
            return Optional.empty();
        }
        return Optional.of(last == root.node("order"));
    }

    // 역매핑이 Masking 보다 먼저다 — 저장본의 가림 판정도 라벨이 된 행에 걸렸다.
    static SqlExecutor.RowBatchHandler relabeled(SqlExecutor.RowBatchHandler handler,
            ReverseCodeMappingApplier.BatchMapper mapper) {
        if (mapper == null) {
            return handler;
        }
        return new SqlExecutor.RowBatchHandler() {
            private List<ColumnHeader> headers = List.of();

            @Override
            public void onHeader(List<ColumnHeader> columns) throws Exception {
                headers = columns;
                handler.onHeader(columns);
            }

            @Override
            public void onBatch(List<Object[]> batch) throws Exception {
                mapper.apply(headers, batch);
                handler.onBatch(batch);
            }
        };
    }

    /**
     * 이미 실행된 결과 캐리어를 편집기 그리드가 쓰는 형태로 옮긴다 — 자연어 경로처럼 실행을 여기서
     * 하지 않은 호출자용({@link DbBrowseNl2SqlService}).
     *
     * <p>⛔ 셰이핑·SELECT-only 를 여기서 다시 걸지 않는다. 이미 실행된 SQL 이라 통과할 관문은 지났고,
     * 다시 걸면 같은 술어가 두 번 주입된다.
     *
     * @param totalRowCount 실행이 센 전체 행 수(모르면 null). 상한 표시는 이 값 기준이라, 표에 담은
     *                      행 수만 보고 판정할 때보다 정확하다.
     */
    public SqlQueryResultDto toGridResult(SqlResult result, Integer limit, Integer totalRowCount) {
        if (result == null) {
            return new SqlQueryResultDto(List.of(), List.of(), false, false,
                    List.of(), null, List.of());
        }
        int rowLimit = clampLimit(limit);
        List<TablePreviewDto.PreviewColumn> columns = result.columns().stream()
                .map(PreviewCollector::toPreviewColumn).toList();

        List<Object[]> rows = new ArrayList<>();
        for (Object[] row : result.rows()) {
            if (rows.size() >= rowLimit) break;
            Object[] copy = new Object[row.length];
            for (int i = 0; i < row.length; i++) {
                copy[i] = normalize(row[i]);
            }
            rows.add(copy);
        }
        boolean truncated = result.rows().size() > rows.size()
                || (totalRowCount != null && totalRowCount > rows.size());
        // accessApplied·resolvedNames 는 그 관문을 건 쪽만 알 수 있다 — 여기서는 걸지 않았으므로 비운다.
        return new SqlQueryResultDto(columns, rows, truncated, false,
                List.of(), null, List.of());
    }

    // ===== helpers =====

    /**
     * 편집기 입력을 검증에 넣을 형태로 다듬는다. 끝의 세미콜론을 떼는 이유: 편집기에서 습관적으로
     * 붙는데 {@link #capUserSql} 이 이 SQL 을 서브쿼리로 감싸므로 세미콜론이 남으면 문법 오류가 된다.
     */
    private static String normalizeSql(String sql) {
        String trimmed = sql == null ? "" : SqlText.stripStatementTerminator(sql);
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "실행할 SQL이 없습니다.");
        }
        if (trimmed.length() > MAX_SQL_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "SQL이 너무 깁니다. (최대 " + MAX_SQL_LENGTH + "자)");
        }
        return trimmed;
    }

    /**
     * 사용자가 입력한 SQL 에 행 상한을 씌운다 — 상한을 SQL 로 걸어야 하는 transport 에서만.
     *
     * <p>서버가 조립한 SQL 과 달리 상한을 <b>안에</b> 넣을 수 없어(어디가 최외곽 SELECT 인지 모르고,
     * 자기 {@code LIMIT}/줄 주석으로 끝날 수도 있다) 감싼다. 대가는 사용자의 {@code ORDER BY} 가 한 겹
     * 내려가는 것 — 상한에 걸리면 "정렬 상위 N" 이 아닐 수 있다. 편집기는 사용자가 자기 {@code LIMIT} 을
     * 쓸 수 있는 자리라 이 대가를 받아들이고, 상한 없이 gateway 응답을 통째로 받는 쪽을 피한다.
     *
     * <p>줄바꿈은 SQL 이 줄 주석({@code -- ...})으로 끝나도 닫는 괄호가 먹히지 않게 하려고 넣는다.
     */
    private static ExecutableSql capUserSql(ExecutableSql sql, RowCap cap) {
        if (cap.isNone()) {
            return sql;
        }
        return sql.wrapped("SELECT " + cap.prefix() + "* FROM (\n",
                "\n) quvi_editor_q" + cap.suffix());
    }

    /**
     * PROXY gateway 가 audit/trace 에 쓰는 실행 식별자. DB 탐색은 대화 workflow 가 아니라 workflowId 가
     * 없으므로, 부를 때마다 새로 만든다 — 같은 화면의 조회 둘이 gateway 에서 한 실행으로 합쳐지면 안 된다.
     */
    private static String browseContext(String label) {
        return "db-browse-" + label + "-" + UUID.randomUUID();
    }

    /**
     * 이 요청이 볼 소스. 지목이 없을 때 <b>기본 좌표</b>를 쓰는 이유: 유일할 때만 답하는 해석을 쓰면
     * 소스를 여럿 든 범위에서 화면이 첫 진입에 통째로 열리지 않는다.
     */
    private DbSource requireConnection(String userId, Long universeSourceId) {
        return dbConnectionService.dbSourceForTurn(userId, universeSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "연결된 DB Source 가 없습니다. 관리자에게 DB Source 지정을 요청하세요."));
    }

    private String resolveSchema(DbSource conn, String schemaFilter) {
        String schema = schemaFilter != null && !schemaFilter.isBlank()
                ? schemaFilter
                : informationSchemaService.getDefaultSchema(conn.getId());
        if (schema != null) {
            validateIdentifier(conn, schema, "schema");
        }
        return schema;
    }

    private List<DbColumnMetadataDto> requireColumns(DbSource conn, String schema, String tableName) {
        List<DbColumnMetadataDto> columnMeta =
                informationSchemaService.getColumns(conn.getId(), tableName, schema);
        if (columnMeta.isEmpty()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "테이블을 찾을 수 없습니다: " + qualify(conn, schema, tableName));
        }
        return columnMeta;
    }

    /**
     * 필터·정렬 컬럼은 <b>카탈로그에 실재하는 이름</b>이어야 한다. guard 만으로도 injection 은
     * 막히지만, 실재 확인을 하면 오타가 드라이버 에러 문구가 아니라 우리 메시지로 나온다. 반환값은
     * 카탈로그가 준 철자다 — 방언마다 대소문자를 접어서 요청 그대로 quote 하면 컬럼을 못 찾는다.
     */
    private static String requireKnownColumn(DbSource conn, String column,
                                             List<DbColumnMetadataDto> columnMeta) {
        validateIdentifier(conn, column, "column");
        return columnMeta.stream()
                .map(DbColumnMetadataDto::getColumnName)
                .filter(name -> name != null && name.equalsIgnoreCase(column))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "테이블에 없는 컬럼입니다: " + column));
    }

    /**
     * PROXY 에서 거르기·정렬·값 목록은 표시를 지난 본문 <b>바깥</b>에 얹힌다 — 암호화 키가 걸린 컬럼이면 거르는 값이 평문
     * literal 로 나가 gateway·DB 에 새거나 평문과 암호문을 견줘 0행이 되고, 값 목록은 복호화 목록 밖의 이름으로 나온다.
     * 감싸는 길이 없으니 받지 않는다. JDBC 등은 이 문제가 없다(암호화 표시는 PROXY 에서만 쓴다).
     */
    private void refuseEncryptedColumns(DbSource conn, String userId, String table,
                                        List<TablePreviewRequest.ColumnFilter> filters,
                                        TablePreviewRequest.SortSpec sort) {
        if (!conn.isProxy()) {
            return;
        }
        if (filters != null) {
            for (TablePreviewRequest.ColumnFilter f : filters) {
                if (f != null) refuseEncryptedColumn(conn, userId, table, f.column());
            }
        }
        if (sort != null && sort.column() != null && !sort.column().isBlank()) {
            refuseEncryptedColumn(conn, userId, table, sort.column());
        }
    }

    private void refuseEncryptedColumn(DbSource conn, String userId, String table, String column) {
        if (!conn.isProxy()) {
            return;
        }
        boolean keyed = accessShapingService.shaperForConnection(conn, userId)
                .map(shaper -> shaper.keysColumn(table, column, accessShapingService.bindingOf(conn, userId)))
                .orElse(false);
        if (keyed) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "암호화된 컬럼은 이 화면에서 거르거나 정렬하거나 값 목록을 볼 수 없습니다: " + column);
        }
    }

    /**
     * 셰이핑된 본문을 <b>감쌀</b> 앞뒤 조각과 그 바인딩 값. 본문을 문자열로 들고 있지 않은 것이
     * 요점이다 — 장식이 후처리 결과를 고칠 수 없다.
     */
    record Decorated(String before, String after, List<Object> params) {

        ExecutableSql wrap(ExecutableSql base) {
            return base.wrapped(before, after);
        }
    }

    /**
     * 권한 셰이핑된 base SQL 위에 컬럼 필터와 정렬을 얹는다. 조건이 하나도 없으면 base 를 그대로
     * 돌려준다 — 필터 없는 미리보기가 서브쿼리를 한 겹 더 쓸 이유가 없다.
     *
     * <p><b>값은 파라미터로 바인딩한다</b>(SQL 에 끼우지 않는다) — 단 PROXY 는 wire 가 SQL string 하나라
     * bind 를 실을 자리가 없으므로({@link DbSource#requiresInlineLiterals()}) escape 한 문자열 literal 로
     * inline 하고 params 를 비운다. 양변이 {@link #castToString} 으로 문자열이라 literal 은 문자열 하나다(이스케이프는 방언 규칙).
     * 컬럼명은 guard + 실재 확인 후 방언 quote, 정렬 방향은 ASC/DESC 두 리터럴 중 하나로만 만든다.
     *
     * <p>⚠️ 컬럼을 걷어내는 Access Rule(relation 셰이핑)이 걸린 테이블이라면, 걷어낸 컬럼으로 필터·정렬을
     * 걸면 서브쿼리에 그 컬럼이 없어 DB 가 에러를 낸다. 카탈로그엔 있는 컬럼이라 여기서는 통과한다.
     */
    static Decorated decorate(DbSource conn,
                              List<TablePreviewRequest.ColumnFilter> filters,
                              TablePreviewRequest.SortSpec sort,
                              List<DbColumnMetadataDto> columnMeta,
                              RowCap cap) {
        List<String> conditions = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (filters != null) {
            for (TablePreviewRequest.ColumnFilter filter : filters) {
                if (filter == null) continue;
                String ref = ALIAS + "."
                        + quoteIdentifier(conn, requireKnownColumn(conn, filter.column(), columnMeta));
                List<String> values = filter.values() == null ? List.of()
                        : filter.values().stream().filter(Objects::nonNull).toList();
                // 고른 값이 하나도 없는 필터는 조건 없음으로 읽는다 — "아무것도 안 고름 = 0행" 으로
                // 해석하면 화면이 이유 없이 비어 보인다(프론트도 그 상태로는 보내지 않는다).
                if (values.isEmpty() && !filter.includeNull()) continue;

                List<String> alternatives = new ArrayList<>(2);
                if (!values.isEmpty()) {
                    String members;
                    if (conn.requiresInlineLiterals()) {
                        members = values.stream().map(value -> stringLiteral(conn, value))
                                .collect(Collectors.joining(", "));
                    } else {
                        members = "?, ".repeat(values.size() - 1) + "?";
                        params.addAll(values);
                    }
                    alternatives.add(castToString(conn, ref) + " IN (" + members + ")");
                }
                if (filter.includeNull()) {
                    alternatives.add(ref + " IS NULL");
                }
                conditions.add("(" + String.join(" OR ", alternatives) + ")");
            }
        }

        String orderBy = "";
        if (sort != null && sort.column() != null && !sort.column().isBlank()) {
            String ref = ALIAS + "."
                    + quoteIdentifier(conn, requireKnownColumn(conn, sort.column(), columnMeta));
            orderBy = " ORDER BY " + ref
                    + ("desc".equalsIgnoreCase(sort.direction()) ? " DESC" : " ASC");
        }

        if (conditions.isEmpty() && orderBy.isEmpty() && cap.isNone()) {
            return new Decorated("", "", List.of());
        }
        // 상한을 여기 넣는 이유: 이 SELECT 가 최외곽이고 ORDER BY 도 여기 있다. 권한 셰이핑된 base 는
        // 엔진이 만든 것이라 그 안쪽 어디에 무엇이 있는지 우리가 모른다.
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        return new Decorated("SELECT " + cap.prefix() + "* FROM (\n",
                "\n) " + ALIAS + where + orderBy + cap.suffix(), params);
    }

    /**
     * 그 방언에서 리터럴 밖으로 샐 수 있는 값은 거부한다 — 조건을 빼고 보내면 필터가 조용히 풀린다(fail-closed).
     */
    private static String stringLiteral(DbSource conn, String value) {
        // 역슬래시는 방언이 이스케이프해 적을 수 있어도(BigQuery) 받지 않는다 — 방언마다 문자열 안 역슬래시의 뜻이
        // 갈려, PROXY 로 inline 하는 값은 방언과 무관하게 한 기준으로 거른다.
        String literal = value.indexOf('\\') >= 0 ? null
                : Dialect.of(conn.resolveDialect()).untrustedStringLiteral(value);
        if (literal == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "필터 값에 SQL 로 안전하게 적을 수 없는 글자(역슬래시·제어문자)가 있습니다.");
        }
        return literal;
    }

    /**
     * 값 비교·distinct 목록을 전부 문자열로 맞추기 위한 방언별 CAST.
     *
     * <p>{@code default} 를 두지 않는다 — 새 {@link DbType} 이 추가되면 여기서 컴파일이 깨져야 한다.
     * 조용히 {@code VARCHAR(4000)} 으로 떨어지면 그 방언에서만 필터가 런타임에 실패한다.
     */
    private static String castToString(DbSource conn, String ref) {
        return DialectSyntax.castToString(conn, ref);
    }

    /** COUNT(*) 는 방언에 따라 Long 으로도, (Oracle NUMBER 처럼) 정규화된 문자열로도 온다. */
    private static long toLong(Object value) {
        if (value instanceof Number number) return number.longValue();
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static int clampLimit(Integer limit) {
        if (limit == null || limit <= 0) return DEFAULT_PREVIEW_ROWS;
        return Math.min(limit, MAX_PREVIEW_ROWS);
    }

    private static int clampOffset(Integer offset) {
        if (offset == null || offset <= 0) return 0;
        if (offset > MAX_PREVIEW_OFFSET) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "미리보기는 최대 " + MAX_PREVIEW_OFFSET + "행까지 이어볼 수 있습니다.");
        }
        return offset;
    }

    private static void validateIdentifier(DbSource conn, String identifier, String label) {
        if (!isGuarded(conn, identifier)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "사용할 수 없는 " + label + " 이름입니다: " + identifier);
        }
    }

    private static boolean isGuarded(DbSource conn, String identifier) {
        if (identifier == null || identifier.isEmpty() || IDENTIFIER_BREAKER.matcher(identifier).find()) {
            return false;
        }
        return !DialectSyntax.leavesIdentifiersBare(conn) || BARE_IDENTIFIER.matcher(identifier).matches();
    }

    /**
     * 식별자를 방언 quote 로 감싼다. injection 방어는 {@link #validateIdentifier} 가 이미 했고, 여기서
     * quote 하는 목적은 <b>대소문자 보존</b>이다 — unquoted 면 PostgreSQL 은 소문자로, Oracle 은 대문자로
     * 접어버려 카탈로그가 준 이름과 어긋난다.
     */
    static String qualify(DbSource conn, String schema, String table) {
        return DialectSyntax.qualify(conn, schema, table);
    }

    /** 식별자 한 조각을 방언 quote 로 감싼다. 목적은 {@link #qualify} 와 같다(대소문자 보존). */
    static String quoteIdentifier(DbSource conn, String identifier) {
        return DialectSyntax.quoteIdentifier(conn, identifier);
    }

    /**
     * streaming 결과를 미리보기 응답 형태로 모은다 — <b>행 상한이 이미 걸린 경로에서만</b> 쓴다
     * ({@link SqlExecutor.BoundedRead}). 상한 없는 경로에 넘기면 결과 전체가 힙에 쌓인다.
     *
     * <p>헤더를 카탈로그(information_schema)가 아니라 실제 결과에서 받는 이유: RLS 가 컬럼을 걷어낸
     * 경우(relation 셰이핑) 카탈로그 기준 헤더는 값과 한 칸씩 어긋난다. 헤더는 결과가 말하는 것이어야 한다.
     */
    static final class PreviewCollector implements SqlExecutor.RowBatchHandler {

        private List<TablePreviewDto.PreviewColumn> columns = List.of();
        private final List<Object[]> rows = new ArrayList<>();
        private final boolean keepDecimal;

        PreviewCollector() {
            this(false);
        }

        PreviewCollector(boolean keepDecimal) {
            this.keepDecimal = keepDecimal;
        }

        @Override
        public void onHeader(List<ColumnHeader> headers) {
            columns = headers.stream().map(PreviewCollector::toPreviewColumn).toList();
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] row : batch) {
                Object[] copy = new Object[row.length];
                for (int i = 0; i < row.length; i++) {
                    copy[i] = normalize(row[i], keepDecimal);
                }
                rows.add(copy);
            }
        }

        List<TablePreviewDto.PreviewColumn> columns() {
            return columns;
        }

        List<Object[]> rows() {
            return rows;
        }

        /**
         * 역매핑이 한 칸 이상 이름으로 덮은 컬럼을 {@code VARCHAR} 로 — 헤더는 칸보다 먼저 와서, 다 읽은 뒤에야 어느 컬럼이
         * 덮였는지 안다. 그대로 두면 이름이 찬 컬럼이 숫자로 선언되고 숫자처럼 그려진다.
         */
        void retypeLabeled(ReverseCodeMappingApplier.BatchMapper mapper) {
            if (mapper != null) {
                retype(mapper.mappedColumnIndices());
            }
        }

        void retype(Set<Integer> labeled) {
            if (labeled.isEmpty()) {
                return;
            }
            List<TablePreviewDto.PreviewColumn> out = new ArrayList<>(columns);
            for (int idx : labeled) {
                if (idx >= 0 && idx < out.size()) {
                    TablePreviewDto.PreviewColumn c = out.get(idx);
                    out.set(idx, new TablePreviewDto.PreviewColumn(c.name(), ColumnType.VARCHAR.name(), false,
                            c.comment(), c.nativeType(), c.nullable(), c.defaultValue()));
                }
            }
            columns = List.copyOf(out);
        }

        /**
         * 캐리어 헤더 → 화면 컬럼. 타입 라벨과 우측정렬 판정을 <b>서버가</b> 정한다 — 클라이언트가
         * 타입 이름을 부분 문자열로 재추측하면 {@code POINT} 가 {@code int} 에 걸려 숫자로 오분류된다
         * ({@link ColumnType} javadoc 의 금지 패턴).
         *
         * <p>vendor 타입명({@code getColumnTypeName})을 쓰지 않는 이유: 같은 컬럼이 방언마다 다른
         * 이름으로 나와(Oracle {@code NUMBER} ↔ PostgreSQL {@code numeric}) 화면이 그 차이를 다시
         * 흡수해야 한다. {@code DECIMAL} 만 precision/scale 을 붙여 vendor 이름보다 정보를 더 남긴다.
         */
        private static TablePreviewDto.PreviewColumn toPreviewColumn(ColumnHeader header) {
            ColumnType type = header.type();
            String label = type.name();
            // Oracle 미지정 NUMBER 는 precision=0, scale=-127 로 도착한다 — 괄호를 붙이면 거짓말이 된다.
            if (type == ColumnType.DECIMAL && header.precision() != null && header.precision() > 0) {
                label += (header.scale() != null && header.scale() >= 0)
                        ? "(" + header.precision() + "," + header.scale() + ")"
                        : "(" + header.precision() + ")";
            }
            return new TablePreviewDto.PreviewColumn(header.name(), label, type.isNumeric(),
                    null, null, null, null);
        }
    }


    /**
     * 결과 헤더에 카탈로그 메타데이터(코멘트 · vendor 타입 · NULL 허용 · 기본값)를 이름으로 붙인다.
     * 대소문자는 방언마다 접히므로 무시하고 맞춘다.
     *
     * <p>기준은 <b>결과 헤더</b>고 카탈로그가 아니다 — 카탈로그 목록을 그대로 내보내면 RLS 가 걷어낸
     * 컬럼까지 화면의 컬럼 목록에 뜬다(결과에 없는 이름은 여기서 그냥 버려진다).
     */
    private static List<TablePreviewDto.PreviewColumn> withCatalog(
            List<TablePreviewDto.PreviewColumn> columns, List<DbColumnMetadataDto> meta) {
        Map<String, DbColumnMetadataDto> byName = new HashMap<>();
        for (DbColumnMetadataDto c : meta) {
            if (c.getColumnName() != null) {
                byName.put(c.getColumnName().toLowerCase(Locale.ROOT), c);
            }
        }
        return columns.stream()
                .map(c -> {
                    DbColumnMetadataDto m = c.name() == null ? null
                            : byName.get(c.name().toLowerCase(Locale.ROOT));
                    if (m == null) return c;
                    return new TablePreviewDto.PreviewColumn(c.name(), c.dataType(), c.numeric(),
                            m.getComment(), nativeType(m), m.getIsNullable(),
                            Strings.blankToNull(m.getColumnDefault()));
                })
                .toList();
    }

    /**
     * 카탈로그 타입명에 길이/소수자리를 붙인다 ({@code varchar(255)} · {@code numeric(10,2)}).
     *
     * <p>소수 자리가 없으면 precision 을 붙이지 않는다: 정수·타임스탬프도 {@code numeric_precision} 이
     * 채워져 오는 방언이 있어(PostgreSQL {@code integer} = 32) 그대로 붙이면 {@code integer(32)} 처럼
     * 존재하지 않는 제약을 적게 된다.
     */
    private static String nativeType(DbColumnMetadataDto meta) {
        String type = Strings.blankToNull(meta.getDataType());
        if (type == null) return null;
        Integer length = meta.getCharacterMaxLength();
        if (length != null && length > 0) {
            return type + "(" + length + ")";
        }
        Integer precision = meta.getNumericPrecision();
        Integer scale = meta.getNumericScale();
        if (precision != null && precision > 0 && scale != null && scale > 0) {
            return type + "(" + precision + "," + scale + ")";
        }
        return type;
    }

    /**
     * JSON 으로 그대로 나갈 수 있는 형태로 값 정규화. 숫자/불리언만 원형을 유지하고 나머지는 문자열이다 —
     * 미리보기는 표시 전용이라 타입 충실도보다 직렬화가 깨지지 않는 쪽이 낫다.
     */
    private static Object normalize(Object value) {
        return normalize(value, false);
    }

    // keepDecimal: 계산하는 호출자는 BigDecimal 이 문자열이 되면 숫자로 읽지 못한다(오라클 NUMBER 는 전부 BigDecimal).
    private static Object normalize(Object value, boolean keepDecimal) {
        if (value == null) return null;
        if (value instanceof Number || value instanceof Boolean || value instanceof String) {
            return value instanceof BigDecimal bd && !keepDecimal ? bd.toPlainString() : value;
        }
        if (value instanceof byte[] bytes) {
            return "<binary " + bytes.length + " bytes>";
        }
        return String.valueOf(value);
    }

    /**
     * 지금 열람자에게 가려야 하는 컬럼의 사전 — 이 연결의 Universe main SL version 에서 읽는다. 운영자에게는
     * 모든 사람에게 가리는 컬럼(화면에서만 가리는 것 포함)만, 일반 사용자에게는 거기에 일반 사용자에게만 가리는 컬럼까지.
     *
     * <p><b>Semantic Layer 에 등록된 컬럼만 가린다.</b> 이 화면은 물리 테이블을 보므로 등록되지 않은 컬럼도
     * 나오는데, 그런 컬럼에는 가릴지 말지를 표시할 자리가 애초에 없다.
     *
     * <p>원본 예외면 null(가리지 않음)이다 — 이 길의 행은 방금 읽은 원본이고, 그 판정은 영속 기록이 되지 않는 관리 화면 묶음
     * 안에서만 난다(Gold SQL 실행 확인). 표 미리보기·SQL 편집기는 묶음을 세우지 않아 역할의 기본 판정이다.
     */
    SensitiveMasker.Catalog maskCatalog(DbSource conn, String userId) {
        return maskCatalog(conn, userId, false);
    }

    /** @param lifted Permit 로 여는 읽기 — 열람자 역할의 사전 대신 Hide from everyone 컬럼만의 사전이다 */
    private SensitiveMasker.Catalog maskCatalog(DbSource conn, String userId, boolean lifted) {
        try {
            MaskingView view = MaskingViewer.currentView();
            if (view == MaskingView.ORIGINAL) {
                return null;
            }
            return accessShapingService.shaperForConnection(conn, userId)
                    .map(shaper -> lifted ? shaper.sensitiveCatalog()
                            : view.operatorVerdict() ? shaper.operatorCatalog() : shaper.userCatalog())
                    .orElse(null);
        } catch (RuntimeException e) {
            // 사전을 못 구한 채로 행을 내보내지 않는다 — 가려야 할 컬럼을 모르는 채로 원본이 나간다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Masking 설정을 읽지 못해 데이터를 조회할 수 없습니다.", e);
        }
    }

    /** 테이블 하나를 그대로 읽는 경로 — 결과 컬럼이 곧 물리 컬럼이라 컬럼마다 자기 자신으로 되짚는다. */
    private SensitiveMasker.BatchMasker tableMasker(DbSource conn, String userId,
            List<DbColumnMetadataDto> columnMeta) {
        Map<String, String> identity = new LinkedHashMap<>();
        for (DbColumnMetadataDto column : columnMeta) {
            if (column.getColumnName() != null) {
                identity.put(column.getColumnName().toLowerCase(Locale.ROOT), column.getColumnName());
            }
        }
        // 문장은 필터·정렬을 붙이기 전의 것을 넘긴다 — 가려진 컬럼으로 정렬했다는 이유로 나머지 평문 컬럼까지
        // "되짚지 못한 파생식" 으로 몰려 통째로 가려지지 않게.
        return SensitiveMasker.newBatchMasker(maskCatalog(conn, userId), "SELECT *", identity);
    }

    /** 사용자가 쓴 문장 — 대화 경로와 같은 판정(라인리지·fail-closed)을 건다. */
    private SensitiveMasker.BatchMasker editorMasker(DbSource conn, String userId, Gated gated) {
        return editorMasker(conn, userId, gated, false);
    }

    private SensitiveMasker.BatchMasker editorMasker(DbSource conn, String userId, Gated gated, boolean lifted) {
        // 물리 표를 보여 주는 화면이라 되짚은 원천이 Semantic Layer 에 없는 컬럼은 가리지 않는다(DM-O9 행 2) — 미리보기와 같은 결과다.
        SemanticSqlGateway.Rewritten rewritten = gated.rewritten();
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(maskCatalog(conn, userId, lifted),
                rewritten.sql(), rewritten.maskingAliasTrace());
        return masker == null ? null : masker.sparingUnregistered(untracedAreStarColumns(conn, rewritten));
    }

    /** 문장이 이 읽기에서 가리는 컬럼을 짚었나 — 짚었으면 DB 오류 원문에 그 원본 값이 실릴 수 있다. */
    private boolean touchesMasked(DbSource conn, String userId, Gated gated, boolean lifted) {
        return SensitiveMasker.touchesSensitive(maskCatalog(conn, userId, lifted), gated.rewritten().sql(),
                gated.rewritten().maskingAliasTrace());
    }

    /**
     * 라인리지에 없는 헤더가 전부 실테이블 {@code *} 의 물리 컬럼인가. 실테이블의 {@code *} 는 컬럼 목록을 몰라 라인리지에서 빠진다
     * — 그 헤더를 파생식으로 보면 문장이 Masking 컬럼을 짚는 순간 나머지 컬럼이 통째로 가려진다.
     */
    private static boolean untracedAreStarColumns(DbSource conn, SemanticSqlGateway.Rewritten rewritten) {
        Expression root;
        try {
            root = SqlAst.parseOne(rewritten.sql(), Dialect.of(conn.resolveDialect()));
        } catch (RuntimeException e) {
            return false;
        }
        return SelectAliasTrace.leavesOutOnlyStarColumns(root, rewritten.maskingAliasTrace());
    }

    static SqlExecutor.RowBatchHandler masked(SqlExecutor.RowBatchHandler handler,
            SensitiveMasker.BatchMasker masker) {
        return masker == null ? handler : new MaskingHandler(handler, masker);
    }

    /** 행이 사람에게 가는 길목에 끼우는 Masking — 미리보기·편집기·내려받기가 같은 것을 쓴다. */
    private static final class MaskingHandler implements SqlExecutor.RowBatchHandler {

        private final SqlExecutor.RowBatchHandler delegate;
        private final SensitiveMasker.BatchMasker masker;
        private List<ColumnHeader> headers = List.of();

        MaskingHandler(SqlExecutor.RowBatchHandler delegate, SensitiveMasker.BatchMasker masker) {
            this.delegate = delegate;
            this.masker = masker;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) throws Exception {
            this.headers = columns;
            delegate.onHeader(masker.maskedHeader(columns));
        }

        @Override
        public void onBatch(List<Object[]> batch) throws Exception {
            List<Object[]> copies = masker.apply(headers, batch);
            delegate.onBatch(copies != null ? copies : batch);
        }
    }

    /** 편집기 관문을 지난 결과 — 표시용 내역(앞 셋)과 실행문(넷 전부). */
    private record Gated(SemanticSqlGateway.Rewritten rewritten,
            SemanticSqlGateway.Executable executable) {
    }

    /**
     * 사용자가 편집기에 적은 문장의 관문 — 후처리 넷을 {@link SemanticSqlGateway} 하나에 맡긴다.
     * 편집기에는 대화가 만든 문장이 그대로 붙여 넣어지고, 그 문장은 Semantic Layer 어휘로 쓰여 있다.
     *
     * <p><b>거부는 값이 아니라 예외다</b> — 에이전트처럼 자기교정할 상대가 없어 그대로 에러가 맞다.
     * 거부 사유가 둘로 갈리는 것도 여기서 나타난다: 소스가 다르거나 문장이 읽기 전용이 아니면
     * 잘못된 입력이고, Access Rule 에 걸린 것은 권한 문제다.
     *
     * <p>못 푼 <b>이름</b> 때문에 거부하지는 않는다 — 그건 그냥 원문이고, 실재하지 않으면 DB 가
     * 답한다(그 사유가 사용자에게 훨씬 구체적이다).
     */
    private Gated editorGate(DbSource conn, String userId, String sql, Long versionId) {
        // 편집기는 화면이 고른 소스 하나에 매여 있다 — 문장 안에서 다른 연결로 건너뛸 수 없다. 데이터베이스 전체를 읽는 화면이라
        // semantic schema 밖 판정은 받지 않는다.
        return gate(conn, userId, normalizeSql(sql), versionId, "db-browse:" + conn.getId(), false, true);
    }

    /**
     * @param versionId     null 이면 관문이 연결의 Universe main 으로 푼다 — 역매핑이 따로 있는 표면은 {@link #resolvedVersionId}
     *                      로 한 번 푼 값을 넘긴다
     * @param followsSource 문장이 짚은 semantic table 의 DB Source 로 옮겨 갈 수 있는가 — false 면 {@code conn} 밖을 짚은 문장은
     *                      거부된다. true 인 호출자는 {@code rewritten().connection()} 에서 실행해야 한다
     */
    private Gated gate(DbSource conn, String userId, String sql, Long versionId, String logCtx,
                       boolean followsSource) {
        return gate(conn, userId, sql, versionId, logCtx, followsSource, false);
    }

    private Gated gate(DbSource conn, String userId, String sql, Long versionId, String logCtx,
                       boolean followsSource, boolean browsesDatabase) {
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(sql)
                .userId(userId)
                .versionId(versionId)
                .attributes(RequestAttributeContext.current())
                .connection(conn)
                .option(SqlExecutionOption.EXECUTE)
                .logCtx(logCtx)
                .followsSource(followsSource)
                .browsesDatabase(browsesDatabase)
                .build();
        SemanticSqlGateway.Rewritten rewritten = requireRouted(semanticSqlGateway.rewrite(request));
        SemanticSqlGateway.Executable executable = semanticSqlGateway.toExecutable(rewritten, request);
        if (executable.compileError() != null) {
            // 판정받은 것은 바뀐 문장이다 — 쓴 그대로 돌았으면 실을 것이 없다.
            if (rewritten.sql() != null && !rewritten.sql().equals(sql)) {
                throw new ConvertedSqlRejectedException(ExceptionMessage.INVALID_INPUT, executable.compileError(),
                        null, rewritten.sql());
            }
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, executable.compileError());
        }
        if (executable.semanticSchemaRefusal() != null) {
            throw new OutsideSemanticSchemaException(executable.semanticSchemaRefusal());
        }
        if (executable.accessRejected()) {
            throw new AccessRefusalException(AccessDenialGrade.of(executable),
                    reasonOr(executable.accessRejectReason(),
                            "Access Rule 때문에 이 데이터를 조회할 수 없습니다."));
        }
        return new Gated(rewritten, executable);
    }

    private static SemanticSqlGateway.Rewritten requireRouted(SemanticSqlGateway.Rewritten rewritten) {
        if (rewritten.rejected()) {
            if (rewritten.route() != null && rewritten.route().rejected()) {
                throw new CrossSourceRejectedException(rewritten.rejectReason());
            }
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, rewritten.rejectReason());
        }
        return rewritten;
    }

    /** 관문을 지난 본문과 그 위에 얹을 필터·정렬, 그리고 그 둘로 짠 실행문. */
    private record Assembled(PhysicalSqlGateway.Shaped shaped, Decorated decorated, ExecutableSql sql) {
    }

    /**
     * 미리보기·내려받기의 문장. 보통은 {@code SELECT *} 를 관문에 태운 뒤 필터·정렬을 바깥 SELECT 로 감싼다. FROM 에 질의를 둘
     * 수 없는 방언(SOQL)은 감싸지 못하고 {@code *} 도 없어, field 를 이름으로 늘어놓고 필터·정렬을 그 SELECT 에 바로 쓴 뒤
     * 관문에 태운다 — 행 권한도 같은 WHERE 에 이어진다. 행 상한은 읽는 쪽이 건다.
     */
    private Assembled assemble(DbSource conn, String userId, String tableName, String schema,
                               List<DbColumnMetadataDto> columnMeta, List<TablePreviewRequest.ColumnFilter> filters,
                               TablePreviewRequest.SortSpec sort, RowCap cap) {
        if (flat(conn)) {
            // 행 상한 조각은 위임(PROXY)일 때만 찬다 — 그 방언에서는 끝에 덧붙는 LIMIT·OFFSET 이다.
            PhysicalSqlGateway.Shaped shaped = assembledGate(conn, userId,
                    flatSelect(conn, tableName, columnMeta, filters, sort) + cap.suffix());
            return new Assembled(shaped, new Decorated("", "", List.of()), shaped.sql());
        }
        PhysicalSqlGateway.Shaped shaped = assembledGate(conn, userId, tableName, schema);
        Decorated decorated = decorate(conn, filters, sort, columnMeta, cap);
        return new Assembled(shaped, decorated, decorated.wrap(shaped.sql()));
    }

    private static boolean flat(DbSource conn) {
        return !Dialect.of(conn.resolveDialect()).derivedTables();
    }

    // Salesforce 는 base64 field 를 여러 행 질의에서 읽지 않는다 — 넣으면 문장째 거절된다.
    private static final Set<String> UNLISTABLE_TYPES = Set.of("base64");

    /**
     * SOQL 미리보기 문장 — 값은 field 타입대로 적는다. SOQL 에는 CAST 가 없어 문자열이 아닌 field 를 문자열과 견주면 거절된다.
     * 그 타입으로 적을 수 없는 값은 받지 않는다(조건을 빼면 필터가 조용히 풀린다).
     */
    static String flatSelect(DbSource conn, String tableName, List<DbColumnMetadataDto> columnMeta,
                             List<TablePreviewRequest.ColumnFilter> filters, TablePreviewRequest.SortSpec sort) {
        List<String> fields = columnMeta.stream()
                .filter(c -> c.getColumnName() != null && !UNLISTABLE_TYPES.contains(lower(c.getDataType())))
                .map(DbColumnMetadataDto::getColumnName)
                .toList();
        if (fields.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "읽을 수 있는 field 가 없습니다: " + tableName);
        }
        List<String> conditions = new ArrayList<>();
        if (filters != null) {
            for (TablePreviewRequest.ColumnFilter filter : filters) {
                if (filter == null) continue;
                String column = requireKnownColumn(conn, filter.column(), columnMeta);
                DbColumnMetadataDto meta = columnMeta.stream()
                        .filter(c -> column.equals(c.getColumnName())).findFirst().orElseThrow();
                List<String> values = filter.values() == null ? List.of()
                        : filter.values().stream().filter(Objects::nonNull).toList();
                if (values.isEmpty() && !filter.includeNull()) continue;
                List<String> alternatives = new ArrayList<>(2);
                if (!values.isEmpty()) {
                    alternatives.add(column + " IN (" + values.stream().map(value -> soqlValue(conn, meta, value))
                            .collect(Collectors.joining(", ")) + ")");
                }
                if (filter.includeNull()) {
                    alternatives.add(column + " = null");
                }
                conditions.add("(" + String.join(" OR ", alternatives) + ")");
            }
        }
        String orderBy = "";
        if (sort != null && sort.column() != null && !sort.column().isBlank()) {
            orderBy = " ORDER BY " + requireKnownColumn(conn, sort.column(), columnMeta)
                    + ("desc".equalsIgnoreCase(sort.direction()) ? " DESC" : " ASC");
        }
        return "SELECT " + String.join(", ", fields) + " FROM " + tableName
                + (conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions)) + orderBy;
    }

    private static final Pattern SOQL_NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern SOQL_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private static String soqlValue(DbSource conn, DbColumnMetadataDto meta, String value) {
        String text = value.strip();
        String literal = switch (meta.getMappedType() == null ? "varchar" : meta.getMappedType()) {
            case "integer", "number" -> SOQL_NUMBER.matcher(text).matches() ? text : null;
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)
                    ? text.toLowerCase(Locale.ROOT) : null;
            case "date" -> SOQL_DATE.matcher(text).matches() ? text : null;
            // 목록의 값은 순간값을 그린 글이다 — SOQL 의 datetime 은 초까지 쓴 UTC 다.
            case "datetime" -> soqlDateTime(text);
            default -> stringLiteral(conn, value);
        };
        if (literal == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "필터 값 '" + value + "' 을 " + meta.getColumnName() + " field 의 값으로 적을 수 없습니다.");
        }
        return literal;
    }

    private static String soqlDateTime(String text) {
        try {
            return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'"));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    /**
     * 서버가 표 이름으로 조립한 {@code SELECT *} 의 관문 — Semantic Layer 어휘가 아니라 물리 문장이라
     * 이름·값 해소를 거치지 않는다. 행은 사람에게 가므로 권한 셰이핑은 그대로 걸린다.
     */
    private PhysicalSqlGateway.Shaped assembledGate(DbSource conn, String userId,
            String tableName, String schema) {
        return assembledGate(conn, userId, "SELECT * FROM " + qualify(conn, schema, tableName));
    }

    private PhysicalSqlGateway.Shaped assembledGate(DbSource conn, String userId, String statement) {
        PhysicalSqlGateway.Shaped shaped = physicalSqlGateway.shaped(statement, conn, userId,
                SqlExecutionOption.EXECUTE, "db-browse:" + conn.getId(), null);
        if (shaped.rejected()) {
            String reason = reasonOr(shaped.rejectReason(), "Access Rule 때문에 이 데이터를 조회할 수 없습니다.");
            if (shaped.accessRefusal() != null) {
                throw new AccessRefusalException(shaped.accessRefusal(), reason);
            }
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, reason);
        }
        return shaped;
    }

    /** 화면이 "내가 쓴 것과 다른 것이 돌았다" 를 설명할 재료. 치환이 없으면 빈 목록이다. */
    static List<SqlQueryResultDto.ResolvedName> toResolvedNames(
            SemanticSqlGateway.Rewritten resolved) {
        return resolved.names().stream()
                .map(r -> new SqlQueryResultDto.ResolvedName(r.kind(), r.from(), r.to()))
                .toList();
    }

    private static String reasonOr(String reason, String fallback) {
        return (reason != null && !reason.isBlank()) ? reason : fallback;
    }
}
