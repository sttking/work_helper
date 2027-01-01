package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.sqlast.dialect.Dialect;

/**
 * Purpose: invariant · property — 요청이 실어 온 속성으로 Access Rule 의 자리를 채우는 계약.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>표기가 달라도 같은 속성에 붙는다 — {@code deptCd}·{@code dept_cd}·{@code DeptCd} 가 한 키다.
 *       규칙 쪽 이름도 같다 — 정규화가 접는 표기({@code dept-cd}, 영문 밖 글자)는 규칙에서도 자리로 읽힌다.</li>
 *   <li>값이 하나여도 목록이어도 같은 모양으로 나가고, 빈 목록은 0행을 만든다.</li>
 *   <li>채울 값이 없는 자리는 그대로 남는다 — 그 자리의 처분은 filler 게이트가 정한다.</li>
 *   <li>속성을 안 싣는 호출자에게는 아무것도 달라지지 않는다.</li>
 *   <li>(property) 따옴표·구분자를 품은 값이 SQL 을 깨거나 주입하지 않는다.</li>
 * </ul>
 *
 * Rule: AS-C3, AS-I3a, AS-I3b, AS-I3c
 */
class RequestAttributeFillingTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    @Test
    void 표기가_달라도_같은_속성에_붙는다() {
        RequestAttributes attributes = RequestAttributes.of(Map.of("dept_cd", "1000"));

        assertThat(fill("dept = {{deptCd}}", attributes)).isEqualTo("dept = '1000'");
        assertThat(fill("dept = {{DeptCd}}", attributes)).isEqualTo("dept = '1000'");
        assertThat(fill("dept = {{dept_cd}}", attributes)).isEqualTo("dept = '1000'");
    }

    @Test
    void 규칙_쪽_이름도_정규화가_접는_표기면_자리로_읽힌다() {
        // 들어오는 쪽에서 붙는 표기를 규칙 쪽이 자리로 못 읽으면 조각이 파싱되지 않아 규칙이 거부된다.
        RequestAttributes attributes = RequestAttributes.of(Map.of("dept_cd", "1000", "부서코드", "2000"));

        assertThat(fill("dept = {{dept-cd}}", attributes)).isEqualTo("dept = '1000'");
        assertThat(fill("dept = {{ 부서코드 }}", attributes)).isEqualTo("dept = '2000'");

        ShapeResult shaped = AccessShaper.shape("SELECT * FROM emp_info", "postgres", Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "emp",
                        "node_relation", Map.of("alias", "emp_info"),
                        "columns", List.of(Map.of("name", "dept", "column", "DEPT_NO"),
                                Map.of("name", "team", "column", "TEAM_NO")),
                        "access_rules", List.of(Map.of("type", "where", "enforcement", "mandatory",
                                "expression", "DEPT_NO = {{dept-cd}} OR TEAM_NO = {{부서코드}}")))),
                "expressions", List.of()));

        assertThat(shaped.isApplied()).isTrue();
        assertThat(shaped.getPlaceholders()).containsExactly("{{dept-cd}}", "{{부서코드}}");
    }

    @Test
    void 값이_하나여도_목록이어도_같은_모양으로_나간다() {
        assertThat(fill("dept IN ({{depts}})", RequestAttributes.of(Map.of("depts", List.of("A")))))
                .isEqualTo("dept IN ('A')");
        assertThat(fill("dept IN ({{depts}})",
                RequestAttributes.of(Map.of("depts", List.of("A", "B")))))
                .isEqualTo("dept IN ('A', 'B')");
    }

    @Test
    void 빈_목록은_0행을_만든다() {
        // IN () 는 SQL 이 깨지고, 조건을 빼면 권한이 조용히 열린다 — NULL 은 둘 다 아니다.
        assertThat(fill("dept IN ({{depts}})", RequestAttributes.of(Map.of("depts", List.of()))))
                .isEqualTo("dept IN (NULL)");
    }

    @Test
    void 채울_값이_없는_자리는_그대로_남는다() {
        PlaceholderFiller.Filled filled = PlaceholderFiller.fill(
                "dept = {{deptCd}} AND team = {{teamCd}}",
                RequestAttributes.of(Map.of("deptCd", "1000")), POSTGRES);

        assertThat(filled.sql()).isEqualTo("dept = '1000' AND team = {{teamCd}}");
        assertThat(filled.remaining()).containsExactly("{{teamCd}}");
    }

    @Test
    void 속성을_안_싣는_호출자에게는_아무것도_달라지지_않는다() {
        PlaceholderFiller.Filled filled = PlaceholderFiller.fill(
                "dept = {{deptCd}}", RequestAttributes.empty(), POSTGRES);

        assertThat(filled.sql()).isEqualTo("dept = {{deptCd}}");
        assertThat(filled.remaining()).containsExactly("{{deptCd}}");
        assertThat(filled.filled()).isEmpty();
    }

    @Test
    void 따옴표를_품은_값이_SQL_을_깨지_않는다() {
        assertThat(fill("dept = {{deptCd}}", RequestAttributes.of(Map.of("deptCd", "O'Brien"))))
                .isEqualTo("dept = 'O''Brien'");
        // 값 안의 쉼표는 값의 일부다 — 목록 구분자로 읽히지 않는다.
        assertThat(fill("dept IN ({{depts}})",
                RequestAttributes.of(Map.of("depts", List.of("A,B")))))
                .isEqualTo("dept IN ('A,B')");
    }

    @Test
    void 방언마다_뜻이_갈리는_글자는_채우지_않는다() {
        // 역슬래시는 MySQL 기본 설정에서 이스케이프로 읽히고 PostgreSQL 에서는 글자다 —
        // 한 벌로 안전하게 적을 수 없으므로 못 채운 자리로 남기고 fail-closed 에 맡긴다.
        PlaceholderFiller.Filled filled = PlaceholderFiller.fill("dept = {{deptCd}}",
                RequestAttributes.of(Map.of("deptCd", "A\\B")), POSTGRES);

        assertThat(filled.sql()).isEqualTo("dept = {{deptCd}}");
        assertThat(filled.remaining()).containsExactly("{{deptCd}}");
    }

    @Test
    void BigQuery_는_역슬래시로_이스케이프한다() {
        // GoogleSQL 에서 '' 는 이스케이프가 아니라 문법 오류고, 역슬래시는 항상 이스케이프라 이스케이프해 적을 수 있다.
        Dialect bigquery = Dialect.of("bigquery");

        assertThat(PlaceholderFiller.fill("dept = {{deptCd}}",
                RequestAttributes.of(Map.of("deptCd", "O'Brien")), bigquery).sql())
                .isEqualTo("dept = 'O\\'Brien'");
        assertThat(PlaceholderFiller.fill("dept = {{deptCd}}",
                RequestAttributes.of(Map.of("deptCd", "A\\' OR 1=1 --")), bigquery).sql())
                .isEqualTo("dept = 'A\\\\\\' OR 1=1 --'");
        assertThat(PlaceholderFiller.fill("dept = {{deptCd}}",
                RequestAttributes.of(Map.of("deptCd", "A\nB")), bigquery).remaining())
                .containsExactly("{{deptCd}}");
    }

    @Test
    void 따옴표_안의_토큰은_건드리지_않는다() {
        // 셰이핑 앞에서 심긴 암호화 토큰이 이 모양과 겹친다 — 그것은 채울 변수가 아니라 리터럴이다.
        String sql = "col = '{{enc.policy:value}}'";
        assertThat(fill(sql, RequestAttributes.of(Map.of("encPolicyValue", "x")))).isEqualTo(sql);
    }

    @Test
    void 정규화_후_겹치는_이름은_둘_다_버린다() {
        // 우선순위를 두면 틀린 값이 조용히 이기고, 틀리는 방향이 더 많이 보이는 쪽일 수 있다.
        RequestAttributes attributes = RequestAttributes.of(
                new java.util.LinkedHashMap<>(Map.of("deptCd", "1000", "dept_cd", "2000")));

        assertThat(attributes.values("deptCd")).isNull();
    }

    @Test
    void 겹쳐_버린_이름은_실려_온_이름에서도_빠진다() {
        // 이름만 남으면 names() 로 옮겨 담는 쪽(구독 snapshot, 데이터 surface token)이 null 을 실어 보내고,
        // 받는 쪽은 그것을 빈 목록으로 읽어 "안 실려 옴"(fail-closed)이 "해당 값 없음"으로 바뀐다.
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("deptCd", "1000");
        raw.put("dept_cd", "2000");
        raw.put("userId", "user1");
        RequestAttributes attributes = RequestAttributes.of(raw);

        assertThat(attributes.names()).containsExactly("userId");
        assertThat(attributes.names()).allSatisfy(name -> assertThat(attributes.values(name)).isNotNull());
    }

    private static String fill(String sql, RequestAttributes attributes) {
        return PlaceholderFiller.fill(sql, attributes, POSTGRES).sql();
    }
}
