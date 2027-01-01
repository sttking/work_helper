package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 열 Access Rule 의 placeholder 도 <b>filler 게이트를 그대로 지난다</b>.
 * 채울 주체가 없는 조합(JDBC 직결 × 실행 모드)에 {@code {{cols}}} 가 남으면 미필터 실행 대신
 * 거부한다.
 *
 * <p>여기를 CLS 만 예외로 두고 싶어지는 자리가 하나 있다 — 목록이 안 채워져도 SQL 은 문법상
 * 그럴듯해 보이기 때문이다. 하지만 채워지지 않은 목록은 컬럼 이름이 아니라 {@code {{cols}}} 라는
 * 문자열이고, 그것이 통과하면 뷰의 투영이 무엇이 될지 아무도 모르는 채 실행된다.
 *
 * <p>{@code AccessShaper} 부터 실제로 태우는 이유는 게이트가 보는 것이 rule type 이 아니라
 * <b>최종 SQL 에 남은 토큰</b>이라서다 — 셰이핑이 토큰을 남기지 않으면 게이트가 맞아도 소용이 없다.
 *
 * Rule: AS-A3, AS-A10, AS-C3, AS-I3c, AS-I4, PX-I4
 */
@DisplayName("열 권한 placeholder 의 filler 게이트")
class AccessColumnRuleFillerGateTest {

    private static final Map<String, Object> COLUMN_RULE = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "assets",
                    "node_relation", Map.of("alias", "assets"),
                    "columns", List.of(Map.of("name", "asset_code", "column", "ASSET_CODE")),
                    "access_rules", List.of(Map.of("type", "column", "enforcement", "mandatory",
                            "expression", "{{cols}}")))),
            "expressions", List.of());

    private static final Map<String, Object> LITERAL_RULE = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "assets",
                    "node_relation", Map.of("alias", "assets"),
                    "columns", List.of(Map.of("name", "asset_code", "column", "ASSET_CODE")),
                    "access_rules", List.of(Map.of("type", "column", "enforcement", "mandatory",
                            "expression", "asset_code")))),
            "expressions", List.of());

    private static AccessShaper shaperOf(Map<String, Object> manifest) {
        return new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");
    }

    private static AccessShaping shape(Map<String, Object> manifest, ConnectionType type,
                                    SqlExecutionOption option) {
        return shape(manifest, type, option, RequestAttributes.empty());
    }

    private static AccessShaping shape(Map<String, Object> manifest, ConnectionType type,
                                    SqlExecutionOption option, RequestAttributes attributes) {
        return AccessShapingFixtures.sameSource().shape(
                "SELECT * FROM assets", shaperOf(manifest),
                DbSource.builder().connectionType(type).build(), option, "test", attributes);
    }

    @Test
    @DisplayName("JDBC 직결 × 실행 모드 — {{cols}} 가 남으면 거부한다")
    void jdbcExecuteWithRemainingColumnPlaceholderIsRejected() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.JDBC, SqlExecutionOption.EXECUTE);

        assertThat(shaping.rejected()).isTrue();
        assertThat(shaping.reason()).contains("placeholder");
    }

    @Test
    @DisplayName("PROXY 실행 모드 — 게이트웨이가 filler 라 토큰째 위임한다")
    void proxyExecuteDelegatesTheTokenToTheGateway() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.PROXY, SqlExecutionOption.EXECUTE);

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sqlToExecute("SELECT * FROM assets"))
                .isEqualTo("SELECT * FROM (SELECT {{cols}} FROM assets) assets");
        assertThat(shaping.placeholders()).containsExactly("{{cols}}");
    }

    @Test
    @DisplayName("NO_EXECUTION — hand-off 받은 호출자가 filler 라 통과한다")
    void handOffPassesTheTokenToTheCaller() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.JDBC,
                SqlExecutionOption.NO_EXECUTION);

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.placeholders()).containsExactly("{{cols}}");
    }

    @Test
    @DisplayName("JDBC 직결 × 실행 모드 — 모델의 컬럼이 아닌 이름이 와서 안 채운 자리를 값으로 다시 채우지 않고 거부한다")
    void jdbcExecuteRejectsColumnPlaceholderTheIdentifierFillRefused() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.JDBC, SqlExecutionOption.EXECUTE,
                RequestAttributes.of(Map.of("cols", List.of("asset_code", "bogus"))));

        assertThat(shaping.rejected()).isTrue();
        assertThat(shaping.reason()).contains("placeholder");
    }

    @Test
    @DisplayName("JDBC 직결 × 실행 모드 — 빈 목록으로 안 채운 자리를 NULL 로 채우지 않고 거부한다")
    void jdbcExecuteRejectsEmptyColumnList() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.JDBC, SqlExecutionOption.EXECUTE,
                RequestAttributes.of(Map.of("cols", List.of())));

        assertThat(shaping.rejected()).isTrue();
    }

    @Test
    @DisplayName("PROXY 실행 모드 — 식별자 채우기가 거절한 자리는 토큰째 게이트웨이로 간다")
    void proxyExecuteDelegatesTheRefusedColumnPlaceholder() {
        AccessShaping shaping = shape(COLUMN_RULE, ConnectionType.PROXY, SqlExecutionOption.EXECUTE,
                RequestAttributes.of(Map.of("cols", List.of("asset_code", "bogus"))));

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sqlToExecute("SELECT * FROM assets"))
                .isEqualTo("SELECT * FROM (SELECT {{cols}} FROM assets) assets");
        assertThat(shaping.placeholders()).containsExactly("{{cols}}");
    }

    @Test
    @DisplayName("리터럴 목록형은 게이트를 지나 실행된다 — 결과 컬럼이 조용히 좁혀지는 쪽이다")
    void literalListRunsOnJdbcExecute() {
        // placeholder 형과의 의도된 비대칭이다. 리터럴 조각은 배포 고정 정책이라 조회자마다 갈릴
        // 것이 없고, 알린다면 매 질문마다 알려야 한다.
        AccessShaping shaping = shape(LITERAL_RULE, ConnectionType.JDBC, SqlExecutionOption.EXECUTE);

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sqlToExecute("SELECT * FROM assets"))
                .isEqualTo("SELECT * FROM (SELECT ASSET_CODE FROM assets) assets");
        assertThat(shaping.placeholders()).isEmpty();
    }
}
