package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.DuckDbHeaders;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.util.TemporalDisplay;

import lombok.Builder;
import lombok.extern.slf4j.Slf4j;

import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import org.duckdb.DuckDBDriver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.Collections;

/**
 * federation 의 임베디드 조인 substrate — quvi-JVM 안에 거주하는 DuckDB.
 *
 * <p>workflowId 를 키로 **per-workflow in-memory DuckDB Connection** 을 보유한다(빈 path
 * {@code jdbc:duckdb:} 는 connect() 호출마다 독립 in-memory DB 를 만든다). 한 Workflow 의 모든
 * slice 가 같은 Connection 에 적재돼 그 안에서 조인되고, Connection 을 닫으면 in-memory temp 가
 * 통째로 사라진다 → **Query Scope 종료 시 temp 삭제** 를 Connection 수명으로 충족.
 *
 * <p>적재는 컬럼별 DuckDB 타입으로 {@code CREATE TABLE} 후 {@code CAST(? AS <type>)} 파라미터 batch
 * INSERT 로 한다 — 문자열 concat mega-INSERT 금지. 적재 타입은 {@link TypeConformanceMapper}
 * 가 result-set metadata 1차 타입원에서 산출한 것이며, 소스 타입의 무손실 복제가 아니라 의도적으로
 * 손실적인 사영이다(nested 는 VARCHAR 로 접히고 precision 38 초과 DECIMAL 은 38 자리로 줄어든다) —
 * 적재한 값이 소스로 그대로 왕복한다고 가정하지 말 것.
 *
 * <p>cross-access 는 read-only — quvi-data 가 federation temp 의 유일한 writer 다.
 * agent 가 쓴 조인 SQL(DuckDB dialect)은 {@link #queryStreaming}(대량 경로) 또는 {@link #query} 로
 * 실행하며, 타입 mismatch 등은 DuckDB 가 검증해 에러를 그대로 반환하고 agent 가 다음 시도에서 교정한다.
 *
 * <p><b>이 연결에서 도는 문장의 저자가 agent 라는 것이 두 invariant 를 건다</b> — (1) 연결은
 * external access 를 열지 않고({@link #denyExternalAccess}) 설정을 잠근다({@link #lockConfiguration}), (2) 결과는
 * batch 로 흘려보내고 힙에 통째로 담지 않는다. 둘 다 "조립 문장은 SL 전개도 셰이핑도 안 지나
 * substrate 로 직행한다" 는 같은 사실에서 나온다.
 */
@Slf4j
@Component
public class FederationSubstrate {

    /** DuckDB 가 temp_directory 에 만드는 파일의 접두(1.0.0: {@code duckdb_temp_storage-0.tmp}). */
    private static final String SPILL_FILE_PREFIX = "duckdb_temp_";

    /** 조립 결과를 sink 로 흘릴 때의 batch 행 수 — 추출 streaming 과 같은 단위. */
    private static final int QUERY_STREAM_BATCH = 1000;

    // DuckDB 드라이버를 직접 보유해 connect 한다 — DriverManager 전역 레지스트리를 거치지 않는다
    // (사용자 DB(DbSource)만 JdbcTemplateResolver 경유; substrate 는 임베디드 엔진이라 별개).
    private final DuckDBDriver duckDbDriver = new DuckDBDriver();

    private final ConcurrentMap<String, Connection> connections = new ConcurrentHashMap<>();

    /**
     * workflowId → 이 Query Scope 에 적재된 이름들(적재 순서 보존).
     *
     * <p>information_schema 조회로 대신하지 않는 이유는 <b>대소문자</b>다 — 적재명은 semantic table
     * 이름에서 유도돼 한글·대문자가 섞이고, agent 가 조립 SQL 에 쓰는 표기가 그것과 어긋날 수
     * 있다. 라우팅 판정이 표기 차이로 뒤집히면 조립 문장이 원격 source 로 가서 "테이블 없음" 으로
     * 죽는다. 여기 원본 표기를 들고 대조만 소문자로 한다.
     */
    private final ConcurrentMap<String, Set<String>> loadedNames = new ConcurrentHashMap<>();

    /**
     * 적재 컬럼 계보. 여기 들고 있는 이유는 <b>수명이 적재된 temp 와 같아야</b> 하기 때문이다 —
     * evict 지점이 하나뿐이라 두 자료가 어긋날 자리가 없다.
     */
    private final LoadLineageRegistry loadLineage;

    /**
     * substrate 설정. 빌더에서 비운 항목은 0·null 이고 그 뜻은 application 기본값이 아니라 "상한 없음·드라이버
     * 기본값·spill 끔" 이다 — 운영 기본값은 Spring 이 쓰는 생성자의 {@code @Value} 한 곳에만 산다.
     */
    @Builder
    public record Settings(String duckDbMemoryLimit, String duckDbTempDirectory, String duckDbMaxTempDirectorySize,
                           int duckDbThreads, int maxConcurrentScopes, int queryTimeoutSeconds, int sliceMaxRows) {
    }

    /** 설정을 하나도 걸지 않은 substrate — {@link Settings} 의 빈 빌더와 같다. */
    public FederationSubstrate(LoadLineageRegistry loadLineage) {
        this(loadLineage, Settings.builder().build());
    }

    @Autowired
    public FederationSubstrate(LoadLineageRegistry loadLineage,
                               @Value("${app.federation.duckdb.memory-limit:1500MB}") String duckDbMemoryLimit,
                               @Value("${app.federation.duckdb.temp-directory:}") String duckDbTempDirectory,
                               @Value("${app.federation.duckdb.max-temp-directory-size:5GB}") String duckDbMaxTempDirectorySize,
                               @Value("${app.federation.duckdb.threads:0}") int duckDbThreads,
                               @Value("${app.federation.max-concurrent-scopes:0}") int maxConcurrentScopes,
                               @Value("${app.federation.query-timeout-seconds:600}") int queryTimeoutSeconds,
                               @Value("${app.federation.slice.max-rows:100000}") int sliceMaxRows) {
        this(loadLineage, new Settings(duckDbMemoryLimit, duckDbTempDirectory, duckDbMaxTempDirectorySize,
                duckDbThreads, maxConcurrentScopes, queryTimeoutSeconds, sliceMaxRows));
    }

