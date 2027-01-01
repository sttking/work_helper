package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbTransport.Operation;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.util.CancelScope;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Salesforce DB Source 의 실행 경로 — REST API 로 SOQL 을 보내고({@code nextRecordsUrl} 로 page 를 잇는다), 객체 describe 로
 * 결과 컬럼의 타입을 정한다. 응답 JSON 에는 타입이 없어, 값 모양으로 타입을 짐작하지 않으려면 describe 가 유일한 타입원이다.
 *
 * <p>인증은 External Client App 의 OAuth 2.0 — Client Credentials(앱에 정한 실행 사용자 하나로) 또는 JWT bearer(정한 사용자
 * 하나로, 키 폴더의 개인 키로 서명). access token 은 메모리에만 두고, 만료로 거절되면 한 번 다시 받는다.
 */
@Component
@Slf4j
public class SalesforceService implements ConnectionPoolHolder {

    /** 한 판에 고정한다 — 판마다 응답 모양이 달라질 수 있다. {@code FIELDS()} 는 51.0 부터다. */
    static final String API_VERSION = "v62.0";

    private static final String DATA_PATH = "/services/data/" + API_VERSION;

    // describe 는 객체마다 API 호출 하나다 — org 의 일일 API 한도를 아끼려 잠시 들고, 새 field 가 늦게 보이는 값으로 그 시간을 산다.
    private static final Duration DESCRIBE_TTL = Duration.ofMinutes(15);

