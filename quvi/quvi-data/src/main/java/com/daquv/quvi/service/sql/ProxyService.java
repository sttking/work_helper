package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.client.egress.EndpointCandidates;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.CancelScope;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PROXY transport — 고객사 gateway(Variant A) 로 SQL·EXPLAIN·introspection 을 위임한다.
 *
 * <p><b>새 wire 만 읽는다(하드 컷오버 — tolerant reader 금지).</b> 응답 형태가 어긋나면 관용적으로
 * 넘기지 않고 거부하거나 warn 을 남긴다 — 조용히 받아주면 gateway 계약 위반이 관측되지 않는다.
 * 유일한 예외가 introspection 의 레거시 fallback 이고, 그 범위한정은
 * {@link LegacySchemaResponseAdapter} 에 적혀 있다.
 */
@Service
@Slf4j
public class ProxyService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** Variant A 기능별 엔드포인트 suffix (base URL 뒤에 붙는다). */
    private static final String SQL_PATH = "/sql";
    private static final String EXPLAIN_PATH = "/explain";
    private static final String ENCRYPT_PATH = "/encrypt";

    // offset 이 없는 TIMESTAMP_TZ 값(날짜만, JDBC Timestamp.toString() 형태)은 UTC 로 읽는다 —
    // BigQuery·Databricks TIMESTAMP 처럼 TZ 없이 오는 instant 의 기준이 UTC 다. offset 이 있으면 그대로 쓴다.
    private static final DateTimeFormatter OFFSET_DATE_TIME_UTC_DEFAULT = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .optionalStart()
            .parseLenient()
            .appendOffsetId()
            .parseStrict()
            .optionalEnd()
            .parseDefaulting(ChronoField.OFFSET_SECONDS, 0)
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    private final EgressHttpClient egress;
    private final LegacySchemaResponseAdapter legacySchemaResponseAdapter;
    private final long responseTimeoutMs;

    public ProxyService(EgressHttpClient egress, LegacySchemaResponseAdapter legacySchemaResponseAdapter,
                        @Value("${app.proxy.response-timeout-ms:300000}") long responseTimeoutMs) {
        this.egress = egress;
        this.legacySchemaResponseAdapter = legacySchemaResponseAdapter;
        this.responseTimeoutMs = responseTimeoutMs;
    }

    // 문장을 받는 입구는 package-private 이다 — 바깥에서는 실행문 타입을 받는 SqlExecutor 를 지나야만 여기 온다.
    SqlResult executeQuery(DbSource connection, String sql, String workflowId, String userId) {
        return executeQuery(connection, sql, workflowId, userId, null);
    }

    /**
     * @param params 요청 {@code params} 에 그대로 싣는다(현재 키는 {@code decrypt} 하나). 대상이 없으면
     *               null 로 보낸다 — 빈 객체를 보내면 이 계약을 모르는 게이트웨이가 키를 해석하려 든다
     */
    SqlResult executeQuery(DbSource connection, String sql, String workflowId, String userId,
                           Map<String, Object> params) {
        // URL 은 DB Proxy 내부 주소라 질의마다 INFO 로 남기지 않는다 — 실패 경로(WARN·예외)가 URL 을 싣는다.
        log.info("Executing SQL via proxy - connection={}, workflow={}, user={}", connection.getId(), workflowId, userId);

        ProxySqlRequest request = ProxySqlRequest.builder()
                .sql(sql)
                .workflowId(workflowId)
                .userId(userId)
                .params(params)
                .build();
        return postAndParse(connection, SQL_PATH, request, true);
    }

    /**
     * 연결 진단용 왕복 — {@link #executeQuery} 와 달리 비활성 DB Source 도 거절하지 않는다. 그 대신 문장을
     * 받지 않는다: 보내는 것은 dialect 별 probe 뿐이라, 이 입구로 다른 문장이 나갈 길이 없다.
     */
    SqlResult probe(DbSource connection, String userId) {
        // gateway 는 SQL 을 backend 에 그대로 넘긴다 — 직결과 같은 dialect 별 probe 여야 Oracle 계열·Db2 뒤
        // gateway 가 FROM 없는 SELECT 문법 오류로 실패하지 않는다.
        ProxySqlRequest request = ProxySqlRequest.builder()
                .sql(JdbcDialectConfig.probeQuery(connection.getDbType()))
                .userId(userId)
                .build();
        return postAndParse(connection, SQL_PATH, request, false);
    }

    /**
     * 커스텀 API 로 실행 계획(plan)을 조회하고 결과를 {@link SqlResult} 캐리어로 반환합니다
     * plan 을 뽑을 SQL 은 {@code sql} 이 아니라 {@code explain} 필드로 싣는다 —
     * gateway 가 자기 dialect 의 EXPLAIN 을 돌려 <b>plan 행</b>을 캐리어로 반환하며, 호출 측(predict-timeout
     * / Query Guard execute)이 dialect 별로 파싱한다.
     */
    SqlResult explainQuery(DbSource connection, String sql, String workflowId, String userId) {
        log.info("Explaining SQL via proxy - connection={}, workflow={}, user={}", connection.getId(), workflowId, userId);

        ProxyExplainRequest request = ProxyExplainRequest.builder()
                .explain(sql)
                .workflowId(workflowId)
                .userId(userId)
                .build();
        return postAndParse(connection, EXPLAIN_PATH, request, true);
    }

    /**
     * Pipeline 의 암호화해 싣는 칸 — 값들을 gateway 가 {@code keyName} 으로 암호화해 같은 차례로 돌려준다(PX-C15). 문장을 받지 않으니
     * 이 입구로 SQL 이 나갈 길은 없다.
     *
     * @return {@code values} 와 같은 길이·차례의 암호문. null 값의 자리는 null
     */
    public List<String> encryptValues(DbSource gateway, String keyName, List<String> values, String workflowId,
                                      String userId) {
        log.info("Encrypting values via proxy - connection={}, workflow={}, count={}", gateway.getId(), workflowId,
                values.size());
        ProxyEncryptRequest request = ProxyEncryptRequest.builder()
                .keyName(keyName)
                .values(values)
                .workflowId(workflowId)
                .userId(userId)
                .build();
        SqlResult result = postAndParse(gateway, ENCRYPT_PATH, request, true);
        String url = primaryOf(baseUrls(gateway)) + ENCRYPT_PATH;
        if (result.columns().size() != 1) {
            throw upstreamFault("프록시 /encrypt 응답의 컬럼 수가 " + result.columns().size() + "입니다 - 1이어야 합니다.", url, null);
        }
        if (result.rows().size() != values.size()) {
            throw upstreamFault("프록시 /encrypt 응답의 행 수(" + result.rows().size() + ")가 보낸 값 수(" + values.size()
                    + ")와 다릅니다.", url, null);
        }
        List<String> out = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            Object cell = result.rows().get(i)[0];
            if (cell != null && !(cell instanceof String)) {
                throw upstreamFault("프록시 /encrypt 응답의 " + (i + 1) + "번째 값이 글이 아닙니다.", url, null);
            }
            // 받아 주면 Pipeline 이 원래 값을 null 로 덮어 싣고도 성공한다.
            if (cell == null && values.get(i) != null) {
                throw upstreamFault("프록시 /encrypt 응답의 " + (i + 1) + "번째 값이 비어 있습니다 - 보낸 값은 null 이 아닙니다.", url, null);
            }
            out.add(values.get(i) == null ? null : (String) cell);
        }
        return out;
    }

    /**
     * {@code /schema} REST 엔드포인트(GET)로 스키마 introspection 을 위임하고 결과 행을
     * {@code List<Map>}(필드명 → 값, 키 소문자 정규화)로 반환합니다.
     * dialect 는 gateway 내부에 고정되어 quvi-data 는 introspection SQL 을 생성하지 않는다.
     *
     * <p>레거시 {@code {success, message, data}} 포맷을 한시 수용하는 것이 이 클래스의 유일한
     * tolerant 지점이다(의도된 비대칭).
     *
     * @param path {@code /schema} 로 시작하는 쿼리스트링 포함 상대 경로 (예: {@code /schema/tables?schema=dbo})
     */
    public List<Map<String, Object>> fetchSchema(DbSource connection, String path) {
        List<String> bases = baseUrls(connection);
        String url = primaryOf(bases) + path;
        log.info("Fetching schema via proxy - connection={}", connection.getId());

        String body;
        try {
            body = EndpointHealth.shared().call(bases, EgressTarget.CUSTOMER_BOUNDARY, base ->
                    egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, base + path, authHeaders(connection), responseTimeoutMs));
        } catch (IOException e) {
            throw upstreamFault("프록시 introspection 호출 실패: " + e.getMessage(), url, e);
        }

        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (IOException e) {
            throw upstreamFault("프록시 introspection 응답 파싱 실패: " + e.getMessage(), url, e);
        }
        if (root == null || root.isNull()) {
            throw upstreamFault("Proxy returned null response", url, null);
        }

        // legacy: v3.0 {success, message, data} — 격리 어댑터(sunset 시 이 fallback + 클래스 삭제). canonical 의 키(columns·error)가
        // 하나도 없을 때만 legacy 다 — columns 유무로만 가르면 canonical 실패 {success:false, error} 가 legacy 로 읽혀 error 를 잃는다.
        if (!root.has("columns") && !root.has("error") && (root.has("data") || root.has("message"))) {
            return legacySchemaResponseAdapter.readRows(root, url, raw -> queryFailure(raw, url, connection));
        }
        // canonical: 새 캐리어(columns 헤더 + positional rows)
        if (!root.path("success").asBoolean(false)) {
            throw queryFailure(root.path("error").asText(null), url, connection);
        }
        // 성공인데 columns 가 없으면 계약 위반이다 — 빈 목록으로 넘기면 introspection 이 "테이블 0개"로 보인다.
        if (!root.has("columns")) {
            throw upstreamFault("프록시 introspection 응답에 columns/data 가 없습니다", url, null);
        }
        return carrierRowsToMaps(root);
    }

    /** POST(sql|explain 요청) → 캐리어 파싱 공통 경로. */
    private SqlResult postAndParse(DbSource connection, String path, Object request, boolean refuseInactive) {
        List<String> bases = baseUrls(connection, refuseInactive);
        String url = primaryOf(bases) + path;
        ProxySqlResponse response;
        try {
            String reqJson = MAPPER.writeValueAsString(request);
            String respBody;
            // 중지는 gateway 응답 대기를 그 자리에서 깨운다 — 문장을 끊을 손잡이가 없어 응답 시간 상한까지 스레드·소켓을 문다.
            try (CancelScope.Registration onCancel = StatementCancelBinding.interruptOnCancel()) {
                respBody = EndpointHealth.shared().call(bases, EgressTarget.CUSTOMER_BOUNDARY, base ->
                        egress.postJson(EgressTarget.CUSTOMER_BOUNDARY, base + path, reqJson, authHeaders(connection), responseTimeoutMs));
            }
            response = MAPPER.readValue(respBody, ProxySqlResponse.class);
        } catch (IOException e) {
            throw upstreamFault("프록시 호출 실패: " + e.getMessage(), url, e);
        }

        if (response == null) {
            throw new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, "Proxy returned null response");
        }
        if (!response.isSuccess()) {
            throw queryFailure(response.getError(), url, connection);
        }
        return toSqlResult(response, url, connection.getDbType());
    }

    /**
     * DB Proxy 가 200 + {@code success:false} 로 보고한 질의 실패 → 안내 문장 + 원문.
     *
     * <p>전송 실패(비-2xx·IO·파싱)와 <b>다른 status 로 던진다</b>: 전자는 하류가 깨졌다는 신호(502)지만
     * 이건 DB Proxy 가 정상 응답한 "질의가 틀렸다" 다. 502 로 묶으면 web_quvi 의 "5xx upstream body 는
     * 노출하지 않는다" 방어에 걸려 원인 문구가 사용자에게 닿지 못한다 — 화면엔 generic 문구만 남는다.
     *
     * <p>원문은 메시지 뒤에 그대로 싣는다(분류가 빗나가도 원인이 살아남는다). URL 은 싣지 않고
     * 로그에만 남긴다 — 사용자가 할 수 있는 일이 없고 DB Proxy 내부 주소다.
     */
    private BusinessException queryFailure(String rawError, String url, DbSource connection) {
        String raw = (rawError == null || rawError.isBlank()) ? "Unknown error from proxy" : rawError;
        ProxyErrorCode code = ProxyErrorCode.classify(raw);
        // 원문은 로그에 싣지 않는다 — DB 오류는 문장 조각·조건 값을 되풀이하곤 한다. 원문은 예외에 실려
        // Masking 을 거쳐 SQL 시도에 남는다.
        log.warn("DB Proxy 질의 실패 [{}] (connection={}, url={}, errorChars={})", code, connection.getId(), url, raw.length());
        return new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                code.userMessage() + " (DB Proxy 응답: " + raw + ")");
    }

    /**
     * 전송·wire 위반 실패(502). URL 은 로그에만 남긴다 — detail 은 SQL 시도의 오류·trace 로 이어지는데
     * DB Proxy 내부 주소라 거기 실릴 이유가 없다({@link #queryFailure} 와 같은 규약).
     */
    static BusinessException upstreamFault(String detail, String url, Throwable cause) {
        log.warn("DB Proxy 응답 오류 (url={}): {}", url, detail);
        return cause == null
                ? new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, detail)
                : new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, detail, cause);
    }

    /**
     * 이 예외 하나가(cause 는 보지 않는다) DB Proxy 경로가 실행을 시간으로 끊었다는 답인가 — 응답 대기 상한, 504, 또는 끊겼다는 문구다.
     *
     * <p>⚠️ 문구만으로는 연결 시간 초과·락 대기와 갈리지 않는다 — 호출부가 그 둘과 취소를 먼저 가른다.</p>
     */
    public static boolean cutForTime(Throwable t) {
        if (t instanceof HttpTimeoutException) {
            return !(t instanceof HttpConnectTimeoutException);
        }
        if (t instanceof EgressHttpException http && http.statusCode() == 504) {
            return true;
        }
        return reportedCode(t) == ProxyErrorCode.TIMEOUT;
    }

    /** 이 예외 하나가(cause 는 보지 않는다) DB 가 문장을 거부했다는(문법·권한·없는 객체) DB Proxy 의 답인가. */
    public static boolean refusedStatement(Throwable t) {
        return switch (reportedCode(t)) {
            case PERMISSION_DENIED, OBJECT_NOT_FOUND, SYNTAX_ERROR -> true;
            case TIMEOUT, UNKNOWN -> false;
        };
    }

    private static ProxyErrorCode reportedCode(Throwable t) {
        boolean fromProxy = t instanceof BusinessException be
                && (be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED
                || be.getExceptionMessage() == ExceptionMessage.EXTERNAL_SERVICE_ERROR);
        return fromProxy ? ProxyErrorCode.classify(t.getMessage()) : ProxyErrorCode.UNKNOWN;
    }

    /** 인증 헤더 — 값이 있으면 그대로 전달(Bearer 등 규칙은 사용자 입력에 위임). 세 엔드포인트 공통. */
    private Map<String, String> authHeaders(DbSource connection) {
        Map<String, String> headers = new HashMap<>();
        if (connection.getDbUserPw() != null && !connection.getDbUserPw().isBlank()) {
            headers.put("Authorization", connection.getDbUserPw());
        }
        if (connection.getDbUserId() != null && !connection.getDbUserId().isBlank()) {
            headers.put("X-API-User", connection.getDbUserId());
        }
        return headers;
    }

    /** 필드명을 소문자로 정규화한다 — {@link LegacySchemaResponseAdapter#readRows} 와 동일 규약. */
    private static List<Map<String, Object>> carrierRowsToMaps(JsonNode root) {
        List<String> names = new ArrayList<>();
        for (JsonNode col : root.path("columns")) {
            names.add(col.path("name").asText("").toLowerCase(Locale.ROOT));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        JsonNode rows = root.path("rows");
        if (rows.isArray()) {
            for (JsonNode row : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 0; i < names.size(); i++) {
                    JsonNode v = (row.isArray() && i < row.size()) ? row.get(i) : null;
                    m.put(names.get(i), jsonScalar(v));
                }
                out.add(m);
            }
        }
        return out;
    }

    /** JSON scalar → JVM scalar (introspection 메타데이터용 — String/정수/boolean/null). */
    private static Object jsonScalar(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isTextual()) {
            return n.asText();
        }
        if (n.isBoolean()) {
            return n.asBoolean();
        }
        if (n.isInt() || n.isLong()) {
            return n.asLong();
        }
        if (n.isNumber()) {
            return n.numberValue();
        }
        return n.asText();
    }

    /**
     * @param dbType DbSource 의 dialect — {@link ProxyWireTypeResolver} 가 벤더 원문 타입명을 해석할 때만 쓴다.
     */
    private static SqlResult toSqlResult(ProxySqlResponse response, String url, DbType dbType) {
        List<WireColumn> wireColumns = response.getColumns();
        if (wireColumns == null) {
            // 0행이어도 columns 필수 — 스키마 미상은 wire 위반(스키마-only 소비처가 의존).
            throw upstreamFault("프록시 응답에 columns 헤더가 없습니다 - 0행이어도 columns 는 필수입니다.", url, null);
        }

        // gateway 가 어느 타입 어휘를 썼는지 선언했으면 그 선언을 따른다. 선언이 없으면 AUTO —
        // 캐리어 우선의 관용 해석이라 계약을 지킨 gateway 의 동작은 변하지 않는다.
        ProxyWireTypeResolver.TypeVocabulary vocab = ProxyWireTypeResolver.TypeVocabulary.from(
                response.getMeta() == null ? null : response.getMeta().get("typeVocabulary"));

        List<ColumnHeader> columns = new ArrayList<>(wireColumns.size());
        for (WireColumn wc : wireColumns) {
            columns.add(toColumnHeader(wc, url, dbType, vocab));
        }

        List<List<Object>> wireRows = response.getRows();
        List<Object[]> rows = new ArrayList<>();
        if (wireRows != null) {
            for (List<Object> wireRow : wireRows) {
                Object[] arr = new Object[columns.size()];
                for (int i = 0; i < columns.size(); i++) {
                    // positional — null 은 자리를 지킨다(길이 부족분도 null 로 채운다).
                    Object raw = (wireRow != null && i < wireRow.size()) ? wireRow.get(i) : null;
                    ColumnHeader column = columns.get(i);
                    try {
                        arr[i] = reviveValue(column.type(), raw);
                    } catch (RuntimeException e) {
                        // 헤더 타입에 맞지 않는 값은 gateway 의 wire 위반이다. 값과 원인 예외(메시지에 값이 실린다)는
                        // 싣지 않는다 — 결과 셀은 고객 데이터다.
                        throw upstreamFault("프록시 응답의 " + (rows.size() + 1) + "번째 행, 컬럼 '" + column.name()
                                + "' 값을 " + column.type() + " 로 복원할 수 없습니다 - "
                                + e.getClass().getSimpleName(), url, null);
                    }
                }
                rows.add(arr);
            }
        }
        // 소스가 정책으로 앞 행만 줄 때 그렇다고 밝히는 자리 — 밝히지 않고 자르면 quvi-data 는 그 행을 전체로 센다.
        // 0행에 붙은 표시는 버린다 — 받은 행이 없으면 다음 page 의 offset 이 늘지 않아 뒤를 부르는 쪽이 멈추지 않는다.
        boolean truncated = !rows.isEmpty() && response.getMeta() != null
                && Boolean.TRUE.equals(response.getMeta().get("truncated"));
        return new SqlResult(columns, rows, truncated);
    }

    /**
     * wire 컬럼 스펙 → {@link ColumnHeader}. 타입 해석은 {@link ProxyWireTypeResolver} 단일 지점에
     * 위임한다(캐리어 토큰 / {@code java.sql.Types} 숫자 코드·상수 이름 / 벤더 원문명). 해석 불가면
     * {@link ColumnType#OTHER} 로 접되 <b>조용히 넘기지 않고 warn 을 남긴다</b> — 미지 토큰은 gateway
     * 계약 위반 신호라 관측 가능해야 한다.
     *
     * <p>{@code DECIMAL} 의 precision/scale 은 wire 계약상 필수라 빠지면 거부한다 — 받아 주면 정밀도
     * 미지정으로 읽혀 소스의 scale 대신 {@code DECIMAL(38,9)} 로 적재되고, gateway 의 계약 위반이 드러나지 않는다.
     */
    private static ColumnHeader toColumnHeader(WireColumn wc, String url, DbType dbType,
                                               ProxyWireTypeResolver.TypeVocabulary vocab) {
        Object rawType = wc.getType();
        ColumnType type = ProxyWireTypeResolver.resolve(dbType, rawType, vocab);
        if (type == null) {
            log.warn("프록시 응답의 컬럼 '{}' 타입 '{}' 을 해석할 수 없습니다 "
                            + "({}, dialect={}, vocabulary={}) — OTHER 로 처리합니다.",
                    wc.getName(), rawType, url, dbType, vocab);
            type = ColumnType.OTHER;
        }
        if (type == ColumnType.DECIMAL) {
            if (wc.getPrecision() == null || wc.getScale() == null) {
                throw upstreamFault("프록시 응답의 DECIMAL 컬럼 '" + wc.getName() + "' 에 precision/scale 이 없습니다"
                        + " - DECIMAL 은 precision·scale 이 필수입니다.", url, null);
            }
            return new ColumnHeader(wc.getName(), ColumnType.DECIMAL, wc.getPrecision(), wc.getScale());
        }
        return new ColumnHeader(wc.getName(), type);
    }

    /**
     * wire 값 → JVM scalar. 헤더 타입을 보고 복원한다.
     *
     * <p>{@code DECIMAL} 만 문자열을 거쳐 {@link BigDecimal} 로 만든다 — JSON 부동소수로 받으면
     * 그 시점에 정밀도가 이미 깎여 있다.
     */
    private static Object reviveValue(ColumnType type, Object raw) {
        if (raw == null) {
            return null;
        }
        switch (type) {
            case DECIMAL:
                return new BigDecimal(raw.toString());
            case DATE:
                return Date.valueOf(LocalDate.parse(
                        ProxyWireTypeResolver.normalizeTemporal(raw.toString(), type)));
            case TIME:
                return Time.valueOf(LocalTime.parse(raw.toString().trim()));
            case TIMESTAMP:
                return Timestamp.valueOf(LocalDateTime.parse(
                        ProxyWireTypeResolver.normalizeTemporal(raw.toString(), type)));
            case TIME_TZ:
                return OffsetTime.parse(raw.toString().trim());
            case TIMESTAMP_TZ:
                return OffsetDateTime.parse(
                        ProxyWireTypeResolver.normalizeTemporal(raw.toString(), type),
                        OFFSET_DATE_TIME_UTC_DEFAULT);
            case BINARY:
            case BLOB:
                return Base64.getDecoder().decode(raw.toString());
            default:
                return raw;
        }
    }

    private List<String> baseUrls(DbSource connection) {
        return baseUrls(connection, true);
    }

    private List<String> baseUrls(DbSource connection, boolean refuseInactive) {
        // 위임 transport 의 모든 outbound(실행·explain·스키마)가 여기서 주소를 얻으므로, 비활성
        // DbSource 차단도 여기 한 곳이면 된다 — 진입점마다 가드를 복사하면 새 진입점에서 빠진다.
        // 진단(probe)만 비활성에서도 돈다 — 비활성을 켜기 전에 연결부터 확인하는 길이 막히면 안 된다.
        if (refuseInactive && !connection.isActive()) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        // host 칸에 gateway 를 쉼표·공백으로 여럿 적으면 이중화다(EndpointHealth).
        return EndpointCandidates.parse(connection.getHost()).stream()
                .map(host -> baseUrl(host, connection.getPort()))
                .toList();
    }

    // 로그·오류 문장용 — 호출은 후보를 앞에서부터 시도한다(EndpointHealth#call).
    private static String primaryOf(List<String> bases) {
        return bases.isEmpty() ? null : EndpointHealth.shared().resolve(bases);
    }

    private String buildUrl(DbSource connection) {
        return primaryOf(baseUrls(connection));
    }

    private static String baseUrl(String host, Integer port) {
        String url = host;
        if (port != null && port > 0) {
            // host 에 스키마를 포함해 저장하는 것이 권장이지만, 없으면 안전장치로 붙인다.
            if (!url.contains("://")) {
                url = "http://" + url;
            }
            // 포트는 authority(첫 경로 앞)에 붙인다 — 경로 prefix 가 있는 host 의 끝에 붙이면 주소가 깨진다.
            int authorityStart = url.indexOf("://") + 3;
            int authorityEnd = authorityStart;
            while (authorityEnd < url.length() && "/?#".indexOf(url.charAt(authorityEnd)) < 0) {
                authorityEnd++;
            }
            if (!url.substring(authorityStart, authorityEnd).matches(".*:\\d+$")) {
                url = url.substring(0, authorityEnd) + ":" + port + url.substring(authorityEnd);
            }
        }
        // base 뒤에 기능별 경로(/sql·/explain·/schema)를 이어붙이므로 끝 슬래시를 제거해 중복 슬래시를 막는다.
        if (url != null && url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    private static class ProxySqlRequest {
        private String sql;
        private String workflowId;
        private String userId;
        private Map<String, Object> params;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    private static class ProxyExplainRequest {
        private String explain;
        private String workflowId;
        private String userId;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    private static class ProxyEncryptRequest {
        private String keyName;
        private List<String> values;
        private String workflowId;
        private String userId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static class ProxySqlResponse {
        private boolean success;
        private List<WireColumn> columns;   // header — 0행에서도 필수
        private List<List<Object>> rows;    // positional row-array
        private Map<String, Object> meta;
        private String error;
    }

    /** wire 컬럼 스펙. precision/scale 은 {@code DECIMAL} 전용이고 그때는 <b>필수</b>다. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static class WireColumn {
        private String name;
        /**
         * 타입. <b>{@code Object} 로 받는다</b> — JSON 숫자(`93`)만 {@code java.sql.Types} 코드이고 숫자만 든
         * JSON 문자열(`"93"`)은 토큰이라, 문자열로 펴면 그 구분이 사라진다. 해석은 {@link ProxyWireTypeResolver} 가 한다.
         */
        private Object type;
        private Integer precision;
        private Integer scale;
    }
}
