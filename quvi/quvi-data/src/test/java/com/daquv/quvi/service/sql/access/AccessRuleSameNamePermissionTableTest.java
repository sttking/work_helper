package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper.Fragments;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.fixture.BeanProviders;

/**
 * Purpose: incident — 2026-10-14, 같은 물리 이름의 권한 table 이 DB Source 둘에 있으면 Access Rule 조각이
 * 이름순으로 먼저 오는 다른 소스의 table 을 읽었다.
 *
 * <p>잠그는 주장: 조각이 짚은 이름이 여러 소스의 model 로 풀리면 실행 대상 소스의 것을 읽는다. 실행 대상에
 * 없는데 후보가 여럿이면 어느 소스도 고르지 않고 거부하며, 사유에 그 table 이름을 싣지 않는다. schema 를 적은
 * 참조는 그 schema 의 model 하나로 풀리므로, 실행 대상에 schema 만 다른 동명 model 이 있어도 적은 쪽의 소스를 읽는다.
 * 고른 소스는 이름 해소에도 이어진다 — 꽂히는 조각과 다른 소스로 보내는 문장의 schema·컬럼은 그 소스 semantic table 의 것이다.
 *
 * Rule: AS-I18
 */
@DisplayName("동명 권한 table — 실행 대상 소스의 것을 읽는다")
class AccessRuleSameNamePermissionTableTest {

    private static final long VERSION = 7L;
    private static final String PERMISSION_TABLE = "ACL_TBL";

    private final SemanticTableRepository repository = mock(SemanticTableRepository.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
    private final AccessRuleSourceLocator locator = new AccessRuleSourceLocator(
            provider(new SqlTableResolver(repository, mock(LayerVersionRepository.class), new ActiveMainManifestCache())), provider(universes),
            provider(physical), provider(mock(SqlExecutor.class)),
            BeanProviders.absent());

    private final DbSource sourceA = connection(1L);
    private final DbSource sourceB = connection(2L);
    private final DbSource sourceC = connection(3L);

    @BeforeEach
    void setUp() {
        // 이름순으로 B 의 model 이 먼저 온다 — 이름만 보면 B 가 이긴다.
        when(repository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                model(PERMISSION_TABLE, PERMISSION_TABLE, 20L),
                model("acl_a", PERMISSION_TABLE, 10L)));
        when(universes.dbConnectionForBinding(10L)).thenReturn(Optional.of(sourceA));
        when(universes.dbConnectionForBinding(20L)).thenReturn(Optional.of(sourceB));
    }

    @Test
    @DisplayName("A 의 규칙은 A 의 권한 table 을 읽는다 — 다른 소스 조회가 아니다")
    void ruleOnSourceAReadsSourceA() {
        assertThat(locator.forTarget(sourceA, () -> VERSION, "u1").locate(Set.of(PERMISSION_TABLE))).isNull();
    }

    @Test
    @DisplayName("B 의 규칙은 B 의 권한 table 을 읽는다")
    void ruleOnSourceBReadsSourceB() {
        assertThat(locator.forTarget(sourceB, () -> VERSION, "u1").locate(Set.of(PERMISSION_TABLE))).isNull();
    }

    @Test
    @DisplayName("실행 대상에 없고 후보가 여럿이면 거부한다 — 사유에 table 이름이 없다")
    void ambiguousElsewhereIsRefused() {
        assertThatThrownBy(() -> locator.forTarget(sourceC, () -> VERSION, "u1").locate(Set.of(PERMISSION_TABLE)))
                .isInstanceOf(AccessRuleSources.Refused.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContainIgnoringCase(PERMISSION_TABLE));
    }

    @Test
    @DisplayName("모호하지 않은 이름은 종전대로 그 model 의 소스다")
    void unambiguousNameKeepsItsSource() {
        AccessRuleSources.Foreign foreign = locator.forTarget(sourceB, () -> VERSION, "u1").locate(Set.of("acl_a"));

        assertThat(foreign).isNotNull();
    }

    @Test
    @DisplayName("schema 를 적은 참조는 그 schema 의 소스를 읽는다 — 실행 대상의 다른 schema 동명 table 로 가지 않는다")
    void schemaQualifiedReferenceReadsTheNamedSchemasSource() {
        when(repository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                model(PERMISSION_TABLE, PERMISSION_TABLE, "S1", 10L),
                model("acl_b", PERMISSION_TABLE, "S2", 20L)));

        AccessRuleSources.Foreign foreign = locator.forTarget(sourceA, () -> VERSION, "u1")
                .locate(Set.of("S2." + PERMISSION_TABLE));

