package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 범위에 공유된 저장 SQL 은 <b>문장</b>을 나누는 것이지 <b>행</b>을 나누는 것이
 * 아니다. 남이 올린 것을 열어 실행해도 권한 모양은 저장 시점이 아니라 실행 시점에, 저장한 사람이
 * 아니라 <b>여는 사람의 신원</b>으로 다시 걸린다.
 *
 * <p>여기가 틀리면 증상이 조용하다 — 문법도 맞고 결과도 나오는데 남의 권한으로 편 행이 나온다.
 *
 * <p>잠그는 것 셋:
 * <ul>
 *   <li>셰이퍼는 여는 사람의 신원으로 만들어진다 — 저장물이 소유자의 권한을 물고 다니지 않는다.</li>
 *   <li>같은 범위의 두 사람에게는 같은 모양이 나온다(identity-blind) — 사람별 차이는 quvi-data 가 아니라
 *       placeholder 를 채우는 downstream 이 만든다. 즉 공유가 셰이핑을 우회시키지 않는다.</li>
 *   <li>채울 filler 가 없는 조합(JDBC 직결 × 실행)에서는 <b>둘 다</b> 거부된다 — 공유물이 "보이지만
 *       못 도는" 상태가 될 수 있고, 그것은 소유자에게도 똑같다(공유가 만든 예외가 아니다).</li>
 * </ul>
 *
 * Rule: AS-A14, AS-I12, CR-I22
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("공유된 저장 SQL 의 권한 셰이핑")
class SharedSavedSqlAccessShapingTest {

    private static final Long CONN_ID = 7L;
    private static final Long UNIVERSE = 42L;
    private static final Long VERSION = 9L;
    private static final String DIALECT = "postgres";

    /** 저장하고 공유한 사람. */
    private static final String OWNER = "u-owner";
    /** 같은 범위에서 그것을 열어 보는 사람. */
    private static final String PEER = "u-peer";

    private static final String SHARED_SQL = "SELECT * FROM emp_info WHERE 1 = 1";

    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private SlVersionService slVersionService;
    @Mock private SemanticService semanticService;
    @Mock private ExecutionUniverseResolver universeResolver;

    private AccessShapingService accessShapingService;

    @BeforeEach
    void setUp() {
        accessShapingService = AccessShapingFixtures.sameSource(sqlServiceFactory, slVersionService, semanticService,
                universeResolver);
        LayerVersion version = mock(LayerVersion.class);
        lenient().when(version.getVersionId()).thenReturn(VERSION);
        lenient().when(slVersionService.findMainVersionForUniverse(UNIVERSE))
                .thenReturn(Optional.of(version));
        // 공유는 한 범위 안의 일이라 두 사람이 푸는 실행 Universe 는 같다.
        lenient().when(universeResolver.resolve(eq(CONN_ID), anyString())).thenReturn(UNIVERSE);
    }

    @Test
    @DisplayName("셰이퍼는 저장한 사람이 아니라 여는 사람의 신원으로 만들어진다")
    void shapingIsBuiltFromTheOpenerNotTheOwner() {
        // 실제 배포에서 두 사람의 manifest 는 같다(quvi-data 는 권한 값을 해석하지 않는다).
        // 여기서 일부러 갈라 두는 것은 *어느 신원이 셰이퍼로 갔는지*를 결과로 관측하기 위해서다.
        rulesFor(OWNER, deptRule("DEPT_NO = 'SALES'"));
        rulesFor(PEER, deptRule("DEPT_NO = 'HR'"));

        AccessShaping asOwner = shape(proxyConnection(), OWNER);
        AccessShaping asPeer = shape(proxyConnection(), PEER);

        assertThat(asOwner.applied()).isTrue();
        assertThat(asOwner.sql()).contains("DEPT_NO = 'SALES'");
        assertThat(asPeer.applied()).isTrue();
        assertThat(asPeer.sql())
                .as("여는 사람의 규칙으로 걸린다 — 저장한 사람의 것이 따라오지 않는다")
                .contains("DEPT_NO = 'HR'")
                .doesNotContain("SALES");
    }

    @Test
    @DisplayName("같은 범위의 두 사람에게는 글자까지 같은 모양이 나온다 — 사람별 차이는 filler 몫")
    void sameUniverseSameShape() {
        // 한 벌의 규칙을 두 사람이 함께 본다 — 이것이 실제 배포의 모습이다.
        rulesFor(OWNER, deptRule("DEPT_NO = {{dept}}"));
        rulesFor(PEER, deptRule("DEPT_NO = {{dept}}"));

        AccessShaping asOwner = shape(proxyConnection(), OWNER);
        AccessShaping asPeer = shape(proxyConnection(), PEER);

        assertThat(asPeer.sql())
                .as("공유가 셰이핑을 우회시키지 않는다 — 모양은 하나다")
                .isEqualTo(asOwner.sql());
        assertThat(asPeer.placeholders())
                .as("사람별로 갈리는 것은 이 토큰을 채우는 게이트웨이 쪽이다")
                .containsExactly("{{dept}}")
                .isEqualTo(asOwner.placeholders());
    }