    // 금액·백분율을 double 로 읽으면 자릿수를 잃는다 — 소수는 BigDecimal 로 읽는다.
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));

    private final EgressHttpClient http;
    private final long readTimeoutMs;
    /** 키 폴더 안의 파일을 읽는 길 — 폴더 밖을 가리키면 거절한다. */
    private final Function<String, byte[]> keyFiles;
    private final Clock clock;
    /** federation 추출이 이 행 수를 넘으면 Bulk API 2.0 query 로 읽는다. 0 이하면 쓰지 않는다. */
    private final long bulkThresholdRows;

    // Bulk 결과 page 하나의 행 수 — page 를 힙에 통째로 읽으므로 크기를 묶는다.
    static final int BULK_PAGE_ROWS = 10_000;
    private static final long BULK_POLL_MAX_MS = 5_000;

    // 놓을 접속이 없다(HTTP) — 지문은 바뀐 주소·자격증명으로 token 과 describe 를 갈아 끼우기 위해 든다.
    private final ConnectionPoolCache<Session> sessions = new ConnectionPoolCache<>("Salesforce", session -> { });

    @Autowired
    public SalesforceService(EgressHttpClient http,
                             @Value("${app.db-pool.query-timeout-seconds:600}") int queryTimeoutSeconds,
                             @Value("${app.db-pool.salesforce-bulk-threshold-rows:20000}") long bulkThresholdRows) {
        this(http, queryTimeoutSeconds, DbSourceKeyFiles::read, Clock.systemUTC(), bulkThresholdRows);
    }

    SalesforceService(EgressHttpClient http, int queryTimeoutSeconds, Function<String, byte[]> keyFiles, Clock clock,
                      long bulkThresholdRows) {
        this.http = http;
        this.readTimeoutMs = (queryTimeoutSeconds > 0 ? queryTimeoutSeconds : 600) * 1000L;
        this.keyFiles = keyFiles;
        this.clock = clock;
        this.bulkThresholdRows = bulkThresholdRows;
    }

    @Override
    public ConnectionPoolCache<?> connectionPools() {
        return sessions;
    }

    public void evictCache(Long dbConnectionId) {
        sessions.evict(dbConnectionId);
    }

    private Session session(DbSource conn) {
        if (!conn.isActive()) {
            evictCache(conn.getId());
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return sessions.get(conn, Session::new);
    }

    // ── 진단 ─────────────────────────────────────────────────────────

    /**
     * token 을 받고 가장 가벼운 질의 하나를 왕복한다. 캐시 session 을 쓰지 않는다 — 저장 전 편집값(id 없음)도 재야 하고, 틀린
     * 자격증명이 캐시에 남으면 안 된다.
     */
    /** 붙으면 이 transport 가 하지 않는 일 중 따로 드러나는 자리가 없는 것(실행 시간 상한·취소)을 이유와 함께 돌려준다. */
    public List<String> testConnection(DbSource conn) {
        Session probe = new Session(conn);
        Page page = firstPage(probe, "SELECT Id FROM Organization LIMIT 1");
        log.info("Salesforce 연결 테스트 성공 - instance: {}, rows: {}", probe.base, page.totalSize());
        // 측정 실행은 Query Guard 가, Execute as 는 저장이 이유를 보인다. 상한·취소는 질문 중에 조용히 빠지므로 여기서 알린다.
        return List.of(
                "실행 시간 상한: " + DbTransport.SALESFORCE.support(Operation.STATEMENT_TIMEOUT).reason(),
                "취소: " + DbTransport.SALESFORCE.support(Operation.CANCEL).reason());
    }

    // ── 실행 ─────────────────────────────────────────────────────────

    // 문장을 받는 입구는 package-private 이다 — 바깥에서는 실행문 타입을 받는 SqlExecutor 를 지나야만 여기 온다.
    SqlResult execute(DbSource conn, String soql) {
        return execute(conn, soql, ResultRowCap.NONE);
    }

    /** 결과 행 상한은 첫 page 가 알린 전체 행 수로 판정한다 — 행을 모으기 전에. */
    SqlResult execute(DbSource conn, String soql, long rowCap) {
        Cursor cursor = open(conn, soql).cursor();
        ResultRowCap.check(rowCap, cursor.totalSize());
        List<Object[]> rows = new ArrayList<>();
        cursor.forEachRemaining(rows::add);
        return new SqlResult(cursor.columns(), rows);
    }

    /** 행 수 한도 없이 흘린다. 받는 쪽이 그만 받겠다고 하고 마지막 행을 원하지 않으면 남은 page 를 받지 않는다. */
    void streamAll(DbSource conn, String soql, int batchSize, SqlExecutor.RowBatchHandler handler) {
        drain(open(conn, soql).cursor(), batchSize, handler);
    }

    /**
     * 상한·offset 을 SOQL 에 덧붙이지 않고 읽다 멈춘다 — JDBC·BigQuery 와 같다. 덧붙이면 문장이 제 {@code LIMIT} 으로 끝날 때
     * 깨지고, SOQL 의 {@code OFFSET} 은 2000 이 상한이다.
     *
     * @return 한도에서 끊겼는지 — 한도 다음 행이 실제로 있는지로 판정한다
     */
    boolean streamBounded(DbSource conn, String soql, int maxRows, int offset, int batchSize,
                          SqlExecutor.RowBatchHandler handler) {
        Cursor cursor = open(conn, soql).cursor();
        try {
            handler.onHeader(cursor.columns());
            handler.onTotalRows(cursor.totalSize());
            int size = batchSize > 0 ? batchSize : 1000;
            List<Object[]> batch = new ArrayList<>(Math.min(Math.max(maxRows, 1), size));
            int skipped = 0;
            int written = 0;
            while (cursor.hasNext()) {
                Object[] row = cursor.next();
                if (skipped < offset) {
                    skipped++;
                    continue;
                }
                if (written >= maxRows) {
                    if (!batch.isEmpty()) {
                        handler.onBatch(batch);
                    }
                    return true;
                }
                batch.add(row);
                written++;
                if (batch.size() >= size) {
                    handler.onBatch(batch);
                    batch = new ArrayList<>(size);
                }
            }
            if (!batch.isEmpty()) {
                handler.onBatch(batch);
            }
            return false;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Salesforce 결과 처리 실패: " + e.getMessage(), e);
        }
    }

    /**
     * federation 추출의 2단계 읽기 — 첫 page 가 결과 전체 행 수({@code totalSize})를 알리므로 적재 한도를 넘을 것이 읽기 전에
     * 정해진다. 나머지 page 는 흘리는 동안에 받는다.
     *
     * <p>전체 행 수가 Bulk 문턱을 넘고 Bulk query 가 받는 모양이면 남은 행은 REST page(2,000행마다 API 호출 하나) 대신 Bulk API
     * 2.0 query job 으로 읽는다 — job 은 흘리기 시작할 때 만들므로, 넘칠 것이 확정돼 적재하지 않는 추출은 job 을 만들지 않는다.
     * 다 읽지 않고 멈추거나 중지되면 job 을 abort 한다.
     */
    FederationRead openFederationRead(DbSource conn, String soql) {
        Opened opened = open(conn, soql);
        Rows cursor = bulkThresholdRows > 0 && opened.cursor().totalSize() > bulkThresholdRows
                && opened.plan().bulkQueryable()
                ? new BulkRows(opened.session(), soql, opened.cursor().columns(), opened.outputs(),
                        opened.cursor().totalSize())
                : opened.cursor();
        return new FederationRead() {
            @Override
            public List<ColumnHeader> columns() {
                return cursor.columns();
            }

            @Override
            public long totalRows() {
                return cursor.totalSize();
            }

            @Override
            public long streamTo(int batchSize, FederationSliceSink sink) {
                int size = batchSize > 0 ? batchSize : 1000;
                try {
                    sink.open(cursor.columns());
                    long streamed = 0;
                    List<Object[]> chunk = new ArrayList<>(size);
                    while (cursor.hasNext()) {
                        chunk.add(cursor.next());
                        streamed++;
                        if (chunk.size() >= size) {
                            sink.accept(chunk);
                            chunk = new ArrayList<>(size);
                        }
                    }
                    if (!chunk.isEmpty()) {
                        sink.accept(chunk);
                    }
                    if (streamed != cursor.totalSize()) {
                        log.warn("[federation] Salesforce 보고 행 수 ≠ 실제 흘린 행 수 - reported={}, streamed={}"
                                + " — 적재 한도 판정이 보고 값에 기대고 있다", cursor.totalSize(), streamed);
                    }
                    return streamed;
                } catch (SQLException e) {
                    throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                            "Salesforce federation 적재 실패: " + e.getMessage(), e);
                } finally {
                    cursor.abandon();
                }
            }

            @Override
            public void drainTo(int batchSize, SqlExecutor.RowBatchHandler handler) {
                drain(cursor, batchSize, handler);
            }
        };
    }

    private void drain(Rows cursor, int batchSize, SqlExecutor.RowBatchHandler handler) {
        int size = batchSize > 0 ? batchSize : 1000;
        try (Rows rows = cursor) {
            handler.onHeader(cursor.columns());
            handler.onTotalRows(cursor.totalSize());
            long read = 0;
            List<Object[]> batch = new ArrayList<>(size);
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                read++;
                if (batch.size() >= size) {
                    handler.onBatch(batch);
                    batch = new ArrayList<>(size);
                    // 마지막 행을 따로 집어 올 API 가 없다 — 그것을 원하면 끝까지 읽는다.
                    if (!handler.wantsMore() && handler.tailRows() <= 0 && read < cursor.totalSize()) {
                        handler.onRestSkipped(cursor.totalSize(), List.of());
                        log.info("Salesforce 결과 나머지 건너뜀 - 읽은 {}행 / 전체 {}행", read, cursor.totalSize());
                        return;
                    }
                }
            }
            if (!batch.isEmpty()) {
                handler.onBatch(batch);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Salesforce 결과 처리 실패: " + e.getMessage(), e);
        }
    }

    private record Opened(Session session, SoqlShape.Plan plan, List<SoqlShape.Output> outputs, Cursor cursor) {
    }

    private Opened open(DbSource conn, String soql) {
        // session 확보는 문장 실패 밖이다 — 비활성·자격증명 실패는 고칠 문장이 없는 연결의 문제다.
        Session session = session(conn);
        SoqlShape.Plan plan = SoqlShape.plan(soql);
        Page first = firstPage(session, soql);
        List<SoqlShape.Output> outputs = plan.outputs(name -> describe(session, name));
        return new Opened(session, plan, outputs, new Cursor(session, first, outputs, plan.countOnly()));
    }

    // ── introspection ────────────────────────────────────────────────

    /** SOQL 로 읽을 수 있는 객체 — describeGlobal 한 번이다. */
    public List<SObjectSummary> listObjects(DbSource conn) {
        Session session = session(conn);
        JsonNode body = get(session, DATA_PATH + "/sobjects");
        List<SObjectSummary> objects = new ArrayList<>();
        for (JsonNode node : body.path("sobjects")) {
            if (node.path("queryable").asBoolean(false)) {
                objects.add(new SObjectSummary(node.path("name").asText(), textOrNull(node.path("label")),
                        node.path("custom").asBoolean(false)));
            }
        }
        return objects;
    }

    public SObjectDescribe describe(DbSource conn, String objectName) {
        return describe(session(conn), objectName);
    }

    private SObjectDescribe describe(Session session, String objectName) {
        String key = objectName.toLowerCase(Locale.ROOT);
        Session.Cached cached = session.describes.get(key);
        if (cached != null && cached.fetchedAt().plus(DESCRIBE_TTL).isAfter(Instant.now())) {
            return cached.describe();
        }
        JsonNode body = get(session, DATA_PATH + "/sobjects/" + encodePath(objectName) + "/describe");
        List<SObjectField> fields = new ArrayList<>();
        for (JsonNode f : body.path("fields")) {
            List<String> referenceTo = new ArrayList<>();
            f.path("referenceTo").forEach(r -> referenceTo.add(r.asText()));
            fields.add(new SObjectField(f.path("name").asText(), f.path("type").asText(),
                    textOrNull(f.path("label")), f.path("custom").asBoolean(false), f.path("nillable").asBoolean(true),
                    textOrNull(f.path("relationshipName")), List.copyOf(referenceTo),
                    f.path("cascadeDelete").asBoolean(false),
                    f.path("precision").asInt(0), f.path("scale").asInt(0), f.path("length").asInt(0)));
        }
        SObjectDescribe describe = new SObjectDescribe(body.path("name").asText(objectName),
                textOrNull(body.path("label")), List.copyOf(fields));
        session.describes.put(key, new Session.Cached(describe, Instant.now()));
        return describe;
    }

    public record SObjectSummary(String name, String label, boolean custom) {}

    /**
     * {@code relationshipName} 은 reference field 일 때만 있다 — 부모의 field 를 그 이름으로 짚는다({@code Account.Name}).
     * {@code masterDetail} 은 부모가 지워지면 함께 지워지는 관계(describe 의 cascadeDelete)다. 아니면 lookup 이다.
     */
    public record SObjectField(String name, String type, String label, boolean custom, boolean nillable,
                               String relationshipName, List<String> referenceTo, boolean masterDetail, int precision,
                               int scale, int length) {}

    public record SObjectDescribe(String name, String label, List<SObjectField> fields) {

        SObjectField field(String name) {
            return fields.stream().filter(f -> f.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        }

        SObjectField relationship(String relationshipName) {
            return fields.stream().filter(f -> relationshipName.equalsIgnoreCase(f.relationshipName()))
                    .findFirst().orElse(null);
        }
    }

    /** describe 의 field 타입 → 소스 타입 — 실행 결과의 헤더와 introspection 이 같은 표를 쓴다. */
    public static ColumnType columnTypeOf(String salesforceType) {
        return SoqlShape.columnTypeOf(salesforceType);
    }

    // ── REST ─────────────────────────────────────────────────────────

    record Page(long totalSize, String nextRecordsUrl, JsonNode records) {}

    private Page firstPage(Session session, String soql) {
        return page(get(session, DATA_PATH + "/query?q=" + URLEncoder.encode(soql, StandardCharsets.UTF_8)));
    }

    private Page nextPage(Session session, String nextRecordsUrl) {
        // 응답이 준 주소라도 이 instance 의 query 경로만 따른다 — 다른 곳으로 token 을 실어 보내지 않는다.
        if (!nextRecordsUrl.startsWith("/services/data/") || nextRecordsUrl.contains("..")) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "Salesforce 가 알 수 없는 다음 page 주소를 돌려주었습니다");
        }
        return page(get(session, nextRecordsUrl));
    }

    private static Page page(JsonNode body) {
        String next = body.path("done").asBoolean(true) ? null : textOrNull(body.path("nextRecordsUrl"));
        return new Page(body.path("totalSize").asLong(0), next, body.path("records"));
    }

    private JsonNode get(Session session, String path) {
        return authorized(session, token -> {
            String body;
            try (CancelScope.Registration onCancel = StatementCancelBinding.interruptOnCancel()) {
                body = http.getJson(EgressTarget.PUBLIC, session.base + path, bearer(token), readTimeoutMs);
            }
            return JSON.readTree(body);
        });
    }

    @FunctionalInterface
    private interface TokenCall<T> {
        T call(String token) throws IOException;
    }

    private static Map<String, String> bearer(String token) {
        return Map.of("Authorization", "Bearer " + token);
    }

    /** token 이 만료됐거나 앱 설정에서 회수됐으면(401) 한 번만 다시 받는다. 다시 거절되면 자격증명의 문제다. */
    private <T> T authorized(Session session, TokenCall<T> call) {
        String token = session.token(this);
        try {
            return call.call(token);
        } catch (EgressHttpException e) {
            if (e.statusCode() != 401) {
                throw mapApiFailure(e);
            }
            session.invalidate(token);
            try {
                return call.call(session.token(this));
            } catch (EgressHttpException again) {
                throw mapApiFailure(again);
            } catch (IOException again) {
                throw unreachable(session, again);
            }
        } catch (IOException e) {
            throw unreachable(session, e);
        }
    }

    // 2xx 가 아니면 getJson 처럼 상태를 실은 예외로 바꾼다 — 바이트 호출은 상태 판정을 호출자에게 맡긴다.
    private static HttpResponse<byte[]> ok(HttpResponse<byte[]> response) throws EgressHttpException {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return response;
        }
        String body = new String(response.body() == null ? new byte[0] : response.body(), StandardCharsets.UTF_8);
        throw new EgressHttpException(status, "HTTP " + status, body);
    }

    /**
     * 사용자 이름이 있으면 JWT bearer(그 사용자로, 키 폴더의 개인 키로 서명), 없으면 client credentials(앱에 정한 실행 사용자로)다.
     */
    private String fetchToken(Session session) {
        if (session.clientId == null || session.secret == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, session.username == null
                    ? "Salesforce 연결에는 External Client App 의 client id 와 client secret 이 필요합니다"
                    : "Salesforce JWT bearer 연결에는 consumer key 와 DB Source 키 폴더의 개인 키 파일 이름이 필요합니다");
        }
        Map<String, String> form = new LinkedHashMap<>();
        if (session.username == null) {
            form.put("grant_type", "client_credentials");
            form.put("client_id", session.clientId);
            form.put("client_secret", session.secret);
        } else {
            PrivateKey key = SalesforceJwt.privateKey(keyFiles.apply(session.secret));
            form.put("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
            form.put("assertion", SalesforceJwt.assertion(session.clientId, session.username,
                    SalesforceJwt.audience(session.base), key, clock.instant()));
        }
        try {
            String body = http.postForm(EgressTarget.PUBLIC, session.base + "/services/oauth2/token", form, Map.of(),
                    readTimeoutMs);
            String token = textOrNull(JSON.readTree(body).path("access_token"));
            if (token == null) {
                throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                        "Salesforce token 응답에 access_token 이 없습니다");
            }
            return token;
        } catch (EgressHttpException e) {
            JsonNode error = parseOrNull(e.body());
            String code = error == null ? null : textOrNull(error.path("error"));
            String description = error == null ? null : textOrNull(error.path("error_description"));
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "Salesforce 인증 실패(HTTP " + e.statusCode() + ")"
                            + (code == null ? "" : ": " + code + (description == null ? "" : " — " + description))
                            + (session.username == null
                                    ? " — External Client App 의 client credentials flow 사용 여부·실행 사용자·client id·secret 을 확인하세요"
                                    : " — External Client App 의 JWT bearer 사용 여부·올린 인증서·사용자 사전 승인·consumer key 를 확인하세요"),
                    e);
        } catch (IOException e) {
            throw unreachable(session, e);
        }
    }

    /**
     * 400 은 문장의 문제다(문법·없는 field·잘못된 연산자) — 호출자가 문장을 고칠 유일한 단서라 Salesforce 의 문구를 그대로 싣는다.
     * 그 밖은 연결·한도의 문제다.
     */
    static BusinessException mapApiFailure(EgressHttpException e) {
        JsonNode first = firstError(e);
        String code = first == null ? null : textOrNull(first.path("errorCode"));
        String message = first == null ? null : textOrNull(first.path("message"));
        String detail = (code == null ? "" : code + ": ") + (message == null ? "HTTP " + e.statusCode() : message.strip());
        if (e.statusCode() == 400) {
            return new StatementRefusedException("Salesforce 가 질의를 거절했습니다 — " + detail, e);
        }
        if (e.statusCode() == 401) {
            return new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "Salesforce 인증이 거절되었습니다 — " + detail, e);
        }
        if ("REQUEST_LIMIT_EXCEEDED".equals(code)) {
            return new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                    "Salesforce org 의 API 한도에 닿았습니다 — " + detail, e);
        }
        return new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                "Salesforce 호출 실패(HTTP " + e.statusCode() + ") — " + detail, e);
    }

    private static JsonNode firstError(EgressHttpException e) {
        JsonNode error = parseOrNull(e.body());
        return error != null && error.isArray() && !error.isEmpty() ? error.get(0) : error;
    }

    /**
     * 이 예외 하나가(cause 는 보지 않는다) Salesforce 가 질의를 오래 돈다고 끊었다는 답인가 — 문장 거절과 같은 400 으로 오고
     * errorCode 로만 갈린다. 이 transport 는 실행 상한을 직접 걸 수 없어 이 답이 느린 문장의 주된 증거다.
     */
    public static boolean cutForTime(Throwable t) {
        if (!(t instanceof EgressHttpException http) || http.statusCode() != 400) {
            return false;
        }
        JsonNode first = firstError(http);
        return first != null && "QUERY_TIMEOUT".equals(textOrNull(first.path("errorCode")));
    }

    private static BusinessException unreachable(Session session, IOException e) {
        if (StatementCancelBinding.cancelled()) {
            return new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "Salesforce 질의가 중단되었습니다.", e);
        }
        return new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                "Salesforce(" + session.base + ")에 닿지 못했습니다: " + e.getMessage(), e);
    }

    private static JsonNode parseOrNull(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() || node.asText().isEmpty() ? null : node.asText();
    }

    private static String encodePath(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * instance 주소 — 칸에 scheme 을 쓰지 않았으면 https 다. 끝의 {@code /} 는 뗀다.
     */
    static String baseUrl(String host) {
        String value = host == null ? "" : host.strip();
        if (value.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Salesforce 연결에는 instance 주소(예: https://example.my.salesforce.com)가 필요합니다");
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value.contains("://") ? value : "https://" + value;
    }

    // ── session ──────────────────────────────────────────────────────

    static final class Session {
        final String base;
        final String clientId;
        /** client credentials 면 client secret, JWT bearer 면 키 폴더의 개인 키 파일 이름. */
        final String secret;
        /** JWT bearer 의 sub — 없으면 client credentials 다. */
        final String username;
        final Map<String, Cached> describes = new ConcurrentHashMap<>();
        private volatile String accessToken;

        record Cached(SObjectDescribe describe, Instant fetchedAt) {}

        Session(DbSource conn) {
            this.base = baseUrl(conn.getHost());
            this.clientId = blankToNull(conn.getDbUserId());
            this.secret = blankToNull(conn.getDbUserPw());
            this.username = blankToNull(conn.getDatabaseName());
        }

        synchronized String token(SalesforceService service) {
            if (accessToken == null) {
                accessToken = service.fetchToken(this);
            }
            return accessToken;
        }

        synchronized void invalidate(String rejected) {
            if (rejected.equals(accessToken)) {
                accessToken = null;
            }
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value.strip();
        }
    }

    // ── 결과 ─────────────────────────────────────────────────────────

    /** 결과 행을 하나씩 — 힙에는 page 하나만 있다. 다 읽기 전에 그만두면 {@link #abandon} 한다. */
    private interface Rows extends Iterator<Object[]>, AutoCloseable {

        List<ColumnHeader> columns();

        long totalSize();

        /** 남은 행을 받지 않는다 — 서버 쪽에 도는 일이 있으면 끊는다. 여러 번 불러도 된다. */
        void abandon();

        @Override
        default void close() {
            abandon();
        }
    }

    /** REST query 결과 — 다음 page 는 {@code nextRecordsUrl} 로 받는다. 남은 page 를 안 받으면 끝이라 abandon 할 것이 없다. */
    private final class Cursor implements Rows {
        private final Session session;
        private final List<SoqlShape.Output> outputs;
        private final List<ColumnHeader> columns;
        private final long totalSize;
        private final boolean countOnly;
        private Page page;
        private int index;
        private boolean countEmitted;

        Cursor(Session session, Page first, List<SoqlShape.Output> outputs, boolean countOnly) {
            this.session = session;
            this.page = first;
            this.outputs = outputs;
            this.columns = outputs.stream().map(SoqlShape.Output::header).toList();
            this.totalSize = countOnly ? 1 : first.totalSize();
            this.countOnly = countOnly;
        }

        @Override
        public List<ColumnHeader> columns() {
            return columns;
        }

        @Override
        public long totalSize() {
            return totalSize;
        }

        @Override
        public void abandon() {
        }

        @Override
        public boolean hasNext() {
            if (countOnly) {
                return !countEmitted;
            }
            while (index >= page.records().size()) {
                if (page.nextRecordsUrl() == null) {
                    return false;
                }
                page = nextPage(session, page.nextRecordsUrl());
                index = 0;
            }
            return true;
        }

        @Override
        public Object[] next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (countOnly) {
                // COUNT() 는 행이 아니라 totalSize 로 답한다.
                countEmitted = true;
                return new Object[]{page.totalSize()};
            }
            JsonNode record = page.records().get(index++);
            Object[] row = new Object[outputs.size()];
            for (int i = 0; i < row.length; i++) {
                row[i] = outputs.get(i).read(record);
            }
            return row;
        }
    }

    /**
     * Bulk API 2.0 query job 의 결과 — 첫 {@link #hasNext} 에 job 을 만들고 끝나기를 기다린 뒤, 결과를 locator page 로 받는다.
     * 결과는 CSV 라 값은 describe 의 타입으로 읽는다. 중지되거나 다 읽기 전에 그만두면 job 을 abort 한다 — 그래야 Salesforce 가
     * 남은 결과를 만들지 않는다.
     */
    private final class BulkRows implements Rows {
        private final Session session;
        private final String soql;
        private final List<ColumnHeader> columns;
        private final List<SoqlShape.Output> outputs;
        private final long totalSize;
        private String jobId;
        private String locator;
        private boolean lastPage;
        // 중지를 부른 스레드와 읽는 스레드가 함께 본다 — job 은 한 번만 끝낸다(다 읽었거나, abort 했거나).
        private final AtomicBoolean ended = new AtomicBoolean();
        private List<Object[]> page = List.of();
        private int index;
        private CancelScope.Registration onCancel;

        BulkRows(Session session, String soql, List<ColumnHeader> columns, List<SoqlShape.Output> outputs,
                 long totalSize) {
            this.session = session;
            this.soql = soql;
            this.columns = columns;
            this.outputs = outputs;
            this.totalSize = totalSize;
        }

        @Override
        public List<ColumnHeader> columns() {
            return columns;
        }

        @Override
        public long totalSize() {
            return totalSize;
        }

        @Override
        public boolean hasNext() {
            if (jobId == null) {
                start();
            }
            while (index >= page.size()) {
                if (lastPage) {
                    finish();
                    return false;
                }
                readPage();
            }
            return true;
        }

        @Override
        public Object[] next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return page.get(index++);
        }

        @Override
        public void abandon() {
            if (jobId != null) {
                abort();
            }
            closeCancel();
        }

        private void start() {
            ObjectNode body = JSON.createObjectNode().put("operation", "query").put("query", soql)
                    .put("contentType", "CSV").put("columnDelimiter", "COMMA").put("lineEnding", "LF");
            JsonNode created = authorized(session, token -> JSON.readTree(http.postJson(EgressTarget.PUBLIC,
                    session.base + DATA_PATH + "/jobs/query", body.toString(), bearer(token), readTimeoutMs)));
            String id = textOrNull(created.path("id"));
            if (id == null || !JOB_ID.matcher(id).matches()) {
                throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                        "Salesforce 가 Bulk query job id 를 돌려주지 않았습니다");
            }
            jobId = id;
            log.info("Salesforce Bulk query 시작 - job: {}, rows: {}", jobId, totalSize);
            // 다른 스레드가 부른다 — 기다리는 스레드는 다음 상태 조회에서 Aborted 를 보고 멈춘다.
            onCancel = StatementCancelBinding.register(this::abort);
            awaitComplete();
        }

        private void awaitComplete() {
            long delay = 500;
            while (true) {
                JsonNode job = get(session, DATA_PATH + "/jobs/query/" + jobId);
                String state = job.path("state").asText("");
                switch (state) {
                    case "JobComplete" -> {
                        return;
                    }
                    case "Failed", "Aborted" -> {
                        ended.set(true);
                        closeCancel();
                        String reason = textOrNull(job.path("errorMessage"));
                        if ("Aborted".equals(state)) {
                            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                                    "Salesforce Bulk query 가 중지되었습니다.");
                        }
                        throw new StatementRefusedException("Salesforce 가 Bulk query 를 거절했습니다 — "
                                + (reason == null ? state : reason), null);
                    }
                    default -> {
                        try {
                            Thread.sleep(delay);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            abandon();
                            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                                    "Salesforce Bulk query 를 기다리다 중단되었습니다.", e);
                        }
                        delay = Math.min(delay * 2, BULK_POLL_MAX_MS);
                    }
                }
            }
        }

        private void readPage() {
            String query = "?maxRecords=" + BULK_PAGE_ROWS
                    + (locator == null ? "" : "&locator=" + URLEncoder.encode(locator, StandardCharsets.UTF_8));
            HttpResponse<byte[]> response = authorized(session, token -> {
                Map<String, String> headers = new LinkedHashMap<>(bearer(token));
                headers.put("Accept", "text/csv");
                try (CancelScope.Registration interrupt = StatementCancelBinding.interruptOnCancel()) {
                    return ok(http.sendBytes(EgressTarget.PUBLIC, "GET",
                            session.base + DATA_PATH + "/jobs/query/" + jobId + "/results" + query, null, headers,
                            readTimeoutMs));
                }
            });
            String next = response.headers().firstValue("Sforce-Locator").orElse("null");
            lastPage = next.isBlank() || "null".equals(next);
            locator = lastPage ? null : next;
            page = rows(CsvRecords.parse(new String(response.body(), StandardCharsets.UTF_8)));
            index = 0;
        }

        // 첫 레코드는 머리줄이다 — 열은 SELECT 에 쓴 경로 이름으로 찾고, 못 찾으면 SELECT 순서로 둔다.
        private List<Object[]> rows(List<List<String>> records) {
            if (records.isEmpty()) {
                return List.of();
            }
            List<String> header = records.get(0);
            int[] at = new int[outputs.size()];
            for (int i = 0; i < outputs.size(); i++) {
                String name = String.join(".", outputs.get(i).key());
                at[i] = i;
                for (int h = 0; h < header.size(); h++) {
                    if (header.get(h).equalsIgnoreCase(name)) {
                        at[i] = h;
                        break;
                    }
                }
            }
            List<Object[]> out = new ArrayList<>(records.size() - 1);
            for (List<String> record : records.subList(1, records.size())) {
                Object[] row = new Object[outputs.size()];
                for (int i = 0; i < row.length; i++) {
                    row[i] = at[i] < record.size()
                            ? SoqlShape.convertText(record.get(at[i]), outputs.get(i).header().type()) : null;
                }
                out.add(row);
            }
            return out;
        }

        private void finish() {
            ended.set(true);
            closeCancel();
        }

        private void closeCancel() {
            if (onCancel != null) {
                onCancel.close();
                onCancel = null;
            }
        }

        // 실패해도 던지지 않는다 — 버리는 길이라 그 실패가 원래 결과를 덮으면 안 된다.
        private void abort() {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            try {
                authorized(session, token -> {
                    Map<String, String> headers = new LinkedHashMap<>(bearer(token));
                    headers.put("Content-Type", "application/json");
                    return ok(http.sendBytes(EgressTarget.PUBLIC, "PATCH",
                            session.base + DATA_PATH + "/jobs/query/" + jobId,
                            "{\"state\":\"Aborted\"}".getBytes(StandardCharsets.UTF_8), headers, readTimeoutMs));
                });
                log.info("Salesforce Bulk query abort - job: {}", jobId);
            } catch (RuntimeException e) {
                log.warn("Salesforce Bulk query 를 abort 하지 못했다 - job: {}: {}", jobId, e.getMessage());
            }
        }
    }

    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z0-9]{15,18}");
}