    public FederationSubstrate(LoadLineageRegistry loadLineage, Settings settings) {
        this.loadLineage = loadLineage;
        this.duckDbMemoryLimit = settings.duckDbMemoryLimit();
        this.duckDbTempDirectory = settings.duckDbTempDirectory();
        this.duckDbMaxTempDirectorySize = settings.duckDbMaxTempDirectorySize();
        this.duckDbThreads = settings.duckDbThreads();
        this.maxConcurrentScopes = settings.maxConcurrentScopes();
        this.queryTimeoutSeconds = settings.queryTimeoutSeconds();
        this.sliceMaxRows = settings.sliceMaxRows();
        this.scopePermits = maxConcurrentScopes > 0 ? new Semaphore(maxConcurrentScopes, true) : null;
    }

    public LoadLineageRegistry lineage() {
        return loadLineage;
    }

    // ── out-of-core(disk spill) 설정 ───────────────────────────
    // 거부 경계를 임의 행 수가 아니라 *DuckDB 의 실측 capacity* 로 민다 — substrate 가 RAM 한도를
    // 넘는 조인 데이터를 디스크로 spill 하게 해, 보수적 행수에서 미리 거부하지 않고 DuckDB 가 버틸
    // 수 있는 데까지 처리한다(아키텍트 의향: "DuckDB 한계까지 처리, 그 너머만 거부"). DuckDB 내장
    // 기능이라 air-gap·JAR 반입 제약과 무관. 빈 값이면 해당 PRAGMA 를 건너뛴다(드라이버 기본값 사용) —
    // temp-directory 만 예외로, 빈 값이면 spill 을 끈다(applySpillPragmas).
    private final String duckDbMemoryLimit;

    private final String duckDbTempDirectory;

    private final String duckDbMaxTempDirectorySize;

    private final int duckDbThreads;

    // 동시 Query Scope 상한. memory_limit 은 *인스턴스당*이라 실제 peak 은 (동시 scope 수) ×
    // per-instance 이고, 그 곱을 막는 유일한 장치가 이것이다. 0 이하면 무제한(종전 동작).
    // ⚠️ 기본이 0 인 것은 안전해서가 아니라 **현 slice.max-rows 에서 곱이 도달 불가**이기 때문이다 —
    // slice 한도를 올리는 배포는 이 값을 함께 세운다(산정 budget/per-instance: /deploy-tuning skill).
    private final int maxConcurrentScopes;

    // 조립 문장 한 건의 실행 시간 상한(초). memory_limit·max_temp_directory_size 는 공간만 묶어, 그 안에서
    // 오래 도는 문장(CROSS JOIN 등)은 스레드와 scope permit 을 끝없이 문다. 0 이하면 상한 없음.
    private final int queryTimeoutSeconds;

    private final ScheduledThreadPoolExecutor queryWatchdog = newQueryWatchdog();

    /**
     * scope permit. permit 하나가 살아있는 substrate Connection 하나에 대응하며 — 발급은 Connection
     * 생성, 반납은 {@link #close} 의 map 제거와 짝이다. 무제한 설정이면 null 이고 전 경로가 no-op 이 된다.
     *
     * <p>대기하지 않고 즉시 거절한다: scope 는 agent 의 tool call 여러 번에 걸쳐 살아 있어 수 분을
     * 갈 수 있으므로, 기다리는 쪽은 거의 확실히 타임아웃한다 — 기다리게 하는 것은 거절을 늦출 뿐이다.
     */
    private final Semaphore scopePermits;

    /**
     * 기동 시 설정 기록 + 이전 기동의 spill 잔해 회수. 직접 {@code new} 로 만들면 돌지 않는다 — permit 은
     * 생성자가 이미 준비하므로 동시 Query Scope 상한은 이것 없이도 걸린다.
     */
    @PostConstruct
    void init() {
        if (scopePermits != null) {
            log.info("[federation] 동시 Query Scope 상한 - {}", maxConcurrentScopes);
        }
        // 설정값은 정적이라 기동 때 한 번만 남긴다 — Query Scope 마다 여는 연결은 실패(WARN)만 남긴다(trySet).
        log.info("[federation] DuckDB substrate PRAGMA 설정 - temp_directory={}, max_temp_directory_size={}, "
                        + "memory_limit={}, threads={}",
                duckDbTempDirectory == null || duckDbTempDirectory.isBlank() ? "(spill 끔)" : duckDbTempDirectory,
                orDriverDefault(duckDbMaxTempDirectorySize), orDriverDefault(duckDbMemoryLimit),
                duckDbThreads > 0 ? String.valueOf(duckDbThreads) : "(드라이버 기본값)");
        sweepOrphanSpill();
    }

    // slice bounded-refuse 한도. 상수 → 설정값으로 승격 — 거부 경계를 운영 환경의 실측
    // capacity 에 맞춰 조정 가능하게 한다. 0 이하면 무제한(거부 없음).
    private final int sliceMaxRows;

    /** federation slice bounded-refuse 한도. ExecuteSqlHandler 가 fetch 경로에 내려보낸다. */
    public int getSliceMaxRows() {
        return sliceMaxRows;
    }

