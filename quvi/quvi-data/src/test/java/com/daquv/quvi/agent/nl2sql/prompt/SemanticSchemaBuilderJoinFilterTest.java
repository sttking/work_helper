package com.daquv.quvi.agent.nl2sql.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose:
 * <ul>
 *   <li><b>boundary</b> — join 을 model 에 귀속시키는 식별자 판정의 경계: 단어 경계, 대소문자,
 *       논리명/물리명. 이름 하나가 다른 이름의 부분 문자열이거나 케이스 관례가 다른 것만으로
 *       무관한 조인절이 실리거나 정당한 조인절이 빠지면 안 된다.</li>
 *   <li><b>invariant</b> — join 귀속은 model 이름·물리 tableName 만 근거로 본다. 공유 컬럼명으로
 *       끌려온 남의 조인절은 걷어낼 자리가 뒤에 없어서 아예 싣지 않는다. {@code /* *}{@code /} 주석은
 *       설명이라 그 안의 이름은 근거가 아니다. 문자열 리터럴 안의 이름을 구분하지 못하는 것은 알려진
 *       한계이며 그 상태를 잠근다.</li>
 *   <li><b>refactor-safety</b> — manifest(join_graph) 입력 → {expr, description} 출력의
 *       behavior-level 잠금(dedup, 순서, null-safe, 필터 없음=전량). 순수 static 함수라 mock 없음.</li>
 * </ul>
 * (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SL-I54
 */
class SemanticSchemaBuilderJoinFilterTest {

    private Map<String, Object> manifestWithEdges(List<Map<String, Object>> edges) {
        return manifestWithEdges(List.of(), edges);
    }

    private Map<String, Object> manifestWithEdges(List<Map<String, Object>> models,
                                                  List<Map<String, Object>> edges) {
        Map<String, Object> joinGraph = new LinkedHashMap<>();
        joinGraph.put("edges", edges);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", models);
        manifest.put("join_graph", joinGraph);
        return manifest;
    }

    /** edge 는 name 과 expr 두 필드다 — 설명은 expr 안 주석이다. */
    private Map<String, Object> edge(String expr, String name) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("expr", expr);
        return e;
    }

    /** 물리 tableName 은 manifest 상 {@code node_relation.alias} 에 산다. */
    private Map<String, Object> model(String name, String physicalTable, String... semanticColumnColumns) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", physicalTable);
        m.put("node_relation", nodeRelation);
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String column : semanticColumnColumns) {
            Map<String, Object> el = new LinkedHashMap<>();
            el.put("name", column);
            el.put("column", column);
            elements.add(el);
        }
        m.put("columns", elements);
        return m;
    }

    private List<String> exprs(List<Map<String, Object>> joins) {
        return joins.stream().map(j -> (String) j.get("expr")).toList();
    }

    // ===== boundary — 식별자 판정의 경계 =====

    @Test
    @DisplayName("model 이름이 다른 이름의 부분 문자열이어도 그 edge 는 안 실린다")
    void doesNotMatchAcrossIdentifierBoundary() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("aicfo_cash", "aicfo_cash", "cust_no"),
                        model("aicfo_cash_position", "aicfo_cash_position", "cust_no")),
                List.of(edge("INNER JOIN aicfo_cash_position p ON p.acct_no = aicfo_acct.acct_no", "무관"),
                        edge("INNER JOIN aicfo_acct a ON a.cust_no = aicfo_cash.cust_no", "잔액-계좌")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("aicfo_cash"));

        assertThat(exprs(joins))
                .containsExactly("INNER JOIN aicfo_acct a ON a.cust_no = aicfo_cash.cust_no");
    }

    @Test
    @DisplayName("edge 가 대문자 관례로 쓰였어도 실린다 — 케이스 한 글자로 조인절을 잃지 않는다")
    void matchesRegardlessOfCase() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("aicfo_get_acct_info", "aicfo_get_acct_info", "cust_no")),
                List.of(edge("LEFT JOIN MIS_EMP ON AICFO_GET_ACCT_INFO.CUST_NO = MIS_EMP.cust_no", "계좌-사원")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("aicfo_get_acct_info"));

        assertThat(exprs(joins))
                .containsExactly("LEFT JOIN MIS_EMP ON AICFO_GET_ACCT_INFO.CUST_NO = MIS_EMP.cust_no");
    }

    @Test
    @DisplayName("edge 가 논리명 대신 물리 tableName 으로 쓰였어도 실린다")
    void matchesPhysicalTableName() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("잔액모델", "aicfo_cash", "cust_no")),
                List.of(edge("INNER JOIN aicfo_acct a ON a.cust_no = aicfo_cash.cust_no", "잔액-계좌"),
                        edge("INNER JOIN mis_emp e ON e.emp_no = mis_prj.emp_no", "무관")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("잔액모델"));

        assertThat(exprs(joins))
                .containsExactly("INNER JOIN aicfo_acct a ON a.cust_no = aicfo_cash.cust_no");
    }

    // ===== invariant — 귀속 근거, 그리고 알려진 한계 =====

    @Test
    @DisplayName("공유 컬럼명만 겹치는 남의 edge 는 안 실린다")
    void ignoresSharedColumnNames() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("Orders", "orders", "cust_no"),
                        model("Customers", "customers", "cust_no"),
                        model("Products", "products", "cust_no")),
                List.of(edge("INNER JOIN Products ON Customers.cust_no = Products.cust_no", "고객-상품")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("Orders"));

        assertThat(joins).isEmpty();
    }

    @Test
    @DisplayName("build() 의 묶음 joins 도 같은 규칙이다 — 응답 안팎이 갈리지 않는다")
    void groupJoinsUseSameRule() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("Orders", "orders", "cust_no"),
                        model("Customers", "customers", "cust_no")),
                List.of(edge("INNER JOIN Customers ON Customers.cust_no = Orders.cust_no", "주문-고객"),
                        edge("INNER JOIN Products ON Customers.cust_no = Products.cust_no", "고객-상품")));
        manifest.put("expressions", List.of());

        Map<String, Object> group = SemanticSchemaBuilder.build(manifest, List.of("Orders"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groupJoins = (List<Map<String, Object>>) group.get("joins");
        assertThat(exprs(groupJoins))
                .containsExactly("INNER JOIN Customers ON Customers.cust_no = Orders.cust_no");
        assertThat(exprs(SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("Orders"))))
                .isEqualTo(exprs(groupJoins));
    }

    @Test
    @DisplayName("/* */ 주석(설명) 안에만 나온 model 이름으로는 edge 가 안 실린다")
    void blockCommentMentionDoesNotMatch() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("Orders", "orders", "cust_no")),
                List.of(edge("/* Orders 와 함께 읽는다 */ INNER JOIN Products ON Customers.cust_no = Products.cust_no",
                        "고객-상품")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("Orders"));

        assertThat(joins).isEmpty();
    }

    @Test
    @DisplayName("알려진 한계: 문자열 리터럴 안의 model 이름도 참조로 본다")
    void literalMentionStillMatches() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("aicfo_cash", "aicfo_cash", "cust_no")),
                List.of(edge("INNER JOIN t ON t.src = 'aicfo_cash' AND t.x = u.y", "리터럴 언급")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("aicfo_cash"));

        // 실제 참조와 리터럴을 가르려면 AST 가 필요하고, join edge 는 두 model 을 잇는 것이라
        // expression 의 scope 규칙을 그대로 쓸 수 없다 — 이 오탐은 의도적으로 남아 있다.
        assertThat(joins).hasSize(1);
    }

    @Test
    @DisplayName("manifest 의 model 로 안 풀리는 요청 이름은 이름 원문이 토큰이 된다")
    void unresolvedRequestedNameFallsBackToRawToken() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("Orders", "orders", "amount")),
                List.of(edge("LEFT JOIN MIS_EMP_INFO ON MIS_PRJ_INFO.emp_id = MIS_EMP_INFO.emp_no", "프로젝트-사원"),
                        edge("LEFT JOIN ETC_TABLE ON ETC_TABLE.a = OTHER.b", "무관")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("MIS_PRJ_INFO"));

        assertThat(exprs(joins))
                .containsExactly("LEFT JOIN MIS_EMP_INFO ON MIS_PRJ_INFO.emp_id = MIS_EMP_INFO.emp_no");
    }

    // ===== refactor-safety — manifest → 출력 =====

    @Test
    @DisplayName("model 인자 매칭: expr 에 모델명이 등장하는 edge 만 반환")
    void filtersToMatchingTable() {
        Map<String, Object> manifest = manifestWithEdges(List.of(
                edge("LEFT JOIN MIS_EMP_INFO ON MIS_PRJ_INFO.emp_id = MIS_EMP_INFO.emp_no", "프로젝트-사원"),
                edge("LEFT JOIN ETC_TABLE ON ETC_TABLE.a = OTHER.b", "무관")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("MIS_PRJ_INFO"));

        assertThat(joins).hasSize(1);
        assertThat(joins.get(0)).containsEntry("expr",
                "LEFT JOIN MIS_EMP_INFO ON MIS_PRJ_INFO.emp_id = MIS_EMP_INFO.emp_no");
        assertThat(joins.get(0)).containsEntry("name", "프로젝트-사원");
    }

    @Test
    @DisplayName("미매칭 model: 빈 리스트")
    void excludesNonMatching() {
        Map<String, Object> manifest = manifestWithEdges(List.of(
                edge("LEFT JOIN A ON A.x = B.y", null)));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("NONEXISTENT"));

        assertThat(joins).isEmpty();
    }

    @Test
    @DisplayName("tables null/empty: 전체 edge 반환")
    void returnsAllWhenNoFilter() {
        Map<String, Object> manifest = manifestWithEdges(List.of(
                edge("JOIN A ON A.x = B.y", "n1"),
                edge("JOIN C ON C.x = D.y", "n2")));

        assertThat(SemanticSchemaBuilder.filterJoinsByTables(manifest, null)).hasSize(2);
        assertThat(SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of())).hasSize(2);
    }

    @Test
    @DisplayName("같은 이름의 edge 는 한 항목이다 (dedup by name)")
    void dedupsByName() {
        Map<String, Object> manifest = manifestWithEdges(List.of(
                edge("JOIN A ON A.x = B.y", "first"),
                edge("JOIN A ON A.x = B.y", "first")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, null);

        assertThat(joins).hasSize(1);
        assertThat(joins.get(0)).containsEntry("name", "first");
    }

    @Test
    @DisplayName("본문이 같아도 이름이 다른 join 은 서로 다른 항목이라 둘 다 나온다")
    void keepsSameBodyJoinsWithDifferentNames() {
        Map<String, Object> manifest = manifestWithEdges(List.of(
                edge("JOIN A ON A.x = B.y", "first"),
                edge("JOIN A ON A.x = B.y", "second")));

        List<Map<String, Object>> joins =
                SemanticSchemaBuilder.filterJoinsByTables(manifest, null);

        assertThat(joins).extracting(j -> j.get("name")).containsExactly("first", "second");
    }

    @Test
    @DisplayName("이름이 같은 edge 를 걸러도 출력 순서는 edge 입력 순서다")
    void keepsEdgeInputOrderAfterDedup() {
        Map<String, Object> manifest = manifestWithEdges(
                List.of(model("A", "a"), model("C", "c")),
                List.of(edge("JOIN A ON A.x = B.y", "first"),
                        edge("JOIN C ON C.x = D.y", "second"),
                        edge("JOIN A ON A.x = B.y", "first")));

        assertThat(exprs(SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("A", "C"))))
                .containsExactly("JOIN A ON A.x = B.y", "JOIN C ON C.x = D.y");
        assertThat(exprs(SemanticSchemaBuilder.filterJoinsByTables(manifest, null)))
                .containsExactly("JOIN A ON A.x = B.y", "JOIN C ON C.x = D.y");
    }

    @Test
    @DisplayName("join_graph 없음(null): 빈 리스트 — NPE 없이 null-safe")
    void nullSafeWhenNoJoinGraph() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        // serializeJoinGraph 는 join 이 없으면 join_graph 를 null 로 둔다

        assertThat(SemanticSchemaBuilder.filterJoinsByTables(manifest, List.of("X"))).isEmpty();
    }
}
