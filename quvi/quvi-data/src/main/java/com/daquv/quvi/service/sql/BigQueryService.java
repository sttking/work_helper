package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.util.CancelScope;
import com.daquv.quvi.util.SqlText;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.bigquery.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
@Slf4j
public class BigQueryService implements ConnectionPoolHolder {

    // client 는 HTTP 라 놓을 접속이 없다 — 지문은 바뀐 프로젝트·키로 갈아 끼우기 위해 든다.
    private final ConnectionPoolCache<BoundClient> clients = new ConnectionPoolCache<>("BigQuery", bound -> { },
            BoundClient::target);

    /** {@code target} 은 client 를 열 때 묶은 후보 — 이중화가 아니면 {@code null}. 실패는 지금 쓸 후보가 아니라 이것에 돌린다. */
    record BoundClient(BigQuery client, DbSourceEndpoints.Target target) {}

    @Value("${spring.bigquery.service-account.region:asia-northeast3}")
    private String bigQueryRegion;
    /** JDBC 와 같은 실행 상한 — 0 이하면 끈다(JDBC 와 같은 뜻). */
    @Value("${app.db-pool.query-timeout-seconds:600}")
    private int queryTimeoutSeconds;

    /**
     * ⚠️ 진단({@link #testConnection})은 이 캐시 client 를 쓰지 않으므로 비활성 DbSource 도 계속 테스트할
     * 수 있다 — 운영자가 고쳐서 되살리는 길을 막지 않기 위해 그 분리를 유지한다.
     */
    BigQuery getBigQueryClient(DbSource dbConnection) {
        return boundClient(dbConnection).client();
    }

    private BoundClient boundClient(DbSource dbConnection) {
        if (!dbConnection.isActive()) {
            evictCache(dbConnection.getId());
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return clients.get(dbConnection, this::createBoundClient);
    }

    public void evictCache(Long dbConnectionId) {
        clients.evict(dbConnectionId);
    }

    @Override
    public ConnectionPoolCache<?> connectionPools() {
        return clients;
    }

    private BoundClient createBoundClient(DbSource dbConnection) {
        // host 칸에 endpoint 주소(private endpoint 등)를 적었으면 그것으로 — 비어 있으면 Google 기본 endpoint 다. 여럿이면 앞에서부터
        // 검증 질의(SELECT 1)에 답하는 첫 후보에 묶는다(ET-I8, JDBC 와 같다). client 는 첫 호출까지 연결하지 않아, 만들기만으로는
        // 아직 열어 보지 않은 죽은 후보가 산 것으로 서고 첫 질의가 다음 후보로 가지 않고 실패한다.
        if (DbSourceEndpoints.targets(dbConnection).size() < 2) {
            DbSourceEndpoints.Target target = DbSourceEndpoints.preferred(dbConnection);
            return new BoundClient(createBigQueryClient(dbConnection, target), target);
        }
        DbSourceEndpoints.Opened<BigQuery> opened = DbSourceEndpoints.openFirst(dbConnection, target -> {
            BigQuery client = createBigQueryClient(dbConnection, target);
            selectOne(client);
            return client;
        });
        DbSourceEndpoints.observeSuccess(opened.target());
        return new BoundClient(opened.value(), opened.target());
    }

    /** 검증 질의 한 번 — 실패는 원인을 단 채 올린다(닿지 못한 실패만 그 후보를 죽은 것으로 본다). */
    private void selectOne(BigQuery bigQuery) {
        QueryJobConfiguration queryConfig = QueryJobConfiguration.newBuilder("SELECT 1")
                .setUseLegacySql(false)
                .build();
        JobId jobId = JobId.newBuilder().setLocation(bigQueryRegion).build();
        try {
            bigQuery.query(queryConfig, jobId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, "BigQuery 연결 테스트 실패: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, "BigQuery 연결 테스트 실패: " + e.getMessage(), e);
        }
    }

    private BigQuery createBigQueryClient(DbSource dbConnection, DbSourceEndpoints.Target target) {
        try {
            String projectId = dbConnection.getDatabaseName();
            String serviceAccountKeyPath = dbConnection.getDbUserPw();

            log.info("🔌 BigQuery 연결 정보 - 프로젝트: {}, 키 파일 존재: {}", projectId, serviceAccountKeyPath != null);

            // ⚠️ 자격증명 경로를 <.json 확장자>로 분기한다 — 확장자가 다르면 파일이 있어도 ADC(환경변수·메타데이터 서버)
            // 쪽이다. ADC 는 이 서버 자신의 신원이라 배포가 명시로 켰을 때만 쓰고, 아니면 키 파일을 적으라고 거절한다.
            GoogleCredentials credentials;
            if (serviceAccountKeyPath != null && serviceAccountKeyPath.trim().endsWith(".json")) {
                try (InputStream is = new ByteArrayInputStream(DbSourceKeyFiles.read(serviceAccountKeyPath))) {
                    credentials = ServiceAccountCredentials.fromStream(is);
                }
            } else if (DbSourceKeyFiles.bigQueryApplicationDefaultAllowed()) {
                credentials = GoogleCredentials.getApplicationDefault();
            } else {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "BigQuery 는 DB Source 키 폴더 안의 서비스 계정 key 파일(.json)로 붙습니다 — 이 서버의 Application Default"
                                + " Credentials 는 배포가 QUVI_BIGQUERY_ADC_ENABLED=true 로 켰을 때만 씁니다");
            }

            BigQueryOptions.Builder options = BigQueryOptions.newBuilder()
                    .setProjectId(projectId)
                    .setCredentials(credentials)
                    .setLocation(bigQueryRegion);
            if (target != null) {
                options.setHost(target.url());
            }
            BigQuery bigQuery = options.build().getService();

            log.info("✅ BigQuery 클라이언트 생성 완료 (Region: {})", bigQueryRegion);
            return bigQuery;

        } catch (BusinessException e) {
            // 키 폴더 거절·읽기 실패·ADC 거절은 그 문구 그대로 올린다 — 아래에서 감싸면 예외 종류가 문구 앞에 붙는다.
            throw e;
        } catch (Exception e) {
            // 키 파일 내용이 서비스 계정 키가 아니거나 ADC 를 찾지 못한 실패는 getMessage() 만으로는 종류를 알 수 없어 종류까지 싣는다.
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, "BigQuery 연결 실패: " + e, e);
        }
    }

