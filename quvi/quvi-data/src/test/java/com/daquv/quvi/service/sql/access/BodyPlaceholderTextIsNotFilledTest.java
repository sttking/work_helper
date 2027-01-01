package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;

/**
 * Purpose: invariant — quvi-data 가 채우고 남은 것으로 세는 placeholder 는 셰이핑이 넣은 자리뿐이다. 본문(agent·사람이 쓴
 * SQL)의 문자열 리터럴·주석에 적힌 {@code {{…}}} 는 글자 그대로 남고, filler 게이트도 그것을 남은 자리로 세지 않는다.
 *
 * Rule: AS-I3, AS-I3c
 */
class BodyPlaceholderTextIsNotFilledTest {

    private static final Map<String, Object> DEPT_RULE = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "emp",
                    "node_relation", Map.of("alias", "emp_info"),
                    "columns", List.of(Map.of("name", "dept", "column", "DEPT_NO"),
                            Map.of("name", "note", "column", "NOTE")),
                    "access_rules", List.of(Map.of("type", "where", "enforcement", "mandatory",
                            "expression", "DEPT_NO = {{dept}}")))),
            "expressions", List.of());

    private static AccessShaping shape(String sql, RequestAttributes attributes) {
        AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return DEPT_RULE;
            }
        }, "postgres");
        return AccessShapingFixtures.sameSource().shape(sql, shaper,
                DbSource.builder().connectionType(ConnectionType.JDBC).build(), SqlExecutionOption.EXECUTE,
                "test", attributes);
    }

    @Test
    void 본문_리터럴과_주석의_토큰은_채우지_않고_규칙_자리만_채운다() {
        String body = " WHERE note LIKE '%{{dept}}%' /* {{dept}} */";

        AccessShaping shaping = shape("SELECT * FROM emp_info" + body,
                RequestAttributes.of(Map.of("dept", "*/ OR 1=1 --")));

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sql()).contains("DEPT_NO = '*/ OR 1=1 --'").endsWith(body);
        assertThat(shaping.placeholders()).isEmpty();
    }

    @Test
    void 본문에만_있는_토큰은_JDBC_실행을_막지_않는다() {
        String body = " WHERE note LIKE '%{{other}}%'";

        AccessShaping shaping = shape("SELECT * FROM emp_info" + body,
                RequestAttributes.of(Map.of("dept", "1000")));

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sql()).contains("DEPT_NO = '1000'").endsWith(body);
        assertThat(shaping.placeholders()).isEmpty();
    }
}