    /**
     * slice 를 substrate 의 temp 테이블로 적재(materialize). 같은 workflowId 의 Connection 을
     * 재사용하며 없으면 새 in-memory DuckDB Connection 을 연다. 같은 이름의 테이블이 이미 있으면 교체한다.
     *
     * @param workflowId Query Scope 식별자 (federation temp 수명 경계)
     * @param tableName  적재 테이블명 (source qualification 으로 충돌 해소된 이름)
     * @param slice      적재할 결과 캐리어(컬럼 소스 타입 헤더 + positional row-array)
     */
    public void materialize(String workflowId, String tableName, SqlResult slice) {
        if (slice == null || slice.columns() == null || slice.columns().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "적재할 컬럼이 없습니다: " + tableName);
        }
        // buffered 생산자(probe·prequery·BigQuery·첨부) — slice 가 이미 힙에 있으니 한 batch 로 sink 에
        // 흘려보낸다. JDBC main-source 의 bounded-heap streaming 적재는 openSliceSink 직접 사용.
        try (FederationSliceSink sink = openSliceSink(workflowId, tableName)) {
            sink.open(slice.columns());
            sink.accept(slice.rows());
            log.info("[federation] materialize - workflowId={}, table={}, rows={}, cols={}",
                    workflowId, tableName, slice.rowCount(), slice.columns().size());
        } catch (SQLException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "federation 적재 실패 (" + tableName + "): " + e.getMessage(), e);
        }
    }

    /**
     * slice 를 substrate 로 streaming 적재하는 {@link FederationSliceSink} 를 연다.
     * 같은 workflowId 의 Connection 을 재사용하며 없으면 새 in-memory DuckDB Connection 을 연다
     * (spill PRAGMA 적용 포함).
     * sink 는 {@link FederationSliceSink#open}에서 적재 테이블을 만들고(같은 이름이 있으면 교체)
     * {@link FederationSliceSink#accept}마다 batch 하나를 싣는다 — 행을 힙에 통째로 모으지 않는다.
     *
     * @param workflowId Query Scope 식별자 (federation temp 수명 경계)
     * @param tableName  적재 테이블명 (source qualification 으로 충돌 해소된 이름)
     */
    public FederationSliceSink openSliceSink(String workflowId, String tableName) {
        if (workflowId == null || workflowId.isBlank()) {
            throw new IllegalArgumentException("workflowId is required for federation materialize");
        }
        Connection con = connections.get(workflowId);
        if (con == null) {
            // computeIfAbsent 안에서 열지 않는다 — permit 획득이 그 안에 들어가면 map bin 을 잡은 채
            // 대기/거절하게 된다.
            con = openScope(workflowId);
        }
        loadedNames.computeIfAbsent(workflowId, k -> Collections.synchronizedSet(
                new LinkedHashSet<>())).add(tableName);
        return new DuckDbSliceSink(con, tableName);
    }

    /**
     * 적재된 temp 들에 대한 조인 SQL(DuckDB dialect) 실행. 결과는 {@link SqlResult} 캐리어
     * ({@code SqlExecutor}와 동일 형식) — 헤더는 DuckDB {@code ResultSetMetaData} 에서 채운다.
     * DuckDB 가 SQL 을 자체 검증하므로 문법/타입 에러는 {@link SQLException} 으로 그대로 전파된다.
     */
    public SqlResult query(String workflowId, String sql) {
        AtomicReference<List<ColumnHeader>> header = new AtomicReference<>(List.of());
        List<Object[]> rows = new ArrayList<>();
        queryStreaming(workflowId, sql, new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
                header.set(columns);
            }

            @Override
            public void onBatch(List<Object[]> batch) {
                rows.addAll(batch);
            }
        });
        return new SqlResult(header.get(), rows);
    }

    /**
     * 조립 문장을 <b>streaming</b> 으로 실행 — 결과를 batch 단위로 {@code handler} 에 흘리고 힙에
     * 통째로 담지 않는다. 반환값은 정확한 전체 행 수.
     *
     * <p>substrate 가 out-of-core 로 돌아도 결과를 힙으로 꺼내는 지점이 버퍼링이면 거기서 상한이
     * 다시 생긴다 — 추출 갈래가 durable store 로 흘리는 것과 같은 이유로 조립도 흘린다.
     *
     * @return 실행된 전체 행 수 (handler 가 받은 행의 합)
     */
    public long queryStreaming(String workflowId, String sql, SqlExecutor.RowBatchHandler handler) {
        Connection con = connections.get(workflowId);
        if (con == null) {
            // 오케스트레이션은 항상 materialize 후 query 한다 — 여기 도달은 내부 순서 버그.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "federation substrate 에 적재된 테이블이 없습니다 (workflowId=" + workflowId + ").");
        }
        AtomicBoolean timedOut = new AtomicBoolean(false);
        // 소비 루프까지 덮도록 executeQuery 앞에서 arm 한다 — 자원은 역순으로 닫혀 disarm 은 루프가 끝난 뒤다.
        try (Statement stmt = con.createStatement();
             AutoCloseable watch = armQueryTimeout(stmt, timedOut);
             ResultSet rs = stmt.executeQuery(sql)) {
            List<ColumnHeader> columns = headersOf(rs.getMetaData());
            handler.onHeader(columns);
            int columnCount = columns.size();
            long total = 0;
            List<Object[]> chunk = new ArrayList<>(QUERY_STREAM_BATCH);
            while (rs.next()) {
                Object[] row = new Object[columnCount];
                for (int i = 1; i <= columnCount; i++) {
                    row[i - 1] = rs.getObject(i);
                }
                chunk.add(row);
                total++;
                if (chunk.size() >= QUERY_STREAM_BATCH) {
                    handler.onBatch(chunk);
                    chunk = new ArrayList<>(QUERY_STREAM_BATCH);
                }
            }
            if (!chunk.isEmpty()) {
                handler.onBatch(chunk);
            }
            return total;
        } catch (SQLException e) {
            if (timedOut.get()) {
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                        "조립 문장이 실행 시간 상한(" + queryTimeoutSeconds + "초)을 넘어 중지했습니다 — "
                                + "조인 조건을 걸거나 집계해 다루는 행을 줄여 다시 쓰세요.", e);
            }
            // DuckDB 검증 에러 — agent self-correction 의 입력. 메시지 보존해 전파.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "DuckDB join 실행 실패: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // handler 의 store 쓰기 실패 — 조립 자체는 성립했으므로 SQL 에러와 구분해 말한다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "조립 결과 전달 실패: " + e.getMessage(), e);
        }
    }

    /** 반환 핸들을 닫으면 disarm — 닫지 않으면 끝난 문장 뒤에 cancel 이 날아간다. */
    private AutoCloseable armQueryTimeout(Statement stmt, AtomicBoolean timedOut) {
        if (queryTimeoutSeconds <= 0) {
            return () -> { };
        }
        // setQueryTimeout 은 쓰지 않는다 — duckdb_jdbc 는 받아서 log 만 남기고 아무것도 묶지 않는다.
        // cancel() 은 이 연결의 네이티브 interrupt 라 DB 왕복이 없어 watchdog 스레드에서 바로 불러도 매달리지 않고,
        // 연결은 다음 문장에 그대로 쓸 수 있다.
        ScheduledFuture<?> future = queryWatchdog.schedule(() -> {
            timedOut.set(true);
            log.warn("[federation] 조립 문장 실행 시간 상한({}s) 초과 — statement 를 취소합니다", queryTimeoutSeconds);
            try {
                stmt.cancel();
            } catch (SQLException | RuntimeException e) {
                log.warn("[federation] 조립 문장 취소 실패(이미 종료됐을 수 있음): {}", e.toString());
            }
        }, queryTimeoutSeconds, TimeUnit.SECONDS);
        return () -> future.cancel(false);
    }

    private static ScheduledThreadPoolExecutor newQueryWatchdog() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "federation-query-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        // 정상 종료한 문장의 감시 작업을 큐에서 즉시 걷는다 — 없으면 상한 시간만큼 큐에 남아 쌓인다.
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /**
     * 실패한 적재를 걷는다 — 이름 등록과 표를 함께 지운다.
     *
     * <p>없으면 <b>절단이 조용해진다</b>: streaming 적재는 한도+1행에서 끊는데 그 시점엔 이미 한도만큼
     * 들어가 있고, 이름은 {@link #openSliceSink} 가 등록한 뒤다. 거부 응답은 "적재 안 됨"이라고
     * 말하는데 실제로는 잘린 표가 남아, 다음 조립 문장이 그것을 짚으면 잘린 데이터로 답이 나온다 —
     * 정직한 거부의 반대편이다.
     */
    public void dropLoad(String workflowId, String tableName) {
        if (workflowId == null || tableName == null) {
            return;
        }
        Set<String> names = loadedNames.get(workflowId);
        if (names != null) {
            synchronized (names) {
                names.remove(tableName);
            }
        }
        loadLineage.forget(workflowId, tableName);
        Connection con = connections.get(workflowId);
        if (con == null) {
            return;
        }
        try (Statement stmt = con.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS " + quoteIdent(tableName));
        } catch (SQLException e) {
            log.warn("[federation] 실패한 적재 정리 실패 (workflowId={}, table={}): {}",
                    workflowId, tableName, e.getMessage());
        }
    }

    /**
     * 이 Query Scope 에 적재된 이름들 — 조립 문장 판정(참조가 전부 적재명인가)과 적재명 순번 부여의
     * 입력. 적재된 것이 없으면 빈 집합이고, 그때 판정 자체를 건너뛴다.
     */
    public Set<String> loadedNames(String workflowId) {
        Set<String> names = workflowId == null ? null : loadedNames.get(workflowId);
        if (names == null) {
            return Set.of();
        }
        synchronized (names) {
            return new LinkedHashSet<>(names);
        }
    }

    /**
     * Query Scope 종료 — Workflow 의 substrate Connection 을 닫아 federation temp 를 통째로 evict 한다.
     * Workflow 완료/실패 양쪽에서 호출되어야 한다(finally).
     */
    public void close(String workflowId) {
        loadLineage.clear(workflowId);
        loadedNames.remove(workflowId);
        Connection con = connections.remove(workflowId);
        if (con == null) {
            return;
        }
        // permit 반납은 map 제거와 짝이다 — 제거에 성공한 호출자만 반납해야 이중 반납이 없다.
        releaseScopePermit();
        try {
            con.close();
            log.debug("[federation] Query Scope 종료 — substrate close, workflowId={}", workflowId);
        } catch (SQLException e) {
            log.warn("[federation] substrate close 실패 (workflowId={}): {}", workflowId, e.getMessage());
        }
    }

    private static void closeQuietly(String workflowId, Connection con) {
        try {
            con.close();
        } catch (SQLException e) {
            log.warn("[federation] substrate close 실패 (workflowId={}): {}", workflowId, e.getMessage());
        }
    }

    /**
     * 이 Workflow 의 Query Scope 를 연다 — permit 발급 + Connection 생성 + 등록.
     *
     * @throws FederationScopeLimitException 동시 scope 가 상한에 도달했을 때
     */
    private Connection openScope(String workflowId) {
        acquireScopePermit();
        Connection created;
        try {
            created = openConnection();
        } catch (RuntimeException | Error e) {
            releaseScopePermit();
            throw e;
        }
        Connection prev = connections.putIfAbsent(workflowId, created);
        if (prev == null) {
            return created;
        }
        // 같은 Workflow 가 동시에 두 번 열렸다 — 진 쪽을 닫고 permit 을 돌려준다(permit 은 map 의
        // 살아있는 항목 하나당 하나여야 한다).
        closeQuietly(workflowId, created);
        releaseScopePermit();
        return prev;
    }

    private void acquireScopePermit() {
        Semaphore permits = scopePermits;
        if (permits == null) {
            return;
        }
        if (!permits.tryAcquire()) {
            throw new FederationScopeLimitException(maxConcurrentScopes);
        }
    }

    private void releaseScopePermit() {
        Semaphore permits = scopePermits;
        if (permits != null) {
            permits.release();
        }
    }

    private Connection openConnection() {
        try {
            // 빈 path = connect() 호출마다 독립 in-memory DuckDB (Query Scope 격리). 드라이버 직접 connect.
            Connection con = duckDbDriver.connect("jdbc:duckdb:", new Properties());
            if (con == null) {
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                        "DuckDB substrate 연결 생성 실패: 드라이버가 null 반환");
            }
            try {
                applySpillPragmas(con);
                installFunctions(con);
                denyExternalAccess(con);
                lockConfiguration(con);
            } catch (RuntimeException | Error e) {
                // 설정이 안 끝난 연결은 아무도 쥐지 않는다 — 안 닫으면 memory_limit 까지 쥘 수 있는 네이티브 in-memory 인스턴스가 GC 에 맡겨진다.
                closeQuietly(null, con);
                throw e;
            }
            return con;
        } catch (SQLException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "DuckDB substrate 연결 생성 실패: " + e.getMessage(), e);
        }
    }

    /**
     * out-of-core 설정 PRAGMA 적용 — RAM 한도(memory_limit)를 넘는 조인 데이터를 디스크
     * (temp_directory)로 spill 하게 한다. 각 SET 은 독립적으로 best-effort:
     * 미지원/옛 version DuckDB 에서 한 PRAGMA 가 실패해도 federation 자체를 깨지 않고 경고 후 진행한다.
     * 빈 설정값은 건너뛴다 — temp_directory 만 빈 값이면 spill 을 끈다.
     */
    private void applySpillPragmas(Connection con) {
        // temp_directory 를 먼저 — memory_limit 이 spill 을 유발해도 spill 경로가 준비돼 있어야 한다.
        // committed default 경로(/app/federation-spill)가 볼륨에 없을 수 있으므로 best-effort 로 만든다 —
        // 디렉토리가 없으면 DuckDB 가 spill 시점에 에러를 낸다(SET 자체는 통과). 실패해도(권한·read-only
        // rootfs 등) federation 은 진행하고 경고만 남긴다 — 운영자가 쓰기가능 경로로 override 하면 된다.
        if (duckDbTempDirectory == null || duckDbTempDirectory.isBlank()) {
            disableSpill(con);
        } else {
            ensureTempDirectory(duckDbTempDirectory);
            trySet(con, "temp_directory", duckDbTempDirectory, true);
        }
        trySet(con, "max_temp_directory_size", duckDbMaxTempDirectorySize, true);
        trySet(con, "memory_limit", duckDbMemoryLimit, true);
        if (duckDbThreads > 0) {
            trySet(con, "threads", String.valueOf(duckDbThreads), false);
        }
    }

    // best-effort — 함수가 없으면 그 함수를 부른 문장만 실패하고 그 오류가 agent 에게 간다. federation 전체를 막을 일이 아니다.
    private static void installFunctions(Connection con) {
        try {
            SubstrateFunctions.install(con);
        } catch (SQLException e) {
            log.warn("[federation] substrate 분포 함수 설치 실패 - {}", e.getMessage());
        }
    }

    /**
     * 파일시스템 탈출 차단 — 이 연결에서 <b>agent 가 쓴 조립 SQL</b> 이 돌기 때문이다
     * ({@link #query}/{@link #queryStreaming}). 없으면 `read_csv('/etc/passwd')` 류가 그대로 읽힌다
     *
     * <p><b>함정 — 자리가 계약이다.</b> 되돌릴 수 없으므로 spill PRAGMA 와 함수 설치 <i>뒤</i>여야 한다. 그리고
     * spill 은 내부 temp 라 이 차단과 무관하다(실측: 차단 상태에서 base table spill·join spill 정상).
     *
     * <p>다른 PRAGMA 와 달리 best-effort 가 아니다 — 실패를 삼키면 agent SQL 이 하드닝 없는 연결에서
     * 돈다. 그건 경고를 남길 일이 아니라 substrate 를 열지 말아야 할 일이다.
     */
    private static void denyExternalAccess(Connection con) {
        try (Statement stmt = con.createStatement()) {
            stmt.execute("SET enable_external_access = false");
        } catch (SQLException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "DuckDB substrate 하드닝 실패 (enable_external_access): " + e.getMessage(), e);
        }
    }

    /**
     * 설정 잠금 — 없으면 조립 문장이 앞세운 `SET memory_limit`·`SET max_temp_directory_size`·`SET threads` 가
     * spill PRAGMA 가 건 상한을 푼다.
     *
     * <p><b>함정</b>: 잠근 뒤에는 어떤 SET 도 통하지 않는다 — 연결 설정의 마지막이어야 한다. 실패하면
     * {@link #denyExternalAccess} 와 같은 이유로 substrate 를 열지 않는다.
     */
    private static void lockConfiguration(Connection con) {
        try (Statement stmt = con.createStatement()) {
            stmt.execute("SET lock_configuration = true");
        } catch (SQLException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "DuckDB substrate 하드닝 실패 (lock_configuration): " + e.getMessage(), e);
        }
    }

    /**
     * 기동 시 spill 잔해 회수. Query Scope 종료(Connection close)가 temp 를 걷지만 <b>SIGKILL 은
     * 못 걷는다</b> — 그리고 재기동이 같은 컨테이너면 그 파일이 그대로 살아남는다. 새 DuckDB
     * 인스턴스는 옛 잔해를 {@code max_temp_directory_size} 에 세지 않으므로 가드레일도 못 본다.
     *
     * <p>기동 시점에는 살아있는 Query Scope 가 있을 수 없어 삭제가 안전하다. 다만 <b>DuckDB 가 만든
     * 이름만</b> 지운다 — 운영자가 이 값을 전용 디렉토리가 아닌 곳(예: {@code /tmp})으로 잡는 배포가
     * 있어서, 디렉토리를 통째로 비우면 남의 파일을 지운다.
     */
    private void sweepOrphanSpill() {
        if (duckDbTempDirectory == null || duckDbTempDirectory.isBlank()) {
            return;   // spill 이 꺼져 있어 남을 잔해가 없다(disableSpill)
        }
        Path dir = Path.of(duckDbTempDirectory);
        if (!Files.isDirectory(dir)) {
            return;
        }
        long files = 0;
        long bytes = 0;
        try (Stream<Path> entries = Files.list(dir)) {
            for (Path p : entries.toList()) {
                if (!Files.isRegularFile(p) || !p.getFileName().toString().startsWith(SPILL_FILE_PREFIX)) {
                    continue;
                }
                try {
                    long size = Files.size(p);
                    Files.delete(p);
                    files++;
                    bytes += size;
                } catch (IOException e) {
                    log.warn("[federation] spill 잔해 삭제 실패 - {} ({})", p, e.getMessage());
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("[federation] spill 잔해 스윕 실패 - {} ({})", dir, e.getMessage());
            return;
        }
        if (files > 0) {
            log.warn("[federation] 이전 기동의 spill 잔해 회수 - files={}, bytes={} (비정상 종료 흔적)",
                    files, bytes);
        }
    }

    // 그냥 두면 DuckDB 가 in-memory 기본값(작업 디렉토리의 .tmp)으로 spill 한다 — 그 경로는 기동 sweep 이 모르니
    // SIGKILL 잔해가 회수되지 않는다. 빈 값이 곧 spill OFF 다: memory_limit 을 넘는 scope 는 Out of Memory 로 끝난다.
    private static void disableSpill(Connection con) {
        try (Statement stmt = con.createStatement()) {
            stmt.execute("SET temp_directory = ''");
        } catch (SQLException e) {
            log.warn("[federation] DuckDB substrate spill 끄기 실패 - 작업 디렉토리의 .tmp 로 spill 할 수 있음 ({})",
                    e.getMessage());
        }
    }

    /** spill 경로 best-effort 생성. 실패는 경고만(SET 은 그래도 시도). */
    private static void ensureTempDirectory(String dir) {
        try {
            Files.createDirectories(Path.of(dir));
        } catch (IOException | RuntimeException e) {
            // 권한/read-only rootfs 등 — federation 은 진행, 운영자가 쓰기가능 경로로 override.
            log.warn("[federation] DuckDB spill temp_directory 생성 실패 - {} ({}) — 쓰기가능 경로로 "
                    + "FEDERATION_DUCKDB_TEMP_DIR override 필요할 수 있음", dir, e.getMessage());
        }
    }

    private static void trySet(Connection con, String key, String value, boolean quote) {
        if (value == null || value.isBlank()) {
            return;
        }
        String literal = quote ? "'" + value.replace("'", "''") + "'" : value;
        try (Statement stmt = con.createStatement()) {
            stmt.execute("SET " + key + " = " + literal);
            log.debug("[federation] DuckDB substrate PRAGMA 적용 - {} = {}", key, value);
        } catch (SQLException e) {
            // best-effort: 이 PRAGMA 미지원이어도 federation 은 진행(드라이버 기본값).
            log.warn("[federation] DuckDB substrate PRAGMA 미적용 - {} = {} ({})",
                    key, value, e.getMessage());
        }
    }

    private static String orDriverDefault(String value) {
        return value == null || value.isBlank() ? "(드라이버 기본값)" : value;
    }

    private static void createTable(Connection con, String tableName, List<ColumnHeader> columns)
            throws SQLException {
        StringBuilder ddl = new StringBuilder("CREATE OR REPLACE TABLE ")
                .append(quoteIdent(tableName)).append(" (");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                ddl.append(", ");
            }
            // 적재 타입은 캐리어 헤더에서 TypeConformanceMapper.fromCarrier 로 파생한다 — 산출값은
            // 통제된 토큰이라 DDL 에 그대로 넣어도 안전. (raw DuckDB 타입 문자열이 DDL 에
            // 그대로 꽂히지 않는다.)
            ddl.append(quoteIdent(columns.get(i).name())).append(' ')
                    .append(TypeConformanceMapper.fromCarrier(columns.get(i)));
        }
        ddl.append(')');
        try (Statement stmt = con.createStatement()) {
            stmt.execute(ddl.toString());
        }
    }

    /**
     * 적재 INSERT SQL — {@code INSERT INTO "t" VALUES (CAST(? AS <type>), ...)}. CAST 로 바인딩 값을
     * 컬럼 타입으로 강제해 ISO 문자열→DATE/TIMESTAMPTZ, Long→DECIMAL 등 무손실 적재. 타입 토큰은
     * {@link TypeConformanceMapper#fromCarrier} 산출 통제값이라 안전(문자열 concat mega-INSERT 아님).
     */
    private static String buildInsertSql(String tableName, List<ColumnHeader> columns) {
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(quoteIdent(tableName)).append(" VALUES (");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append("CAST(? AS ").append(TypeConformanceMapper.fromCarrier(columns.get(i))).append(')');
        }
        sql.append(')');
        return sql.toString();
    }

    /**
     * {@link FederationSliceSink} 의 DuckDB 구현 — {@link #open}에서 적재 테이블 생성 + Appender·INSERT
     * PreparedStatement 준비, {@link #accept}마다 batch 하나를 Appender 로(못 실으면 batch INSERT 로) 싣고,
     * {@link #close}에서 둘을 정리한다(substrate Connection 은 workflowId 수명이 소유하므로 닫지 않음).
     */
    private static final class DuckDbSliceSink implements FederationSliceSink {
        private static final int DECIMAL_BINDER_MAX_DIGITS = 38;
        private static final Pattern INTERVAL_PLUS_SIGN = Pattern.compile("(^|\\s)\\+");
        private static final String INTERVAL_TIME = "(\\d+:\\d+:\\d+(?:\\.\\d+)?)";
        private static final Pattern INTERVAL_YEAR_MONTH = Pattern.compile("([+-]?)(\\d+)-(\\d+)");
        private static final Pattern INTERVAL_DAY_TIME = Pattern.compile("([+-]?)(\\d+) " + INTERVAL_TIME);
        private static final Pattern INTERVAL_YEAR_MONTH_DAY_TIME = Pattern.compile(
                "([+-]?)(\\d+)-(\\d+) ([+-]?)(\\d+) ([+-]?)" + INTERVAL_TIME);
        private static final Set<Class<?>> NUMERIC_VALUES = Set.of(Byte.class, Short.class, Integer.class,
                Long.class, Float.class, Double.class, BigDecimal.class, String.class);
        // 적재 타입(괄호 앞) → Appender 로 실어도 CAST(? AS <적재타입>) INSERT 와 같은 값이 되는 값 클래스(null 은 늘 된다).
        // 왜 Appender 인가: duckdb_jdbc 의 executeBatch 는 행마다 문장을 한 번씩 돌려 10만 행 적재에 수십 초가 든다.
        // 함정: Appender 의 변환은 세션 문맥을 모른다 — 시간대(문자열·TIMESTAMP→TIMESTAMPTZ, TIMETZ), INTERVAL 문자열,
        // JSON 검증이 CAST 와 갈린다. 그래서 여기 없는 조합이 한 칸이라도 있는 batch 는 통째로 INSERT 로 간다.
        // 조합을 늘리려면 두 경로가 같은 값을 싣는지 비교하는 FederationSubstrateTest 의 표에 먼저 넣는다.
        private static final Map<String, Set<Class<?>>> APPENDABLE = Map.ofEntries(
                Map.entry("BOOLEAN", Set.of(Boolean.class, String.class)),
                Map.entry("TINYINT", NUMERIC_VALUES),
                Map.entry("SMALLINT", NUMERIC_VALUES),
                Map.entry("INTEGER", NUMERIC_VALUES),
                Map.entry("BIGINT", NUMERIC_VALUES),
                Map.entry("HUGEINT", NUMERIC_VALUES),
                Map.entry("UTINYINT", NUMERIC_VALUES),
                Map.entry("USMALLINT", NUMERIC_VALUES),
                Map.entry("UINTEGER", NUMERIC_VALUES),
                Map.entry("UBIGINT", NUMERIC_VALUES),
                Map.entry("UHUGEINT", NUMERIC_VALUES),
                Map.entry("DECIMAL", NUMERIC_VALUES),
                Map.entry("FLOAT", NUMERIC_VALUES),
                Map.entry("DOUBLE", NUMERIC_VALUES),
                Map.entry("DATE", Set.of(Date.class, String.class)),
                Map.entry("TIMESTAMP", Set.of(Timestamp.class, LocalDateTime.class, Date.class, String.class)),
                Map.entry("TIMESTAMPTZ", Set.of(OffsetDateTime.class)),
                Map.entry("UUID", Set.of(String.class)),
                Map.entry("VARCHAR", NUMERIC_VALUES));
        private final Connection con;
        private final String tableName;
        private List<ColumnHeader> columns;
        private List<Set<Class<?>>> appendable;
        private PreparedStatement ps;
        private DuckDBAppender appender;

        DuckDbSliceSink(Connection con, String tableName) {
            this.con = con;
            this.tableName = tableName;
        }

        @Override
        public void open(List<ColumnHeader> cols) throws SQLException {
            if (cols == null || cols.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "적재할 컬럼이 없습니다: " + tableName);
            }
            this.columns = cols;
            createTable(con, tableName, cols);
            this.ps = con.prepareStatement(buildInsertSql(tableName, cols));
            this.appender = con.unwrap(DuckDBConnection.class)
                    .createAppender(DuckDBConnection.DEFAULT_SCHEMA, tableName);
            List<Set<Class<?>>> perColumn = new ArrayList<>(cols.size());
            for (ColumnHeader col : cols) {
                String loadType = TypeConformanceMapper.fromCarrier(col);
                int paren = loadType.indexOf('(');
                perColumn.add(APPENDABLE.getOrDefault(paren < 0 ? loadType : loadType.substring(0, paren), Set.of()));
            }
            this.appendable = perColumn;
        }

        @Override
        public void accept(List<Object[]> batch) throws SQLException {
            if (batch == null || batch.isEmpty()) {
                return;
            }
            if (ps == null) {
                throw new IllegalStateException("FederationSliceSink.open must be called before accept");
            }
            // positional — 캐리어 행 배열은 컬럼 순서와 1:1 이므로 이름 조회 없이 row[i] 로 바인딩한다.
            if (appendable(batch)) {
                for (Object[] row : batch) {
                    appender.beginRow();
                    for (int i = 0; i < columns.size(); i++) {
                        append(bindable(row[i], columns.get(i).type()));
                    }
                    appender.endRow();
                }
                // batch 마다 flush — accept 가 돌아오면 실린 행이 보이고, 다음 batch 가 INSERT 로 가도 행 순서가 지켜진다.
                appender.flush();
                return;
            }
            for (Object[] row : batch) {
                for (int i = 0; i < columns.size(); i++) {
                    ps.setObject(i + 1, bindable(row[i], columns.get(i).type()));
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }

        private boolean appendable(List<Object[]> batch) {
            for (Object[] row : batch) {
                for (int i = 0; i < columns.size(); i++) {
                    Object value = bindable(row[i], columns.get(i).type());
                    if (value != null && !appendable.get(i).contains(value.getClass())) {
                        return false;
                    }
                }
            }
            return true;
        }

        // 값 클래스마다 PreparedStatement 바인더가 매기는 타입과 같은 타입으로 싣는다 — 적재 타입으로의 변환은 Appender 가 한다.
        private void append(Object value) throws SQLException {
            if (value == null || value instanceof String) {
                appender.append((String) value);
            } else if (value instanceof Boolean b) {
                appender.append(b.booleanValue());
            } else if (value instanceof Float f) {
                appender.append(f.floatValue());
            } else if (value instanceof Double d) {
                appender.append(d.doubleValue());
            } else if (value instanceof BigDecimal bd) {
                appender.appendBigDecimal(bd);
            } else if (value instanceof Number n) {
                appender.append(n.longValue());
            } else if (value instanceof Timestamp ts) {
                appender.appendLocalDateTime(ts.toLocalDateTime());
            } else if (value instanceof LocalDateTime ldt) {
                appender.appendLocalDateTime(ldt);
            } else if (value instanceof Date d) {
                appender.appendLocalDateTime(d.toLocalDate().atStartOfDay());
            } else if (value instanceof OffsetDateTime odt) {
                // 순간을 UTC 벽시계로 싣는다 — Appender 의 TIMESTAMP→TIMESTAMPTZ 변환은 세션 시간대 없이 UTC 로 읽는다.
                appender.appendLocalDateTime(odt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
            } else {
                throw new IllegalStateException("Appender 에 실을 수 없는 값: " + value.getClass().getName());
            }
        }

        /**
         * duckdb_jdbc 1.0.0 의 네이티브 바인더가 받지 못하는 값을 문자열로 접는다 — INSERT 의
         * {@code CAST(? AS <적재타입>)} 이 원래 타입으로 되돌리므로 손실이 없다.
         *
         * <p><b>왜 필요한가</b>: 128-bit 정수(HUGEINT/UHUGEINT)와 UBIGINT 는 JDBC 가
         * {@link BigInteger} 로 돌려주는데 그 갈래가 바인더에 없어 {@code Unsupported parameter type}
         * 으로 죽는다. DuckDB 의 {@code SUM(BIGINT)} 결과가 HUGEINT 라, 첨부 표를 집계해
         * 적재하는 흔한 질의가 전부 여기에 걸린다.
         *
         * <p><b>함정</b>: {@code longValue()} 로 접지 말 것 — HUGEINT 는 long 범위를 넘고,
         * 넘는 순간 조용히 잘린 수가 적재된다. 드라이버 상향도 답이 아니다(1.0.0 pin 은 air-gap
         * glibc floor — pom 주석).
         */
        private static Object bindable(Object value, ColumnType type) {
            if (type == ColumnType.INTERVAL && value instanceof String text) {
                return duckDbInterval(text);
            }
            if (type == ColumnType.CHAR && value instanceof String) {
                return type.carried(value);
            }
            if (value instanceof BigInteger) {
                return value.toString();
            }
            // 함정: ClickHouse 의 Date·Date32 는 java.sql.Date 가 아니라 LocalDate 로 오는데 바인더에 그 갈래가 없어
            // "Unsupported parameter type" 으로 죽는다. ISO 문자열은 DATE·TIMESTAMP 적재 CAST 가 그대로 읽는다.
            if (value instanceof LocalDate ld) {
                return ld.toString();
            }
            // 함정: 바인더는 Time 을 UTC epoch 밀리초로 읽어, 기본 존이 UTC 가 아닌 JVM 에서는 그 offset 만큼 밀린 시각이 실린다.
            // 벽시계 문자열은 CAST 가 그대로 읽는다. LocalTime.toString 은 0초를 떼("18:05") CAST 가 거절하므로 ISO 서식으로 쓴다.
            if (value instanceof Time t) {
                return DateTimeFormatter.ISO_LOCAL_TIME.format((LocalTime) TemporalDisplay.wallClock(t));
            }
            // 함정: 유효숫자나 소수 자릿수가 38 을 넘는 BigDecimal 은 바인더가 예외 없이 NULL 로 넣는다 — Oracle·Tibero 의
            // SIN·COS·나눗셈 결과(약 40자리)가 조용히 빈 값이 된다. 문자열이면 CAST 가 적재 scale 로 반올림한다.
            // 함정: scale 이 음수인 BigDecimal(1E+1 꼴 — 끝이 0 인 NUMBER)은 Appender·INSERT 바인더 모두 "negative scale is not
            // supported" 예외로 거절한다. 일반 표기 문자열(10)은 CAST 가 그대로 읽는다.
            if (value instanceof BigDecimal bd && (bd.precision() > DECIMAL_BINDER_MAX_DIGITS
                    || bd.scale() > DECIMAL_BINDER_MAX_DIGITS || bd.scale() < 0)) {
                return bd.toPlainString();
            }
            return value;
        }

        /**
         * 소스의 interval 표기를 DuckDB 의 {@code CAST(? AS INTERVAL)} 이 읽는 표기로 바꾼다 — 아래 표기는 DuckDB 가
         * 읽지 못해 그대로 실으면 적재가 통째로 죽는다. 모르는 표기는 그대로 둔다.
         */
        private static String duckDbInterval(String text) {
            // SQL 표준 표기(Oracle INTERVAL YEAR TO MONTH "+01-02"·DAY TO SECOND "+03 04:05:06.789000"): 맨 앞 부호가
            // 전체에 걸린다.
            Matcher m = INTERVAL_YEAR_MONTH.matcher(text);
            if (m.matches()) {
                return yearMonth(m.group(1), m.group(2), m.group(3));
            }
            m = INTERVAL_DAY_TIME.matcher(text);
            if (m.matches()) {
                return dayTime(m.group(1), m.group(2), m.group(1), m.group(3));
            }
            // BigQuery 표기("1-2 -3 4:5:6.5" = 년-월 일 시:분:초): 세 부분이 저마다 부호를 갖는다.
            m = INTERVAL_YEAR_MONTH_DAY_TIME.matcher(text);
            if (m.matches()) {
                return yearMonth(m.group(1), m.group(2), m.group(3)) + " "
                        + dayTime(m.group(4), m.group(5), m.group(6), m.group(7));
            }
            // PostgreSQL 기본 표기는 부호가 바뀌는 필드 앞에 '+' 를 붙인다("-1 days +02:03:00"). 부호 없는 필드는
            // 양수라 '+' 만 지워도 같은 값이다.
            return INTERVAL_PLUS_SIGN.matcher(text).replaceAll("$1");
        }

        private static String yearMonth(String sign, String years, String months) {
            String s = "-".equals(sign) ? "-" : "";
            return s + years + " years " + s + months + " months";
        }

        private static String dayTime(String daySign, String days, String timeSign, String time) {
            return ("-".equals(daySign) ? "-" : "") + days + " days " + ("-".equals(timeSign) ? "-" : "") + time;
        }

        @Override
        public void close() {
            if (appender != null) {
                try {
                    appender.close();
                } catch (SQLException e) {
                    // best-effort — accept 가 실패한 뒤라면 반쯤 쓴 행이 남아 여기서도 실패한다.
                    log.debug("[federation] slice sink appender close 실패 (table={}): {}",
                            tableName, e.getMessage());
                }
                appender = null;
            }
            if (ps != null) {
                try {
                    ps.close();
                } catch (SQLException e) {
                    // best-effort — substrate Connection 은 workflowId 수명이 닫는다.
                    log.debug("[federation] slice sink statement close 실패 (table={}): {}",
                            tableName, e.getMessage());
                }
                ps = null;
            }
        }
    }

    private static List<ColumnHeader> headersOf(ResultSetMetaData md) throws SQLException {
        int columnCount = md.getColumnCount();
        List<ColumnHeader> columns = new ArrayList<>(columnCount);
        for (int i = 1; i <= columnCount; i++) {
            columns.add(DuckDbHeaders.of(md.getColumnLabel(i), md.getColumnTypeName(i)));
        }
        return columns;
    }

    /** DuckDB 식별자 안전 인용 — 내장 큰따옴표는 doubling 으로 escape. */
    private static String quoteIdent(String ident) {
        return '"' + ident.replace("\"", "\"\"") + '"';
    }

    @PreDestroy
    public void shutdown() {
        queryWatchdog.shutdownNow();
        loadLineage.clearAll();
        connections.forEach((id, con) -> {
            try {
                con.close();
            } catch (SQLException ignored) {
                // best-effort
            }
            releaseScopePermit();
        });
        connections.clear();
    }
}