    /**
     * 진단용 단발 연결 테스트 — {@code SELECT 1} 을 왕복한다.
     *
     * <p>⛔ 캐시 client({@link #getBigQueryClient})를 쓰지 말 것. 미저장 편집값(id=null)도 검증해야
     * 하는데 캐시 키가 id 라 {@code ConcurrentHashMap} null-key NPE 가 나고, 잘못된 자격증명이
     * 캐시에 눌러붙는다. 실패는 예외로 올린다.</p>
     */
    public List<String> testConnection(DbSource dbConnection) {
        List<DbSourceEndpoints.Target> targets = DbSourceEndpoints.targets(dbConnection);
        if (targets.size() < 2) {
            testConnection(dbConnection, targets.isEmpty() ? null : targets.get(0));
            return List.of();
        }
        // 이중화면 후보마다 붙어 본다 — 하나라도 붙으면 통과하고, 못 붙은 후보는 JDBC 와 같이 운영자가 알아야 할 것으로 싣는다.
        BusinessException lastFailure = null;
        int reached = 0;
        List<String> notes = new ArrayList<>();
        for (DbSourceEndpoints.Target target : targets) {
            try {
                testConnection(dbConnection, target);
                reached++;
            } catch (BusinessException e) {
                lastFailure = e;
                log.warn("BigQuery 후보 {}:{} 에 붙지 못했다: {}", target.host(), target.port(), e.getMessage());
                notes.add("이중화 후보 " + target.host() + ":" + target.port() + " 에 붙지 못했습니다: " + e.getMessage());
            }
        }
        if (reached == 0) {
            throw lastFailure;
        }
        return notes;
    }

    private void testConnection(DbSource dbConnection, DbSourceEndpoints.Target target) {
        selectOne(createBigQueryClient(dbConnection, target));
        log.info("✅ BigQuery 연결 테스트 성공 - project: {}", dbConnection.getDatabaseName());
    }

    // 문장을 받는 입구는 package-private 이다 — 바깥에서는 실행문 타입을 받는 SqlExecutor 를 지나야만 여기 온다.
    TableResult executeQuery(DbSource dbConnection, String sqlQuery) {
        return executeQuery(dbConnection, sqlQuery, List.of());
    }

    TableResult executeQuery(DbSource dbConnection, String sqlQuery,
                             List<String> positionalParams) {
        return executeQuery(dbConnection, sqlQuery, positionalParams, null);
    }

