package com.daquv.quvi.service.document;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.EncWrapper;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 읽기가 PROXY 로 보내는 복호화 목록은 실제로 나가는 최외곽 SELECT(시스템이 덧씌운
 * 열거·문서 읽기의 바깥 SELECT)의 자리를 센다. 안쪽 문장의 자리를 실으면 게이트웨이가 행 수나 갱신시각 칸을 풀려
 * 든다. 바깥이 단 Document Key 조건도 암호화 표시를 받아, 암호화 키가 걸린 키 컬럼이 평문과 암호문을 견줘 조용히 0행이
 * 되지 않는다 — 감싸거나 거부한다.
 *
 * Rule: PX-IENC4, PX-IENC6
 */
class DocumentQueryReadMarksTheDelegatedStatementTest {

    private static final String BODY = "SELECT doc_key, body, updated_at FROM thread_msg";
    private static final String OPERATOR = "curator";

    private static Map<String, Object> column(String name, String encKey, String decKey) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", name);
        element.put("column", name);
        element.put("enc_key", encKey);
        element.put("dec_key", decKey);
        return element;
    }

    private static Map<String, Object> manifest(Map<String, Object> docKey) {
        return Map.of("semantic_tables", List.of(Map.of(
                "name", "thread_msg", "node_relation", Map.of("alias", "thread_msg"),
                "columns", List.of(docKey, column("body", null, "PD"), column("updated_at", null, null)))));
    }

    private static DbSource proxy() {
        return DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
    }

    /** 실제 관문 위의 읽기 — 실행기에 넘어간 실행문을 {@code sent} 에 남긴다. */
    @SuppressWarnings("unchecked")
    private static DocumentQueryReader reader(Map<String, Object> manifest, AtomicReference<ExecutableSql> sent)
            throws Exception {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(manifest);
        when(shaper.encryptionKeys(any())).thenReturn(EncWrapper.Keys.of(manifest));
        AccessShapingService shaping = spy(AccessShapingFixtures.sameSource());
        doReturn(Optional.of(shaper)).when(shaping).shaperForConnection(any(), any());
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            sent.set(inv.getArgument(0));
            return false;
        });
        return new DocumentQueryReader(null, null, null, null, executor,
                new PhysicalSqlGateway(factory, provider), mock(DesignatedOperator.class));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> decrypted(ExecutableSql sql) {
        if (sql.proxyParams() == null) {
            return List.of();
        }
        return (List<Map<String, Object>>) ((Map<String, Object>) sql.proxyParams().get("decrypt")).get("columns");
    }

    @Test
    @DisplayName("열거의 바깥 SELECT 는 키·행 수·갱신시각뿐이다 — 안쪽 본문 자리를 복호화하라고 보내지 않는다")
    void enumerationDoesNotCarryTheInnerDecryptList() throws Exception {
        AtomicReference<ExecutableSql> sent = new AtomicReference<>();

        reader(manifest(column("doc_key", null, null)), sent)
                .enumerate(proxy(), BODY, OPERATOR, List.of("doc_key"), true, 10);

        assertThat(sent.get().sql()).startsWith("SELECT doc_key, COUNT(*) AS quvi_n");
        assertThat(decrypted(sent.get())).as("안쪽 body 의 자리 1 은 바깥에서 행 수 칸이다").isEmpty();
    }

    @Test
    @DisplayName("문서 읽기는 본문 칸을 바깥 SELECT 에서 찾은 이름으로 복호화하라고 보낸다")
    void documentReadNamesTheOuterResultColumn() throws Exception {
        AtomicReference<ExecutableSql> sent = new AtomicReference<>();

        reader(manifest(column("doc_key", null, null)), sent)
                .document(proxy(), BODY, OPERATOR, List.of("doc_key"), List.<Object>of(7));

        assertThat(decrypted(sent.get())).singleElement().satisfies(entry -> {
            assertThat(entry).containsEntry("resultColumn", "body").containsEntry("decryptKeyName", "PD");
            assertThat(entry.get("index")).as("자리를 실으면 바깥 SELECT 의 자리다").isIn(null, 1);
        });
    }

    @Test
    @DisplayName("암호화 키가 걸린 키 컬럼 — 문서 읽기의 키 조건은 토큰으로 감싸 나간다")
    void keyConditionOnAnEncryptedKeyIsWrapped() throws Exception {
        AtomicReference<ExecutableSql> sent = new AtomicReference<>();

        reader(manifest(column("doc_key", "PK", "PK")), sent)
                .document(proxy(), BODY, OPERATOR, List.of("doc_key"), List.<Object>of("a-1"));

        assertThat(sent.get().sql()).contains("doc_key = '{{enc.PK:a-1}}'");
    }

    @Test
    @DisplayName("암호화 키가 걸린 키 컬럼 — 암호문 순서로 묶어 세는 열거는 거부한다(문장 갈래)")
    void enumerationOverAnEncryptedKeyIsRefused() throws Exception {
        AtomicReference<ExecutableSql> sent = new AtomicReference<>();
        DocumentQueryReader reader = reader(manifest(column("doc_key", "PK", "PK")), sent);

        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.enumerate(proxy(), BODY, OPERATOR, List.of("doc_key"), true, 10),
                DocumentReadFailure.class);

        assertThat(failure).isNotNull();
        assertThat(failure.kind()).isEqualTo(DocumentReadFailure.Kind.STATEMENT);
        assertThat(sent.get()).isNull();
    }

    @Test
    @DisplayName("복호화 키만 걸린 키 컬럼 — 감쌀 키가 없으니 문서 읽기의 키 조건을 평문으로 보내지 않고 거부한다")
    void keyConditionOnADecryptOnlyKeyIsRefused() throws Exception {
        AtomicReference<ExecutableSql> sent = new AtomicReference<>();
        DocumentQueryReader reader = reader(manifest(column("doc_key", null, "PK")), sent);

        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.document(proxy(), BODY, OPERATOR, List.of("doc_key"), List.<Object>of("a-1")),
                DocumentReadFailure.class);

        assertThat(failure).isNotNull();
        assertThat(sent.get()).isNull();
    }
}
