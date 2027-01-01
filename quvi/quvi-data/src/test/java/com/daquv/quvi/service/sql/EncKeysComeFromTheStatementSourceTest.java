package com.daquv.quvi.service.sql;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 감쌀지는 semantic table 마다 그 semantic table 이 가리키는 DB Source 가 정한다. 소스를 여럿 든
 * Universe 에서 다른 소스(PROXY 가 아닐 수 있다)에 같은 물리 이름의 semantic table 이 있어도, 그쪽에 남은 키 이름은 이 문장을
 * 감싸지도, 거부하지도, 복호화 목록에 오르지도 않는다. 실행 소스를 모를 때만 모든 소스의 키를 함께 본다.
 *
 * Rule: SL-I13
 */
class EncKeysComeFromTheStatementSourceTest {

    private static final long PROXY_SOURCE = 1L;
    private static final long OTHER_SOURCE = 2L;

    @Test
    void anotherSourcesKeysNeitherWrapNorRefuseNorDecryptOnTheProxySource() {
        String sql = "SELECT acct, memo FROM account WHERE acct = '110' AND memo = 'x'";
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(sql).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        Map<String, Object> manifest = twoSources();
        AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");

        DbSource proxy = DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gatewayBoundTo(PROXY_SOURCE);
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(sql).userId("u-1").connection(proxy)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).accessShaper(shaper).build();

        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.compileError()).isNull();
        assertThat(executable.sql().sql())
                .isEqualTo("SELECT acct, memo FROM account WHERE acct = '{{enc.PA:110}}' AND memo = 'x'");
        assertThat(executable.sql().proxyParams()).isNull();
    }

    @Test
    void aColumnOnlyAnotherSourceDeclaresIsLeftPlain() {
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                table(PROXY_SOURCE, element("acct", "PA", null)),
                table(OTHER_SOURCE, element("memo", "PM", "PM"))));
        String sql = "SELECT memo FROM account WHERE memo = 'x'";

        EncWrapper.Result onProxy = EncWrapper.wrap(sql, "postgres", EncWrapper.Keys.of(manifest, PROXY_SOURCE));

        assertThat(onProxy.isRejected()).isFalse();
        assertThat(onProxy.sql()).isEqualTo(sql);
        assertThat(onProxy.decryptColumns()).isEmpty();
    }

    @Test
    void anUnknownSourceStillSeesEverySourcesKeys() {
        EncWrapper.Result unknown = EncWrapper.wrap("SELECT acct FROM account WHERE acct = '110'", "postgres",
                EncWrapper.Keys.of(twoSources(), null));

        assertThat(unknown.isRejected()).isTrue();
    }

    // 같은 물리 이름의 semantic table 이 두 소스에 — PROXY 쪽 memo 에는 키가 없고, 다른 쪽에는 acct·memo 에 다른 이름이 남았다.
    private static Map<String, Object> twoSources() {
        return Map.of("semantic_tables", List.of(
                table(PROXY_SOURCE, element("acct", "PA", null), element("memo", null, null)),
                table(OTHER_SOURCE, element("acct", "OTHER", null), element("memo", "PM", "PM"))));
    }

    private static Map<String, Object> table(long source, Map<?, ?>... elements) {
        return Map.of("name", "account", "universe_source_id", source,
                "node_relation", Map.of("alias", "account"), "columns", List.of(elements));
    }

    private static Map<String, Object> element(String column, String encKey, String decKey) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", column);
        e.put("column", column);
        if (encKey != null) e.put("enc_key", encKey);
        if (decKey != null) e.put("dec_key", decKey);
        return e;
    }
}
