package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.net.ConnectException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — `ProxyService.buildUrl` 의 host/port 정규화 로직.
 *          B2B 고객사 API endpoint 의 `host` 필드 형식이 다양해서 (`api.com` / `https://api.com`
 *          / `http://api.com:8080` / 끝 슬래시 등) 6 분기 모두 잠금:
 *            (1) host (스킴 없음) + port → `http://host:port`
 *            (2) `https://` 스킴 보존
 *            (3) port 가 이미 host 에 포함되어 있으면 중복 추가 안 함
 *            (4) port null / 0 → host 그대로 (port 자체를 안 붙임)
 *            (5) 끝 슬래시는 port 붙이기 전에 제거
 *
 *          Purpose: invariant — `executeQuery` 의 응답 contract (transport 는 단일 egress
 *          {@link EgressHttpClient} 경유; 응답 JSON 은 quvi-data 가 직접 파싱). 새 wire
 *          (하드 컷오버 — tolerant reader 금지):
 *          {@code {success, columns:[{name,type,precision?,scale?}], rows:[[...]], error}} →
 *          {@link SqlResult} 캐리어(header + positional row-array):
 *            (1) `success=true, columns+rows` → 캐리어 반환 (positional 값)
 *            (2) JSON null 응답 → `BusinessException("Proxy returned null response")`.
 *                fail-fast — silent null 차단
 *            (3) `success=false` → BusinessException 에 *상대 시스템의 에러 메시지 전파*
 *                (`SQL syntax error near line 1` 등). LLM/agent 가 retry context 로 사용할 수
 *                있도록 메시지 보존. 이때 status 는 **422**여야 한다(전송 실패의 502 와 구분) —
 *                근거는 아래 `testExecuteQuery_FailedResponse_*` 참조.
 *            (4) `success=true, columns 있고 rows=null` → 0행 캐리어 (스키마 보존, DELETE/UPDATE 같은
 *                nullable 응답 정상화). ⚠️ "data=null → empty list" 로 접지 않는다 — 캐리어에선 0행이어도
 *                columns 필수라 헤더는 산다.
 *            (5) DECIMAL 컬럼은 precision/scale 이 <b>필수</b> — 없으면 거부.
 *                Oracle 미지정 NUMBER(0/-127)와 구분 불가라 적재가 HUGEINT 로 접혀 <b>금액 소수부가
 *                잘리기</b> 때문. 이 하드 컷오버의 존재 이유가 이 가드다.
 *            (6) 값은 헤더 타입을 보고 복원한다({@code reviveValue}) — DECIMAL→{@link BigDecimal}
 *                (문자열 경유, double 파싱 정밀도 소실 회피), 시각 타입→{@code java.sql}/{@code java.time},
 *                BINARY/BLOB→base64 디코드. positional null 은 자리를 지킨다.
 *                헤더 타입으로 복원할 수 없는 값은 컬럼을 짚는 upstream 오류(502)로 거부한다 — 값은 싣지 않는다.
 *
 * Rule: ET-I6, PX-A4, PX-C1, PX-C2, PX-C3, PX-C5, PX-C8, PX-C9, PX-C12, PX-C13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ProxyServiceTest {

    @Mock
    private EgressHttpClient egress;

    private ProxyService proxyService;

    @BeforeEach
    void setUp() {
        // 레거시 어댑터는 순수 함수라 실제 인스턴스를 주입 — fetchSchema 의 레거시 경로를 통합 검증.
        proxyService = new ProxyService(egress, new LegacySchemaResponseAdapter(), 30000L);
    }

    // ==================== buildUrl ====================

    @Test
    void testBuildUrl_SimpleHostWithPort_ReturnsHttpPrefixedUrlWithPort() {
        // Given
        DbSource connection = DbSource.builder()
                .host("api.example.com")
                .port(8080)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://api.example.com:8080");
    }

    @Test
    void testBuildUrl_SeveralHosts_UsesFirstListedAndNormalizesEach() {
        // Given — 이중화: host 칸에 gateway 를 쉼표로 적었다. 후보마다 같은 정규화를 받는다.
        DbSource connection = DbSource.builder()
                .host("gw-1.invalid, https://gw-2.invalid/")
                .port(8080)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://gw-1.invalid:8080");
        assertThat(EndpointHealth.shared().snapshot())
                .containsKeys("http://gw-1.invalid:8080", "https://gw-2.invalid:8080");
    }

    @Test
    void testBuildUrl_HttpsPrefix_PreservesScheme() {
        // Given
        DbSource connection = DbSource.builder()
                .host("https://api.example.com")
                .port(443)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("https://api.example.com:443");
    }

    @Test
    void testBuildUrl_PortAlreadyInUrl_DoesNotDuplicate() {
        // Given
        DbSource connection = DbSource.builder()
                .host("http://api.example.com:8080")
                .port(8080)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://api.example.com:8080");
        assertThat(result).doesNotContain(":8080:8080");
    }

    @Test
    void testBuildUrl_NullPort_ReturnsHostAsIs() {
        // Given
        DbSource connection = DbSource.builder()
                .host("http://api.example.com/v1/query")
                .port(null)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://api.example.com/v1/query");
    }

    @Test
    void testBuildUrl_ZeroPort_ReturnsHostAsIs() {
        // Given
        DbSource connection = DbSource.builder()
                .host("http://api.example.com/v1/query")
                .port(0)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://api.example.com/v1/query");
    }

    @Test
    void testBuildUrl_TrailingSlash_RemovedBeforePort() {
        // Given
        DbSource connection = DbSource.builder()
                .host("http://api.example.com/")
                .port(8080)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://api.example.com:8080");
    }

    @Test
    void testBuildUrl_PathPrefixWithPort_PortGoesOnAuthorityBeforePath() {
        // Given — 경로 prefix 가 있는 host 에 별도 port 를 함께 등록
        DbSource connection = DbSource.builder()
                .host("https://gw.example.com/api/v1/query")
                .port(8443)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("https://gw.example.com:8443/api/v1/query");
    }

    @Test
    void testBuildUrl_PathPrefixWithPortInAuthority_DoesNotDuplicate() {
        // Given
        DbSource connection = DbSource.builder()
                .host("http://gw.example.com:8080/api/v1/query/")
                .port(8080)
                .build();

        // When
        String result = ReflectionTestUtils.invokeMethod(proxyService, "buildUrl", connection);

        // Then
        assertThat(result).isEqualTo("http://gw.example.com:8080/api/v1/query");
    }

    // ==================== executeQuery ====================

    /** egress.postJson 이 주어진 응답을 JSON 으로 돌려주도록 stub. */
    private void stubEgressJson(String responseJson) throws Exception {
        when(egress.postJson(any(), anyString(), anyString(), any(), anyLong())).thenReturn(responseJson);
    }

    private String toJson(ProxyService.ProxySqlResponse response) throws Exception {
        return JsonMappers.DEFAULT.writeValueAsString(response);
    }

    /** 새 wire 컬럼 스펙 (DECIMAL 이 아니면 precision/scale=null). */
    private static ProxyService.WireColumn wireCol(String name, String type) {
        return new ProxyService.WireColumn(name, type, null, null);
    }

    @Test
    void testExecuteQuery_SuccessResponse_ReturnsCarrier() throws Exception {
        // Given: 새 wire — columns 헤더 + positional rows
        DbSource connection = ConnectionFixtures.createProxyConnection();
        String sql = "SELECT * FROM users";
        String workflowId = "wf-001";
        String userId = "user-001";

        List<ProxyService.WireColumn> columns = List.of(
                wireCol("id", "INTEGER"), wireCol("name", "VARCHAR"));
        List<List<Object>> rows = List.of(
                List.of(1, "Alice"),
                List.of(2, "Bob"));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        // When
        SqlResult result = proxyService.executeQuery(connection, sql, workflowId, userId);

        // Then: 캐리어 positional — 헤더 인덱스로 값 조회
        assertThat(result.rowCount()).isEqualTo(2);
        assertThat(result.value(result.rows().get(0), "name")).isEqualTo("Alice");
        assertThat(result.value(result.rows().get(1), "name")).isEqualTo("Bob");
    }

    @Test
    void testProbe_InactiveConnection_RunsWhileExecuteQueryRefuses() throws Exception {
        // 진단은 비활성에서도 돈다 — 켜기 전에 연결부터 확인하는 길이 막히면 안 된다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        connection.setStatus(DbSource.STATUS_DEACTIVE);
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true,
                List.of(wireCol("one", "INTEGER")), List.of(List.of(1)), null, null)));

        assertThat(proxyService.probe(connection, "user-001").rowCount()).isEqualTo(1);
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", null, "user-001"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void testProbe_SendsTheDbSourceDialectProbe() throws Exception {
        // gateway 는 SQL 을 backend 에 그대로 넘긴다 — Oracle 계열 뒤 gateway 는 FROM 없는 SELECT 를 문법 오류로 거절한다
        DbSource connection = ConnectionFixtures.createProxyConnectionWithDbType(DbType.TIBERO);
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true,
                List.of(wireCol("one", "INTEGER")), List.of(List.of(1)), null, null)));
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);

        proxyService.probe(connection, "user-001");

        verify(egress).postJson(any(), anyString(), bodyCaptor.capture(), any(), anyLong());
        assertThat(JsonMappers.DEFAULT.readTree(bodyCaptor.getValue()).path("sql").asText()).isEqualTo("SELECT 1 FROM DUAL");
    }

    @Test
    void testExecuteQuery_NullResponse_ThrowsBusinessException() throws Exception {
        // Given — 상대가 JSON null 을 돌려준 경우 (silent null 차단)
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson("null");

        // When / Then
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf-002", "user-002"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Proxy returned null response");
    }

    @Test
    void testExecuteQuery_FailedResponse_ThrowsBusinessException() throws Exception {
        // Given
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(
                false, null, null, null, "SQL syntax error near line 1")));

        // When / Then
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "INVALID SQL", "wf-003", "user-003"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SQL syntax error near line 1");
    }

    /**
     * Purpose: boundary — quvi↔DB Proxy seam. 200 + {@code success:false} 는 "질의가 틀렸다" 이지
     * "하류가 깨졌다" 가 아니므로 4xx 로 나가야 한다. 502 로 돌아가면 web_quvi 가 5xx 응답 본문을
     * 버려서 원인이 사용자 화면에 닿지 못한다 — 이 assertion 이 그 회귀를 막는다.
     */
    @Test
    void testExecuteQuery_FailedResponse_Is4xxWithClassifiedHint() throws Exception {
        // Given: 2026-08-12 q-play 사건의 실제 원문 (PROXY DbSource 의 databaseName 이 실재하지 않는 catalog)
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(
                false, null, null, null, "Binder Error: Catalog \"q-play-proxy\" does not exist!")));

        // When / Then: 안내 문장이 앞에 붙고 원문은 뒤에 살아 있다 (분류가 빗나가도 원인은 남는다)
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf-007", "user-007"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("찾을 수 없습니다")
                .hasMessageContaining("Catalog \"q-play-proxy\" does not exist!")
                .extracting(e -> ((BusinessException) e).getHttpStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    /**
     * Purpose: boundary — 같은 seam 의 반대쪽. 전송 실패(비-2xx·IO)는 질의 실패와 갈라 502 로 남는다.
     * 둘이 같은 status 로 합쳐지면 "DB Proxy 가 죽었다" 와 "SQL 이 틀렸다" 를 응답만 보고 못 가른다.
     * 원인 예외는 cause 로 남는다 — TLS·timeout 실패는 메시지가 비거나 뭉뚱그려져 원인 class 와 stack 만 남는다.
     */
    @Test
    void testExecuteQuery_TransportFailure_Stays502() throws Exception {
        DbSource connection = ConnectionFixtures.createProxyConnection();
        IOException transport = new IOException("connection refused");
        when(egress.postJson(any(), anyString(), anyString(), any(), anyLong()))
                .thenThrow(transport);

        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf-008", "user-008"))
                .isInstanceOf(BusinessException.class)
                .hasCause(transport)
                .extracting(e -> ((BusinessException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    /**
     * Purpose: refactor-safety — 분류 휴리스틱의 입력→출력. 원문 어휘가 바뀌는 DBMS 가 섞이므로
     * 못 맞히면 UNKNOWN 으로 접히고, 그때도 원문은 메시지에 남아야 한다.
     */
    @Test
    void testProxyErrorCode_Classify() {
        assertThat(ProxyErrorCode.classify("Binder Error: Catalog \"x\" does not exist!"))
                .isEqualTo(ProxyErrorCode.OBJECT_NOT_FOUND);
        assertThat(ProxyErrorCode.classify("ORA-00904: invalid identifier"))
                .isEqualTo(ProxyErrorCode.OBJECT_NOT_FOUND);
        assertThat(ProxyErrorCode.classify("syntax error at or near \"FROM\""))
                .isEqualTo(ProxyErrorCode.SYNTAX_ERROR);
        assertThat(ProxyErrorCode.classify("permission denied for table sales"))
                .isEqualTo(ProxyErrorCode.PERMISSION_DENIED);
        assertThat(ProxyErrorCode.classify("canceling statement due to statement timeout"))
                .isEqualTo(ProxyErrorCode.TIMEOUT);
        assertThat(ProxyErrorCode.classify("뭔가 알 수 없는 실패")).isEqualTo(ProxyErrorCode.UNKNOWN);
        assertThat(ProxyErrorCode.classify(null)).isEqualTo(ProxyErrorCode.UNKNOWN);
        assertThat(ProxyErrorCode.classify("  ")).isEqualTo(ProxyErrorCode.UNKNOWN);
    }

    @Test
    void testExecuteQuery_NullRows_ReturnsEmptyCarrierWithSchema() throws Exception {
        // Given: success=true, columns 있고 rows=null (DELETE/UPDATE 등 nullable 응답) — 0행이어도
        // columns 는 필수라 헤더는 산다 — "data=null → empty list" 로 접으면 헤더를 잃는다.
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(
                true, List.of(wireCol("affected", "INTEGER")), null, null, null)));

        // When
        SqlResult result = proxyService.executeQuery(connection, "DELETE FROM temp", "wf-004", "user-004");

        // Then: 0행이되 스키마(헤더)는 보존
        assertThat(result).isNotNull();
        assertThat(result.isEmpty()).isTrue();
        assertThat(result.columnCount()).isEqualTo(1);
        assertThat(result.columns().get(0).name()).isEqualTo("affected");
    }

    @Test
    void testExecuteQuery_DecimalColumn_RevivesToBigDecimal_PreservesPrecisionScale() throws Exception {
        // Given: DECIMAL 은 wire 에서 문자열로 실려온다 (double 정밀도 소실 회피). precision/scale 동반.
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<ProxyService.WireColumn> columns = List.of(
                new ProxyService.WireColumn("amount", "DECIMAL", 18, 2));
        List<List<Object>> rows = List.of(List.of("1234567.89"));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        // When
        SqlResult result = proxyService.executeQuery(connection, "SELECT amount FROM sales", "wf-005", "user-005");

        // Then: 문자열 → BigDecimal (double 로 파싱했으면 정밀도가 흔들렸을 값)
        assertThat(result.value(result.rows().get(0), "amount")).isEqualTo(new BigDecimal("1234567.89"));
        // 헤더가 precision/scale 을 그대로 싣는다 (적재가 HUGEINT 로 접히지 않게)
        assertThat(result.columns().get(0).type()).isEqualTo(ColumnType.DECIMAL);
        assertThat(result.columns().get(0).precision()).isEqualTo(18);
        assertThat(result.columns().get(0).scale()).isEqualTo(2);
    }

    @Test
    void testExecuteQuery_DecimalColumnMissingPrecisionScale_ThrowsWithColumnName() throws Exception {
        // Given: DECIMAL 인데 precision/scale 이 없다 — Oracle 미지정 NUMBER 와 구분 불가라 거부해야 한다
        // (이 가드가 없으면 금액 소수부가 조용히 잘린다 — 하드 컷오버의 존재 이유).
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<ProxyService.WireColumn> columns = List.of(
                new ProxyService.WireColumn("amount", "DECIMAL", null, null));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, null, null, null)));

        // When / Then: gateway 의 wire 위반이라 호출자 입력 오류(400)가 아니라 upstream 오류(502)로 분류된다
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT amount FROM sales", "wf-006", "user-006"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR);
                    assertThat(e.getMessage()).contains("amount").contains("precision/scale");
                });
    }

    @Test
    void testExecuteQuery_SuccessWithoutColumns_IsAnUpstreamFaultNotBadInput() throws Exception {
        // Given: 성공이라면서 columns 헤더가 없다 — gateway 의 wire 위반
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, null, List.of(), null, null)));

        // When / Then: 호출자 탓(400)으로 보이면 디버깅이 seam 의 반대편을 향한다
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf-007", "user-007"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR);
                    assertThat(e.getMessage()).contains("columns");
                });
    }

    @Test
    void testExecuteQuery_TemporalAndBinaryColumns_RevivedByHeaderType() throws Exception {
        // Given: 시각·바이너리는 wire 에서 문자열/base64 로 오고, 헤더 타입을 보고 JVM scalar 로 복원된다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        String base64Blob = Base64.getEncoder().encodeToString(new byte[]{1, 2, 3});
        List<ProxyService.WireColumn> columns = List.of(
                new ProxyService.WireColumn("ts", "TIMESTAMP", null, null),
                new ProxyService.WireColumn("blob", "BINARY", null, null));
        List<List<Object>> rows = List.of(List.of("2026-07-01T09:30:00", base64Blob));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        // When
        SqlResult result = proxyService.executeQuery(connection, "SELECT ts, blob FROM t", "wf-007", "user-007");

        // Then: 문자열 → Timestamp, base64 → byte[]
        Object[] row = result.rows().get(0);
        assertThat(result.value(row, "ts")).isEqualTo(Timestamp.valueOf(LocalDateTime.of(2026, 7, 1, 9, 30, 0)));
        assertThat((byte[]) result.value(row, "blob")).isEqualTo(new byte[]{1, 2, 3});
    }

    @Test
    void testExecuteQuery_TimestampTzWithoutOffset_RevivedAsUtc() throws Exception {
        // Given: offset 이 있는 값, 날짜만 온 값, JDBC Timestamp.toString() 형태(offset 없음)가 한 TIMESTAMP_TZ 컬럼에 섞여 온다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<ProxyService.WireColumn> columns = List.of(
                new ProxyService.WireColumn("ts", "TIMESTAMP_TZ", null, null));
        List<List<Object>> rows = List.of(
                List.of("2026-06-16T09:00:00+09:00"),
                List.of("2026-06-16"),
                List.of("2026-06-16 09:00:00.0"));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        // When
        SqlResult result = proxyService.executeQuery(connection, "SELECT ts FROM t", "wf-008", "user-008");

        // Then: offset 이 있으면 그대로, 없으면 UTC — 날짜만 온 값은 UTC 자정
        assertThat(result.value(result.rows().get(0), "ts"))
                .isEqualTo(OffsetDateTime.of(2026, 6, 16, 9, 0, 0, 0, ZoneOffset.ofHours(9)));
        assertThat(result.value(result.rows().get(1), "ts"))
                .isEqualTo(OffsetDateTime.of(2026, 6, 16, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(result.value(result.rows().get(2), "ts"))
                .isEqualTo(OffsetDateTime.of(2026, 6, 16, 9, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void testExecuteQuery_ValueNotMatchingHeaderType_IsAnUpstreamFaultNamingTheColumn() throws Exception {
        // Given: DATE 로 선언한 컬럼에 시각이 붙은 값이 온다 — 헤더 타입으로 복원할 수 없는 gateway 의 wire 위반
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<ProxyService.WireColumn> columns = List.of(
                new ProxyService.WireColumn("id", "INTEGER", null, null),
                new ProxyService.WireColumn("order_date", "DATE", null, null));
        List<List<Object>> rows = List.of(
                List.of(1, "2026-06-16"),
                List.of(2, "2026-06-16 09:00:00"));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        // When / Then: 맨몸 파싱 예외(generic 500)가 아니라 컬럼을 짚는 upstream 오류(502)다. 값은 싣지 않는다
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT id, order_date FROM t", "wf-009", "user-009"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR);
                    assertThat(e.getMessage()).contains("order_date").contains("DATE").contains("2번째 행")
                            .doesNotContain("09:00");
                });
    }

    // ==================== 엔드포인트 분리 (/sql · /explain) ====================

    @Test
    void testExecuteQuery_PostsToSqlEndpoint() throws Exception {
        // Given
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(
                true, List.of(wireCol("x", "INTEGER")), null, null, null)));
        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);

        // When
        proxyService.executeQuery(connection, "SELECT 1", "wf", "u");

        // Then: base 뒤에 /sql suffix
        verify(egress).postJson(any(), urlCaptor.capture(), anyString(), any(), anyLong());
        assertThat(urlCaptor.getValue()).endsWith("/sql");
    }

    @Test
    void testExplainQuery_PostsExplainFieldToExplainEndpoint_ReturnsPlanCarrier() throws Exception {
        // Given: /explain 은 plan 을 뽑을 SQL 을 `explain` 필드로 싣고, gateway 는 plan 행을 캐리어로 반환
        DbSource connection = ConnectionFixtures.createProxyConnection();
        List<ProxyService.WireColumn> columns = List.of(
                wireCol("operation", "VARCHAR"), wireCol("cost", "BIGINT"));
        List<List<Object>> rows = List.of(List.of("TABLE ACCESS", 42));
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, columns, rows, null, null)));

        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);

        // When
        SqlResult result = proxyService.explainQuery(connection, "SELECT 1", "wf", "u");

        // Then: URL 은 /explain, body 는 `explain` 필드(`params` 없음), plan 행이 캐리어로 온다
        verify(egress).postJson(any(), urlCaptor.capture(), bodyCaptor.capture(), any(), anyLong());
        assertThat(urlCaptor.getValue()).endsWith("/explain");
        assertThat(bodyCaptor.getValue()).contains("\"explain\"").doesNotContain("\"params\"");
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.value(result.rows().get(0), "operation")).isEqualTo("TABLE ACCESS");
    }

    // ==================== fetchSchema (/schema REST — carrier canonical + v3.0 legacy) ====================

    /** egress.getJson 이 주어진 JSON 을 돌려주도록 stub. */
    private void stubEgressGet(String responseJson) throws Exception {
        when(egress.getJson(any(), anyString(), any(), anyLong())).thenReturn(responseJson);
    }

    @Test
    void testFetchSchema_ParsesCarrierResponse_LowercasesKeys() throws Exception {
        // Given: canonical 캐리어. 헤더가 대문자로 와도 키를 소문자로 정규화한다(case-insensitive).
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":true,"
                + "\"columns\":[{\"name\":\"TABLE_NAME\",\"type\":\"VARCHAR\"},"
                + "{\"name\":\"TABLE_REMARKS\",\"type\":\"VARCHAR\"}],"
                + "\"rows\":[[\"SALES\",\"매출\"]],\"meta\":null,\"error\":null}");

        // When
        List<Map<String, Object>> rows = proxyService.fetchSchema(connection, "/schema/tables?schema=dbo");

        // Then: 키 소문자화 + positional 값 매핑
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("table_name")).isEqualTo("SALES");
        assertThat(rows.get(0).get("table_remarks")).isEqualTo("매출");
    }

    @Test
    void testFetchSchema_AcceptsLegacyV30Format() throws Exception {
        // Given: v3.0 배포 gateway 의 레거시 {success, message, data} — 격리 어댑터로 한시 수용(의도된 비대칭)
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":true,\"message\":null,"
                + "\"data\":[{\"table_name\":\"SALES\",\"table_schema\":\"dbo\","
                + "\"table_type\":\"BASE TABLE\",\"table_remarks\":\"매출\"}]}");

        // When
        List<Map<String, Object>> rows = proxyService.fetchSchema(connection, "/schema/tables?schema=dbo");

        // Then
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("table_name")).isEqualTo("SALES");
        assertThat(rows.get(0).get("table_type")).isEqualTo("BASE TABLE");
    }

    @Test
    void testFetchSchema_LegacyFailure_IsAQueryFailureCarryingMessage() throws Exception {
        // Given: 레거시 실패 응답 — 원문은 error 가 아니라 message 에 온다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":false,\"message\":\"schema not found\"}");

        // When / Then: 캐리어 실패와 같이 질의 실패(422)로 message 원문을 싣는다 — 502 면 web_quvi 가 원인을 버린다
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.PROXY_QUERY_FAILED);
                    assertThat(e.getMessage()).contains("schema not found");
                });
    }

    @Test
    void testFetchSchema_CarrierFailure_PropagatesError() throws Exception {
        // Given: 캐리어 실패 응답(columns 키 존재)은 error 를 전파
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":false,\"columns\":null,\"error\":\"table not found\"}");

        // When / Then
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/table/orders"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("table not found");
    }

    @Test
    void testFetchSchema_CarrierFailureWithoutColumnsKey_IsAQueryFailureNotLegacy() throws Exception {
        // Given: gateway 안내서가 보여 주는 질의 실패 모양 — columns 키가 아예 없다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":false,\"error\":\"table not found\"}");

        // When / Then: legacy 로 읽혀 error 를 잃지 않고, 질의 실패(422)로 원문을 싣는다
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/table/orders"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.PROXY_QUERY_FAILED);
                    assertThat(e.getMessage()).contains("table not found");
                });
    }

    @Test
    void testFetchSchema_SuccessWithoutColumnsOrData_IsRejectedNotEmpty() throws Exception {
        // Given: 성공이라면서 columns 도 data 도 없는 응답
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":true}");

        // When / Then: 빈 목록("테이블 0개")으로 넘기지 않고, gateway 의 wire 위반(502)으로 거절한다
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR));
    }

    @Test
    void testFetchSchema_TransportAndParseFailures_KeepTheirCause() throws Exception {
        DbSource connection = ConnectionFixtures.createProxyConnection();

        // 전송 실패: 원인 예외가 cause 로 남는다
        IOException transport = new IOException("handshake failed");
        when(egress.getJson(any(), anyString(), any(), anyLong())).thenThrow(transport);
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOf(BusinessException.class)
                .hasCause(transport);

        // 파싱 실패: JSON 이 아닌 응답의 파서 예외(위치 정보)가 cause 로 남는다
        doReturn("<html>bad gateway</html>").when(egress).getJson(any(), anyString(), any(), anyLong());
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR);
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
    }

    @Test
    void testFetchSchema_LegacySuccessWithoutData_IsAnUpstreamFault() throws Exception {
        // Given: legacy 모양(message 는 있고 columns 는 없다)인데 성공이라면서 data 가 없다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        stubEgressGet("{\"success\":true,\"message\":\"ok\"}");

        // When / Then: legacy 경로도 canonical 과 같은 분류(502)를 쓴다
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.EXTERNAL_SERVICE_ERROR));
    }

    /**
     * Purpose: invariant — 전송·wire 위반 실패의 detail 에는 DB Proxy 주소가 실리지 않는다. detail 은 SQL 시도의
     * 오류로 저장돼 응답과 trace 에 남는데, 주소는 사용자가 쓸 데 없는 내부 정보라 로그에만 둔다.
     */
    @Test
    void testUpstreamFaults_LeaveTheGatewayAddressOutOfTheDetail() throws Exception {
        DbSource connection = ConnectionFixtures.createProxyConnection();
        String host = "api.example.com";

        // columns 헤더 없음
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true, null, List.of(), null, null)));
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf", "user"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);

        // DECIMAL precision/scale 없음
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true,
                List.of(new ProxyService.WireColumn("amount", "DECIMAL", null, null)), null, null, null)));
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf", "user"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);

        // 헤더 타입으로 복원할 수 없는 값
        stubEgressJson(toJson(new ProxyService.ProxySqlResponse(true,
                List.of(new ProxyService.WireColumn("d", "DATE", null, null)),
                List.of(List.of("not-a-date")), null, null)));
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf", "user"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);

        // introspection: canonical 성공인데 columns 없음, legacy 성공인데 data 없음
        stubEgressGet("{\"success\":true}");
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);
        stubEgressGet("{\"success\":true,\"message\":\"ok\"}");
        assertThatThrownBy(() -> proxyService.fetchSchema(connection, "/schema/tables"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);

        // 전송 실패
        when(egress.postJson(any(), anyString(), anyString(), any(), anyLong()))
                .thenThrow(new IOException("connection refused"));
        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf", "user"))
                .isInstanceOf(BusinessException.class).message().doesNotContain(host);
    }

    @Test
    void testExecuteQuery_FirstGatewayUnreachable_SendsTheSameCallToTheNext() throws Exception {
        // Given: 이중화 — 첫 gateway 는 연결이 안 되고 둘째는 답한다
        DbSource connection = ConnectionFixtures.createProxyConnection();
        connection.setHost("http://gw-down.invalid:8080,http://gw-up.invalid:8080");
        connection.setPort(8080);
        String ok = toJson(new ProxyService.ProxySqlResponse(true, List.of(wireCol("id", "INTEGER")),
                List.of(List.of(1)), null, null));
        when(egress.postJson(any(), eq("http://gw-down.invalid:8080/sql"), anyString(), any(), anyLong()))
                .thenThrow(new IOException("refused", new ConnectException("refused")));
        when(egress.postJson(any(), eq("http://gw-up.invalid:8080/sql"), anyString(), any(), anyLong())).thenReturn(ok);

        // When
        SqlResult result = proxyService.executeQuery(connection, "SELECT 1", "wf", "user");

        // Then: 사용자는 실패를 보지 않고, 앞으로의 호출은 둘째로 간다
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(EndpointHealth.shared().isUp("http://gw-down.invalid:8080")).isFalse();
    }
}