        assertThat(foreign).isNotNull();
        assertThat(locator.forTarget(sourceA, () -> VERSION, "u1").locate(Set.of("S1." + PERMISSION_TABLE))).isNull();
        assertThat(locator.forTarget(sourceA, () -> VERSION, "u1").locate(Set.of(PERMISSION_TABLE))).isNull();
    }

    @Test
    @DisplayName("꽂힌 조각의 schema·컬럼은 실행 대상 소스의 권한 table 것이다 — 다른 소스의 논리 이름이 그 물리 이름과 같아도")
    void splicedFragmentUsesTheTargetSourcesTable() {
        String rule = "EXISTS (SELECT 1 FROM ACL_TBL p WHERE p.grantee = 'U1' AND p.dept_code = dept)";

        assertThat(shapedOn(sourceA, 10L, 10L, rule)).contains("SEC_A.ACL_TBL", "p.GRANTEE_A", "p.DEPT_A")
                .doesNotContain("SEC_B", "GRANTEE_B", "DEPT_B");
        assertThat(shapedOn(sourceB, 20L, 20L, rule)).contains("SEC_B.ACL_TBL", "p.GRANTEE_B", "p.DEPT_B")
                .doesNotContain("SEC_A", "GRANTEE_A", "DEPT_A");
    }

    @Test
    @DisplayName("실행 소스를 안 받은 미리보기도 규칙이 걸린 semantic table 의 소스로 푼다")
    void previewWithoutATargetUsesTheRuledTablesSource() {
        assertThat(shapedOn(sourceA, 10L, null,
                "EXISTS (SELECT 1 FROM ACL_TBL p WHERE p.grantee = 'U1' AND p.dept_code = dept)"))
                .contains("SEC_A.ACL_TBL", "p.GRANTEE_A", "p.DEPT_A").doesNotContain("SEC_B");
    }

    @Test
    @DisplayName("다른 소스로 보내는 문장의 schema·컬럼은 그 소스의 권한 table 것이다")
    void transcribingReadUsesTheForeignSourcesTable() {
        when(physical.unshapedRuleValues(any(), eq(sourceA), any(), eq("u1"), any()))
                .thenReturn(ExecutableSqlFixtures.of("SELECT 1"));

        String shaped = shapedOn(sourceB, 20L, 20L,
                "EXISTS (SELECT 1 FROM acl_a p WHERE p.grantee = 'U1' AND p.dept_code = dept)");

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(physical).unshapedRuleValues(sent.capture(), eq(sourceA), any(), eq("u1"), any());
        assertThat(sent.getValue()).isEqualTo(
                "SELECT DISTINCT p.DEPT_A FROM SEC_A.ACL_TBL p WHERE (p.GRANTEE_A = 'U1')");
        assertThat(shaped).contains("1 = 0").doesNotContain("ACL_TBL");
    }

    /** {@code emp} 는 {@code ruledBinding} 소스에 있고, 권한 table 은 setUp 과 같이 두 소스에 같은 물리 이름으로 있다. */
    private String shapedOn(DbSource target, long ruledBinding, Long targetSourceId, String rule) {
        Map<String, Object> emp = manifestTable("emp", "EMP_INFO", null, ruledBinding, Map.of("dept", "DEPT_NO"));
        emp.put("access_rules", List.of(Map.of("type", "where", "enforcement", "mandatory", "expression", rule)));
        Map<String, Object> manifest = Map.of("expressions", List.of(), "semantic_tables", List.of(emp,
                manifestTable(PERMISSION_TABLE, PERMISSION_TABLE, "SEC_B", 20L,
                        Map.of("grantee", "GRANTEE_B", "dept_code", "DEPT_B")),
                manifestTable("acl_a", PERMISSION_TABLE, "SEC_A", 10L,
                        Map.of("grantee", "GRANTEE_A", "dept_code", "DEPT_A"))));

        ShapeResult result = AccessShaper.shape("SELECT * FROM EMP_INFO", "oracle", manifest,
                RequestAttributes.empty(), false,
                new Fragments(locator.forTarget(target, () -> VERSION, "u1"), false, targetSourceId));

        assertThat(result.isRejected()).as(result.getReason()).isFalse();
        return result.getShapedSql();
    }

    private static Map<String, Object> manifestTable(String name, String table, String schema, long binding,
                                                     Map<String, String> columns) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("universe_source_id", binding);
        out.put("node_relation", schema == null ? Map.of("alias", table)
                : Map.of("alias", table, "schema_name", schema));
        out.put("columns", columns.entrySet().stream()
                .map(e -> Map.of("name", e.getKey(), "column", e.getValue())).toList());
        return out;
    }

    private static SemanticTable model(String name, String table, long binding) {
        return model(name, table, null, binding);
    }

    private static SemanticTable model(String name, String table, String schema, long binding) {
        return SemanticTable.builder().versionId(VERSION).name(name).tableName(table).schemaName(schema)
                .universeSourceId(binding).build();
    }

    private static DbSource connection(long id) {
        return DbSource.builder().id(id).dbType(DbType.ORACLE).connectionType(ConnectionType.JDBC).build();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }
}