    /**
     * @param positionalParams SQL 의 {@code ?} 자리에 순서대로 바인딩할 값. 전부 STRING 파라미터로 보낸다 —
     *                         호출자가 비교 대상을 문자열로 CAST 해 두는 전제다(여기서 타입을 추론하지 않는다).
     *                         standard SQL 전용이며(legacy SQL 은 파라미터 미지원) named 와 섞을 수 없다.
     * @param hook             null 허용. 주면 job 을 보내기 직전에 그 job 의 취소 손잡이를 넘긴다
     */
    TableResult executeQuery(DbSource dbConnection, String sqlQuery,
                             List<String> positionalParams, SqlExecutor.StatementHook hook) {
        // client 확보는 try 밖이다 — 자격증명·프로젝트 설정 실패는 이 문장의 문제가 아니라
        // 연결의 문제라 SQL 실행 실패로 분류되면 안 된다(사용자에게 고칠 쿼리가 없다).
        BoundClient bound = boundClient(dbConnection);
        BigQuery bigQuery = bound.client();

        QueryJobConfiguration.Builder configBuilder = queryConfig(dbConnection, sqlQuery,
                queryTimeoutSeconds > 0 ? queryTimeoutSeconds * 1000L : null);
        for (String value : positionalParams) {
            configBuilder.addPositionalParameter(QueryParameterValue.string(value));
        }
        // job id 를 미리 정한다 — 그래야 job 이 도는 동안 밖에서 그 job 을 끊을 수 있다.
        JobId jobId = newJobId();
        if (hook != null) {
            hook.bound(() -> bigQuery.cancel(jobId));
        }
        // try 밖이다 — 이미 중지된 실행의 거절은 이 문장의 실행 실패가 아니다.
        CancelScope.Registration onCancel = StatementCancelBinding.register(() -> bigQuery.cancel(jobId));

        try {
            TableResult result = bigQuery.query(configBuilder.build(), jobId);
            DbSourceEndpoints.observeSuccess(bound.target());

            log.debug("✅ BigQuery 쿼리 실행 완료 - 결과 행 수: {}", result.getTotalRows());
            return result;

        } catch (InterruptedException e) {
            // 끊은 것은 이 스레드를 인터럽트한 쪽이다 — 문장 거절로 바꾸면 호출자가 고칠 문장이 있다고 읽고, 플래그를 잃으면
            // 취소·종료가 다음 대기까지 닿지 않는다. 서버의 답이 아니므로 후보 상태에도 돌리지 않는다.
            Thread.currentThread().interrupt();
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "BigQuery 쿼리 실행이 중단되었습니다.", e);
        } catch (Exception e) {
            DbSourceEndpoints.observeFailure(bound.target(), e);
            // 문장을 거부한 것은 BigQuery 다 — 그 사유가 호출자가 문장을 고칠 유일한 단서다.
            throw new StatementRefusedException("BigQuery 쿼리 실행 실패: " + e.getMessage(), e);
        } finally {
            onCancel.close();
        }
    }

    /**
     * 모든 query job 의 공통 설정 — 실행 상한과 기본 dataset 을 JDBC 의 statement 상한·session 기본 schema 와 같은
     * 뜻으로 건다. 여기를 거치지 않는 job 은 상한 없이 돌고, 한정 없는 테이블 이름을 못 읽는다.
     *
     * @param jobTimeoutMs null 이면 상한을 걸지 않는다
     */
    QueryJobConfiguration.Builder queryConfig(DbSource dbConnection, String sqlQuery, Long jobTimeoutMs) {
        QueryJobConfiguration.Builder builder = QueryJobConfiguration.newBuilder(sqlQuery)
                .setUseLegacySql(false);
        if (jobTimeoutMs != null) {
            builder.setJobTimeoutMs(jobTimeoutMs);
        }
        DatasetId dataset = defaultDataset(dbConnection);
        if (dataset != null) {
            builder.setDefaultDataset(dataset);
        }
        return builder;
    }

    /** 연결의 Schema 칸(dataset). project 는 Database 칸 — 비어 있으면 client 의 project 를 쓴다. */
    static DatasetId defaultDataset(DbSource dbConnection) {
        String dataset = dbConnection.getSchemaName();
        if (dataset == null || dataset.isBlank()) {
            return null;
        }
        String project = dbConnection.getDatabaseName();
        return project == null || project.isBlank()
                ? DatasetId.of(dataset.strip())
                : DatasetId.of(project.strip(), dataset.strip());
    }

    private JobId newJobId() {
        return JobId.newBuilder().setRandomJob().setLocation(bigQueryRegion).build();
    }

    /**
     * Query Guard 의 측정 실행 — 캡을 job 상한으로 걸고, 결과를 끝까지 읽은 시간까지 잰다(JDBC 판이 fetch 를
     * 드레인하는 것과 같은 것을 잰다). 캡에 걸려 끊긴 job 은 {@code timedOut} 이다.
     *
     * <p>끝난 job 은 우리 시계로 판정한다 — 캡 이상 걸렸으면 timeout 이다. 실패는 캡이 지났고 {@link #cutAtCap} 일 때만
     * timeout 이다. job 상한은 캡보다 여유만큼 길게 걸어, 캡을 넘긴 job 이 그 시각에 BigQuery 쪽에서 끊기게 한다(JDBC 판의
     * hard-cap watchdog 과 같은 자리).</p>
     *
     * @param hook null 허용. 운영자 취소 손잡이를 받는다
     */
    public Measured measure(DbSource dbConnection, ExecutableSql executable, long capMs, long hardCapBufferMs,
                            SqlExecutor.StatementHook hook) {
        BoundClient bound = boundClient(dbConnection);
        BigQuery bigQuery = bound.client();
        JobId jobId = newJobId();
        QueryJobConfiguration config = queryConfig(dbConnection, SqlText.stripStatementTerminator(executable.sql()),
                capMs + hardCapBufferMs).build();
        if (hook != null) {
            hook.bound(() -> bigQuery.cancel(jobId));
        }
        long startNs = System.nanoTime();
        try {
            // 기다림은 job 이 끝날 때까지다 — 캡을 넘긴 job 은 job 상한(캡 + 여유)에서 BigQuery 가 끊어 예외로 돌아온다.
            TableResult result = bigQuery.query(config, jobId);
            DbSourceEndpoints.observeSuccess(bound.target());
            for (FieldValueList ignored : result.iterateAll()) {
                // 값은 쓰지 않는다 — 결과를 끝까지 받는 시간까지 재는 것이 목적이다.
                if ((System.nanoTime() - startNs) / 1_000_000L >= capMs) {
                    bigQuery.cancel(jobId);
                    return Measured.timedOut(capMs);
                }
            }
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            return elapsedMs >= capMs ? Measured.timedOut(capMs) : Measured.ok(elapsedMs);
        } catch (InterruptedException e) {
            // 캡 판정보다 먼저다 — 중단된 측정은 걸린 시간이 캡을 넘었어도 timeout 이 아니다.
            Thread.currentThread().interrupt();
            return Measured.error("execute interrupted");
        } catch (Exception e) {
            if ((System.nanoTime() - startNs) / 1_000_000L >= capMs && cutAtCap(e)) {
                return Measured.timedOut(capMs);
            }
            DbSourceEndpoints.observeFailure(bound.target(), e);
            // execute 와 같이 여기까지 온 실패는 BigQuery 가 문장을 거부한 것으로 본다.
            return Measured.rejected(e.getMessage());
        }
    }

    /**
     * 실패가 캡이 끊은 것인가 — job 이 상한에 끊겼거나(상한 초과는 reason {@code stopped}, 실행 한도 초과는 {@code timeout})
     * 결과를 기다리던 읽기가 시간 초과로 끊겼다.
     */
    static boolean cutAtCap(Throwable failure) {
        // 걸린 시간만으로 보면 안 된다 — client 가 연결·인증을 캡 너머까지 재시도하다 실패한 것도 캡 뒤에 오는데, 그것은 문장의
        // 빠르기를 말하지 않는다. 연결 시간 초과도 SocketTimeoutException 이라 문구로 가른다(JDK 의 "Connect timed out").
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (stoppedAtJobLimit(t)) {
                return true;
            }
            if (t instanceof SocketTimeoutException timeout
                    && (timeout.getMessage() == null || !timeout.getMessage().toLowerCase(Locale.ROOT).startsWith("connect"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 이 예외 하나가(cause 는 보지 않는다) BigQuery job 이 상한에 끊겼다는 답인가 — 문구는 "Job timed out" 이라 JDBC 의 timeout
     * 타입·SQLSTATE·문구 어느 것으로도 읽히지 않고 reason 으로만 읽힌다. 라이브 실행의 판정도 이것을 써야 같은 사건이 경로마다
     * 갈리지 않는다.
     *
     * <p>⚠️ 우리가 job 을 취소해도 reason 은 같은 {@code stopped} 다 — 호출부가 취소 여부를 먼저 가른다.</p>
     */
    public static boolean stoppedAtJobLimit(Throwable t) {
        return (t instanceof BigQueryException bq && (isCapReason(bq.getReason()) || anyCapReason(bq.getErrors())))
                || (t instanceof JobException job && anyCapReason(job.getErrors()));
    }

    private static boolean anyCapReason(List<BigQueryError> errors) {
        return errors != null && errors.stream().anyMatch(err -> isCapReason(err.getReason()));
    }

    private static boolean isCapReason(String reason) {
        return "stopped".equals(reason) || "timeout".equals(reason);
    }

    /**
     * {@link #measure} 결과. timeout 의 소요는 캡 값이다 — JDBC 판과 같이 지금 임계로 다시 잰 라벨과 어긋나지 않게.
     * {@code rejectedByDb} 면 {@code error} 는 BigQuery 가 준 원문이다.
     */
    public record Measured(boolean timedOut, long elapsedMs, String error, boolean rejectedByDb) {
        static Measured ok(long elapsedMs) {
            return new Measured(false, elapsedMs, null, false);
        }

        static Measured timedOut(long capMs) {
            return new Measured(true, capMs, null, false);
        }

        static Measured error(String error) {
            return new Measured(false, 0L, error, false);
        }

        static Measured rejected(String error) {
            return new Measured(false, 0L, error, true);
        }
    }

    public List<String> listDatasets(DbSource dbConnection) {
        // client 확보는 try 밖이다 — 비활성 거절이 조회 실패로 접히면 연결 실패와 구분되지 않는다.
        BigQuery bigQuery = getBigQueryClient(dbConnection);
        try {
            List<String> datasets = new ArrayList<>();
            for (Dataset ds : bigQuery.listDatasets().iterateAll()) {
                datasets.add(ds.getDatasetId().getDataset());
            }
            log.info("BigQuery dataset 목록 조회 완료: {}개", datasets.size());
            return datasets;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, "BigQuery dataset 목록 조회 실패: " + e.getMessage(), e);
        }
    }

    public List<Table> listTables(DbSource dbConnection, String datasetId) {
        BigQuery bigQuery = getBigQueryClient(dbConnection);
        try {
            List<Table> tables = new ArrayList<>();
            for (Table table : bigQuery.listTables(datasetId).iterateAll()) {
                tables.add(table);
            }
            return tables;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "BigQuery 테이블 목록 조회 실패 (dataset=" + datasetId + "): " + e.getMessage(), e);
        }
    }

    public List<Field> getTableSchema(DbSource dbConnection, String datasetId, String tableName) {
        try {
            BigQuery bigQuery = getBigQueryClient(dbConnection);
            Table table = bigQuery.getTable(datasetId, tableName);
            if (table == null) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND,
                        "BigQuery 테이블을 찾을 수 없습니다: " + datasetId + "." + tableName);
            }
            Schema schema = table.getDefinition().getSchema();
            if (schema == null) {
                return List.of();
            }
            return schema.getFields();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "BigQuery 스키마 조회 실패 (" + datasetId + "." + tableName + "): " + e.getMessage(), e);
        }
    }

    /**
     * BigQuery {@link TableResult} → {@link SqlResult} 캐리어 — 전체를 힙에 모은다
     * (행 수가 크면 {@link #streamBounded}). 0행이어도 스키마는 보존된다.
     */
    public static SqlResult toSqlResult(TableResult tableResult) {
        if (tableResult == null) {
            return SqlResult.empty(List.of());
        }
        Schema schema = tableResult.getSchema();
        List<Field> fields = schema.getFields();
        List<ColumnHeader> columns = toColumnHeaders(fields);

        List<Object[]> rows = new ArrayList<>();
        for (FieldValueList row : tableResult.iterateAll()) {
            rows.add(toRow(row, fields));
        }

        log.debug("BigQuery TableResult 변환 완료 - {} 행", rows.size());
        return new SqlResult(columns, rows);
    }

    /**
     * federation 추출의 <b>2단계 streaming 읽기</b> — 스키마와 전체 행 수를 먼저 알고, 그 다음 흘린다.
     *
     * <p><b>왜 2단계인가</b>: JDBC 커서에는 없는 성질이 여기 있다. BigQuery 는 job 이 끝난 시점에
     * 결과 전체 행 수를 보고하므로, <b>한 행도 읽기 전에</b> "이 추출은 적재 한도를 넘는다" 를 안다.
     * 그래서 호출자가 넘칠 것이 확정된 적재를 아예 시작하지 않을 수 있다 — 버릴 INSERT 도, 그것 때문에
     * 여는 substrate Connection 도 없다. 한 단계로 합치면 그 선택지가 사라진다.
     *
     * <p>page 는 lazy fetch 라 {@code iterateAll()} 이 결과를 힙에 통째로 올리지 않는다.
     */
    FederationRead openFederationRead(DbSource dbConnection, String sqlQuery) {
        BigQuery bigQuery = getBigQueryClient(dbConnection);
        TableResult tableResult = executeQuery(dbConnection, sqlQuery);
        List<Field> fields = tableResult.getSchema().getFields();
        List<ColumnHeader> columns = toColumnHeaders(fields);
        long reported = tableResult.getTotalRows();
        return new FederationRead() {
            @Override
            public List<ColumnHeader> columns() {
                return columns;
            }

            @Override
            public long totalRows() {
                return reported;
            }

            @Override
            public long streamTo(int batchSize, FederationSliceSink sink) {
                int size = batchSize > 0 ? batchSize : 1000;
                try {
                    sink.open(columns);   // 0행이어도 스키마는 산다
                    long streamed = 0;
                    List<Object[]> chunk = new ArrayList<>(size);
                    for (FieldValueList row : tableResult.iterateAll()) {
                        chunk.add(toRow(row, fields));
                        streamed++;
                        if (chunk.size() >= size) {
                            sink.accept(chunk);
                            chunk = new ArrayList<>(size);
                        }
                    }
                    if (!chunk.isEmpty()) {
                        sink.accept(chunk);
                    }
                    if (streamed != reported) {
                        // 보고 행 수로 적재 여부를 정해 놓고 실제로 다른 수가 흘렀다는 뜻 — 그 판정이
                        // 근거를 잃는다. 삼키면 "한도 안" 이라 판정한 추출이 조용히 한도를 넘겨 적재된다.
                        log.warn("[federation] BigQuery 보고 행 수 ≠ 실제 흘린 행 수 - reported={}, "
                                + "streamed={} — 적재 한도 판정이 보고 값에 기대고 있다", reported, streamed);
                    }
                    return streamed;
                } catch (SQLException e) {
                    throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                            "BigQuery federation 적재 실패: " + e.getMessage(), e);
                }
            }

            @Override
            public void drainTo(int batchSize, SqlExecutor.RowBatchHandler handler) {
                try {
                    drainAll(tableResult, batchSize > 0 ? batchSize : 1000, handler,
                            (start, size) -> lastRows(bigQuery, tableResult, start, size));
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                            "BigQuery 결과 처리 실패: " + e.getMessage(), e);
                }
            }
        };
    }

    /**
     * {@link SqlExecutor#streamBounded} 의 BigQuery 분기 — 행을 batch 로 흘려보낸다.
     * {@link #toSqlResult} 는 전체를 {@code List} 로 모으므로 행 수가 큰 경로(테이블 export)엔 쓸 수
     * 없다. 값 변환 정책은 {@link #convertFieldValue} 로 {@code toSqlResult} 와 공유한다.
     *
     * <p><b>SQL 을 고쳐 쓰지 않는다</b> — 상한·offset 을 {@code LIMIT}/{@code OFFSET} 절로 붙이지 않고
     * JDBC 경로와 똑같이 iterate 를 멈추고 앞 행을 건너뛴다. {@code LIMIT} 이 할 일이 없기 때문이다:
     * 행 상한은 {@code iterateAll()} 을 {@code maxRows} 에서 멈추는 것으로 이미 걸리고(페이지 lazy
     * fetch 라 뒤 페이지는 받아오지 않는다), <b>BigQuery 는 {@code LIMIT} 이 있어도 스캔한 바이트로
     * 과금</b>하므로 비용도 줄지 않는다.
     *
     * <p>그래서 텍스트를 건드리지 않는 편이 낫다 — 절을 덧붙이면 호출자 SQL 이 자기 {@code LIMIT} 으로
     * 끝나거나 줄 주석({@code -- ...})으로 끝날 때 깨지고, 대신 서브쿼리로 감싸면 <b>정렬이 한 겹
     * 내려가</b> 상한에 걸릴 때 "상위 N" 이 아닌 임의의 N 이 잘려 나온다(그리고 서브쿼리에 같은
     * 이름의 컬럼이 둘이면 {@code SELECT *} 가 거부된다). 둘 다 SQL 을 안 만지면 없는 문제다.
     *
     * <p>⚠️ 한 페이지 조회가 테이블 전체 스캔 비용일 수 있다 — 위의 과금 규칙 때문이다.
     *
     * @return 한도에서 끊겼는지 — 한도 다음 행이 실제로 있는지로 판정한다.
     */
    boolean streamBounded(DbSource dbConnection, String sqlQuery,
                          List<String> positionalParams, int maxRows, int offset,
                          int batchSize, SqlExecutor.RowBatchHandler handler) {
        TableResult tableResult = executeQuery(dbConnection, sqlQuery, positionalParams);
        try {
            return boundedDrain(tableResult, maxRows, offset, batchSize, handler);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "BigQuery 결과 처리 실패: " + e.getMessage(), e);
        }
    }

    static boolean boundedDrain(TableResult tableResult, int maxRows, int offset, int batchSize,
                                SqlExecutor.RowBatchHandler handler) throws Exception {
        List<Field> fields = tableResult.getSchema().getFields();
        // 0행이어도 헤더는 산다.
        handler.onHeader(toColumnHeaders(fields));
        handler.onTotalRows(tableResult.getTotalRows());

        List<Object[]> batch = new ArrayList<>(Math.min(maxRows, batchSize));
        int skipped = 0;
        int written = 0;
        for (FieldValueList row : tableResult.iterateAll()) {
            if (skipped < offset) {
                skipped++;
                continue;
            }
            if (written >= maxRows) {
                // 한도 다음 행이 존재 = 끊겼다. 이 행은 넘기지 않는다.
                if (!batch.isEmpty()) {
                    handler.onBatch(batch);
                }
                return true;
            }
            batch.add(toRow(row, fields));
            written++;
            if (batch.size() >= batchSize) {
                handler.onBatch(batch);
                batch = new ArrayList<>(batchSize);
            }
        }
        if (!batch.isEmpty()) {
            handler.onBatch(batch);
        }
        return false;
    }

    /**
     * {@link SqlExecutor#executeStreaming} 의 BigQuery 분기 — 행 수 한도 없이 흘린다.
     *
     * <p>받는 쪽이 {@link SqlExecutor.RowBatchHandler#wantsMore()} 로 그만 받겠다고 하면 남은 행은 받지 않고,
     * BigQuery 가 이미 센 전체 행 수와 결과의 마지막 행만 넘긴다. 행 수는 그대로 맞는다 — 결과 page 를 하나씩
     * 받아 세던 것을 BigQuery 가 센 값으로 바꾸는 것뿐이다. 마지막 행을 읽을 결과 테이블을 못 찾으면 끝까지 흘린다.
     */
    void streamAll(DbSource dbConnection, String sqlQuery, int batchSize,
                   SqlExecutor.RowBatchHandler handler) {
        BigQuery bigQuery = getBigQueryClient(dbConnection);
        TableResult tableResult = executeQuery(dbConnection, sqlQuery);
        try {
            drainAll(tableResult, batchSize, handler, (start, size) -> lastRows(bigQuery, tableResult, start, size));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "BigQuery 결과 처리 실패: " + e.getMessage(), e);
        }
    }

    /** 결과의 {@code startIndex} 번째 행부터 {@code size} 행. 못 읽으면 null. */
    @FunctionalInterface
    interface RowsAt {
        List<FieldValueList> read(long startIndex, int size);
    }

    static void drainAll(TableResult tableResult, int batchSize, SqlExecutor.RowBatchHandler handler,
                         RowsAt rowsAt) throws Exception {
        List<Field> fields = tableResult.getSchema().getFields();
        // 0행이어도 헤더는 산다.
        handler.onHeader(toColumnHeaders(fields));
        long total = tableResult.getTotalRows();
        handler.onTotalRows(total);
        long read = 0;
        List<Object[]> batch = new ArrayList<>(batchSize);
        for (FieldValueList row : tableResult.iterateAll()) {
            batch.add(toRow(row, fields));
            read++;
            if (batch.size() >= batchSize) {
                handler.onBatch(batch);
                batch = new ArrayList<>(batchSize);
                if (!handler.wantsMore() && skipRest(handler, total, read, fields, rowsAt)) {
                    return;
                }
            }
        }
        if (!batch.isEmpty()) {
            handler.onBatch(batch);
        }
    }

    // 남은 것이 마지막 표본보다 적으면 그냥 마저 읽는다 — 건너뛸 것이 없다.
    private static boolean skipRest(SqlExecutor.RowBatchHandler handler, long total, long read, List<Field> fields,
                                    RowsAt rowsAt) throws Exception {
        int tail = Math.max(0, handler.tailRows());
        if (total - read <= tail) {
            return false;
        }
        List<FieldValueList> last = tail == 0 ? List.of() : rowsAt.read(total - tail, tail);
        if (last == null || last.size() != tail) {
            return false;
        }
        List<Object[]> rows = new ArrayList<>(tail);
        for (FieldValueList row : last) {
            rows.add(toRow(row, fields));
        }
        handler.onRestSkipped(total, rows);
        log.info("BigQuery 결과 나머지 건너뜀 - 읽은 {}행 / 전체 {}행 (받는 쪽이 더 받지 않음)", read, total);
        return true;
    }

    private static Object[] toRow(FieldValueList row, List<Field> fields) {
        Object[] values = new Object[fields.size()];
        for (int i = 0; i < fields.size(); i++) {
            values[i] = convertFieldValue(row.get(i), fields.get(i));
        }
        return values;
    }

    // 결과는 job 의 임시 결과 테이블에 산다. job 없이 돈 질의(jobless)거나 그 테이블을 못 찾으면 null — 끝까지 흘린다.
    private static List<FieldValueList> lastRows(BigQuery bigQuery, TableResult tableResult, long startIndex, int size) {
        try {
            TableId table = destinationTable(bigQuery, tableResult);
            if (table == null) {
                return null;
            }
            TableResult page = bigQuery.listTableData(table, tableResult.getSchema(),
                    BigQuery.TableDataListOption.startIndex(startIndex),
                    BigQuery.TableDataListOption.pageSize(size));
            List<FieldValueList> out = new ArrayList<>(size);
            for (FieldValueList row : page.getValues()) {
                out.add(row);
                if (out.size() >= size) break;
            }
            return out;
        } catch (Exception e) {
            log.warn("BigQuery 결과의 마지막 행을 읽지 못함 — 끝까지 읽는다: {}", e.getMessage());
            return null;
        }
    }

    private static TableId destinationTable(BigQuery bigQuery, TableResult tableResult) {
        JobId jobId = tableResult.getJobId();
        Job job = jobId == null ? null : bigQuery.getJob(jobId);
        if (job == null || !(job.getConfiguration() instanceof QueryJobConfiguration query)) {
            return null;
        }
        return query.getDestinationTable();
    }

    private static List<ColumnHeader> toColumnHeaders(List<Field> fields) {
        List<ColumnHeader> columns = new ArrayList<>(fields.size());
        for (Field f : fields) {
            columns.add(toColumnHeader(f));
        }
        return columns;
    }

    /**
     * BigQuery {@code Field} → {@link ColumnHeader}. standard type + {@code mode} 를 1차 타입원으로 삼는다.
     * ⚠️ {@code Mode.REPEATED} 는 원소 타입과 무관하게 {@link ColumnType#LIST}, {@code STRUCT} 는
     * {@link ColumnType#STRUCT} — 이 둘을 무시하면 REPEATED INT64 가 {@code BIGINT} 헤더에 문자열 값을
     * 갖는 잠재 버그가 된다(nested 는 조인 키가 아니다). {@code NUMERIC}/{@code BIGNUMERIC} 은
     * precision/scale 을 verbatim 실어 {@code fromCarrier} 가 정수부 예산 규칙으로 접게 한다.
     */
    private static ColumnHeader toColumnHeader(Field field) {
        String name = field.getName();
        if (field.getMode() == Field.Mode.REPEATED) {
            return new ColumnHeader(name, ColumnType.LIST);
        }
        String stdType = field.getType().getStandardType().toString();
        switch (stdType) {
            case "NUMERIC":
                return new ColumnHeader(name, ColumnType.DECIMAL, 38, 9);
            case "BIGNUMERIC":
                return new ColumnHeader(name, ColumnType.DECIMAL, 76, 38);
            default:
                return new ColumnHeader(name, columnTypeOf(stdType));
        }
    }

    /** BigQuery 타입 이름(standard·legacy 철자) → {@link ColumnType}. 모르는 이름은 {@code VARCHAR}. */
    static ColumnType columnTypeOf(String typeName) {
        // PROXY 경로의 BIGQUERY 원문명 표(ProxyWireTypeResolver)도 이 함수로 만든다 — 표가 둘이면 같은
        // 컬럼이 직결이냐 PROXY 냐에 따라 다른 타입이 된다. SDK 는 타입 코드를 보고하지 않으므로 이
        // 매핑이 BigQuery 쪽의 유일한 정본이다.
        switch (typeName) {
            case "STRUCT":
            case "RECORD":
                return ColumnType.STRUCT;
            case "ARRAY":
                return ColumnType.LIST;
            case "INT64":
            case "INTEGER":
                return ColumnType.BIGINT;
            case "FLOAT64":
            case "FLOAT":
                return ColumnType.DOUBLE;
            case "NUMERIC":
            case "BIGNUMERIC":
                return ColumnType.DECIMAL;
            case "BOOL":
            case "BOOLEAN":
                return ColumnType.BOOLEAN;
            case "BYTES":
                return ColumnType.BLOB;
            case "DATE":
                return ColumnType.DATE;
            case "TIME":
                return ColumnType.TIME;
            case "DATETIME":
                return ColumnType.TIMESTAMP;
            case "TIMESTAMP":
                return ColumnType.TIMESTAMP_TZ;
            case "INTERVAL":
                return ColumnType.INTERVAL;
            case "JSON":
                return ColumnType.JSON;
            case "STRING":
            default:
                return ColumnType.VARCHAR;
        }
    }

    /**
     * BigQuery {@code FieldValue} → JVM scalar. <b>모든 소비처가 이 한 함수를 쓴다</b> —
     * 경로마다 값 정책이 갈리면 같은 컬럼이 경로에 따라 다른 값이 된다.
     */
    static Object convertFieldValue(FieldValue fieldValue, Field field) {
        if (fieldValue.isNull()) {
            return null;
        }
        if (field.getMode() == Field.Mode.REPEATED
                || "STRUCT".equals(field.getType().getStandardType().toString())) {
            // 배열/구조체는 키 조인 대상이 아님 — 텍스트로 보존.
            return String.valueOf(fieldValue.getValue());
        }
        String stdType = field.getType().getStandardType().toString();
        switch (stdType) {
            case "INT64":
            case "INTEGER":
                return fieldValue.getLongValue();
            case "FLOAT64":
            case "FLOAT":
                return fieldValue.getDoubleValue();
            case "NUMERIC":
            case "BIGNUMERIC":
                return fieldValue.getNumericValue();   // BigDecimal — 정밀도 보존
            case "BOOL":
            case "BOOLEAN":
                return fieldValue.getBooleanValue();
            case "BYTES":
                return fieldValue.getBytesValue();
            case "TIMESTAMP":
                // 함정: 원시 문자열은 ISO 가 아니라 에폭 초 숫자 텍스트("1.7E9")다 — 그대로 실으면 TIMESTAMPTZ cast 가
                // 못 읽는다. 순간(UTC)으로 바꿔 시간대가 적재까지 남게 한다.
                return OffsetDateTime.ofInstant(
                        Instant.EPOCH.plus(fieldValue.getTimestampValue(), ChronoUnit.MICROS), ZoneOffset.UTC);
            case "DATE":
            case "DATETIME":
            case "TIME":
                // ISO 문자열 — DuckDB 가 적재 시 컬럼 타입(DATE/TIME/TIMESTAMP)으로 cast.
                return fieldValue.getStringValue();
            // 소스 표기 문자열 — 적재 시 DuckDB 가 컬럼 타입(INTERVAL/JSON)으로 cast.
            case "INTERVAL":
            case "JSON":
            case "STRING":
                return fieldValue.getStringValue();
            default:
                return fieldValue.getValue();
        }
    }
}