    @Test
    @DisplayName("채울 filler 가 없으면 여는 사람도 소유자도 함께 거부된다")
    void failClosedIsNotAboutWhoOpensIt() {
        rulesFor(OWNER, deptRule("DEPT_NO = {{dept}}"));
        rulesFor(PEER, deptRule("DEPT_NO = {{dept}}"));

        // JDBC 직결 × 실행 — placeholder 를 채울 주체가 없는 유일한 조합.
        AccessShaping asOwner = shape(jdbcConnection(), OWNER);
        AccessShaping asPeer = shape(jdbcConnection(), PEER);

        assertThat(asOwner.rejected())
                .as("공유물이 못 도는 것은 공유가 만든 예외가 아니다 — 소유자에게도 같다").isTrue();
        assertThat(asPeer.rejected()).isTrue();
        assertThat(asPeer.sql()).as("거부는 원본으로 degrade 하지 않는다").isNull();
    }

    @Test
    @DisplayName("규칙이 없는 배포에서는 공유물도 원본 그대로 나간다")
    void noRulesMeansNoShaping() {
        rulesFor(PEER, Map.of("semantic_tables", List.of(), "expressions", List.of()));

        AccessShaping asPeer = shape(proxyConnection(), PEER);

        assertThat(asPeer.applied()).isFalse();
        assertThat(asPeer.rejected()).isFalse();
        assertThat(asPeer.sqlToExecute(SHARED_SQL)).isEqualTo(SHARED_SQL);
    }

    @Test
    @DisplayName("셰이퍼를 만들지 못하면 원본으로 degrade 하지 않고 거부한다")
    void shaperBuildFailureIsRejectedNotPassedThrough() {
        // 한 DbSource 를 둘 이상의 Universe 가 묶은 배포 — resolve 가 던진다.
        lenient().when(universeResolver.resolve(eq(CONN_ID), anyString()))
                .thenThrow(new IllegalStateException("ambiguous universe"));

        AccessShaping asPeer = shape(proxyConnection(), PEER);

        assertThat(asPeer.rejected())
                .as("규칙이 있는지 알 수 없으면 있는 쪽으로 본다").isTrue();
        assertThat(asPeer.sql()).isNull();
    }

    // -- 조립 ----------------------------------------------------------------

    private AccessShaping shape(DbSource conn, String userId) {
        return accessShapingService.shapeForConnection(
                SHARED_SQL, conn, userId, SqlExecutionOption.EXECUTE, "saved-sql-test");
    }

    /** 이 사람이 여는 순간 실릴 규칙 한 벌. */
    private void rulesFor(String userId, Map<String, Object> manifest) {
        SemanticLayerLoader loader = mock(SemanticLayerLoader.class);
        lenient().when(loader.loadSemanticLayer()).thenReturn(manifest);
        lenient().when(sqlServiceFactory.createAccessShaper(VERSION, userId, DIALECT, semanticService))
                .thenReturn(new AccessShaper(loader, DIALECT));
    }

    /** placeholder 를 게이트웨이가 채우는 transport — 토큰이 SQL 에 남은 채 나간다. */
    private static DbSource proxyConnection() {
        return connection(true);
    }

    /** 직결 — 채울 주체가 없어 placeholder 가 남으면 fail-closed. */
    private static DbSource jdbcConnection() {
        return connection(false);
    }

    private static DbSource connection(boolean proxy) {
        DbSource conn = mock(DbSource.class);
        lenient().when(conn.getId()).thenReturn(CONN_ID);
        lenient().when(conn.resolveDialect()).thenReturn(DIALECT);
        lenient().when(conn.isProxy()).thenReturn(proxy);
        return conn;
    }

    /** {@code emp_info.DEPT_NO} 한 컬럼에 mandatory 규칙 하나 — {@code AccessShaperTest} 와 같은 모양. */
    private static Map<String, Object> deptRule(String expression) {
        return Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "emp",
                        "node_relation", Map.of("alias", "emp_info"),
                        "columns", List.of(Map.of("name", "dept", "column", "DEPT_NO")),
                        "access_rules", List.of(Map.of(
                                "type", "where",
                                "enforcement", "mandatory",
                                "expression", expression)))),
                "expressions", List.of());
    }
}
