package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;

/**
 * Purpose: invariant — 열 제한 규칙은 막을 열만 적고, 그 열은 조건이 참인 요청자만 본다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>조건이 참이 아닌 요청자의 뷰에서는 막을 열만 빠지고 나머지 열은 그대로 남는다.</li>
 *   <li>조건을 판정할 수 없으면(속성이 안 왔다) 막는다.</li>
 *   <li>조건이 참인 요청자에게는 아무것도 다시 쓰지 않는다.</li>
 *   <li>막은 열을 짚은 질의는 실행 전에 거부되고, 별칭으로 이름을 바꿔 읽어도 막힌다.</li>
 *   <li>에이전트가 읽는 카탈로그에서도 그 요청자에게 막은 열이 빠진다.</li>
 *   <li>없는 열을 막겠다고 적었거나, 다 막아 남는 열이 없으면 거부한다.</li>
 * </ul>
 *
 * Rule: AS-I20
 */
class AccessColumnConditionTest {

    private static final String OPERATORS = "'quvi-operators' IN ({{groups}})";

    private static Map<String, Object> manifest(Map<String, Object>... rules) {
        List<Object> elements = new ArrayList<>();
        elements.add(element("assetCode", "ASSET_CODE"));
        elements.add(element("status", "STATUS"));
        elements.add(element("purchaseAmount", "PURCHASE_AMOUNT"));
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", "assets");
        model.put("node_relation", Map.of("alias", "asset_info"));
        model.put("columns", elements);
        model.put("access_rules", List.of(rules));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        manifest.put("expressions", List.of());
        return manifest;
    }

    private static Map<String, Object> element(String name, String column) {
        return Map.of("name", name, "column", column);
    }

    private static Map<String, Object> hide(String columns, String condition) {
        return Map.of("type", "column", "enforcement", "mandatory", "expression", columns,
                "condition", condition);
    }

    private static Map<String, Object> visibleList(String columns) {
        return Map.of("type", "column", "enforcement", "mandatory", "expression", columns);
    }

    private static RequestAttributes groups(String... values) {
        return RequestAttributes.of(Map.of("groups", List.of(values)));
    }

    private static ShapeResult shape(String sql, Map<String, Object> manifest, RequestAttributes attributes) {
        return AccessShaper.shape(sql, "postgres", manifest, attributes, true);
    }

    @Test
    void 조건이_거짓인_요청자의_뷰에서는_막을_열만_빠진다() {
        ShapeResult result = shape("SELECT * FROM asset_info",
                manifest(hide("purchaseAmount", OPERATORS)), groups("staff"));

        assertThat(result.getShapedSql())
                .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM asset_info) asset_info");
    }

    @Test
    void 속성이_안_오면_막는다() {
        ShapeResult noGroups = shape("SELECT * FROM asset_info",
                manifest(hide("PURCHASE_AMOUNT", OPERATORS)), RequestAttributes.of(Map.of()));
        ShapeResult noAttributes = shape("SELECT * FROM asset_info",
                manifest(hide("PURCHASE_AMOUNT", OPERATORS)), null);

        assertThat(noGroups.getShapedSql()).doesNotContain("PURCHASE_AMOUNT");
        assertThat(noAttributes.getShapedSql()).doesNotContain("PURCHASE_AMOUNT");
    }

    @Test
    void 조건이_참인_요청자에게는_다시_쓰지_않는다() {
        ShapeResult result = shape("SELECT * FROM asset_info",
                manifest(hide("PURCHASE_AMOUNT", OPERATORS)), groups("staff", "quvi-operators"));

        assertThat(result.isRejected()).isFalse();
        assertThat(result.isApplied()).isFalse();
        assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM asset_info");
    }

    @Test
    void 막은_열을_짚으면_실행_전에_거부한다() {
        ShapeResult result = shape("SELECT ASSET_CODE FROM asset_info WHERE PURCHASE_AMOUNT > 100",
                manifest(hide("PURCHASE_AMOUNT", OPERATORS)), groups("staff"));

        assertThat(result.isRejected()).isTrue();
        // semantic 이름으로 말하고, 물리 이름이 다르면 괄호로 붙인다.
        assertThat(result.getDeniedColumns()).containsExactly("assets.purchaseAmount (asset_info.PURCHASE_AMOUNT)");
        assertThat(result.getReason()).contains("assets.purchaseAmount (asset_info.PURCHASE_AMOUNT)");
    }

    @Test
    void 보이는_열_목록과_함께면_그_목록에서_막을_열을_뺀다_별칭으로_바꿔_읽어도() {
        ShapeResult result = shape("SELECT * FROM asset_info",
                manifest(visibleList("ASSET_CODE, PURCHASE_AMOUNT AS amount"),
                        hide("PURCHASE_AMOUNT", OPERATORS)),
                groups("staff"));

        assertThat(result.getShapedSql())
                .isEqualTo("SELECT * FROM (SELECT ASSET_CODE FROM asset_info) asset_info");
    }

    @Test
    void 카탈로그에서도_그_요청자에게_막은_열이_빠진다() {
        Map<String, Object> rules = manifest(hide("PURCHASE_AMOUNT", OPERATORS));

        assertThat(columnNames(AccessColumnVisibility.withNarrowedColumns(rules, groups("staff"))))
                .containsExactly("assetCode", "status");
        assertThat(columnNames(AccessColumnVisibility.withNarrowedColumns(rules, groups("quvi-operators"))))
                .containsExactly("assetCode", "status", "purchaseAmount");
    }

    @Test
    void 없는_열을_막겠다고_적으면_거부한다() {
        ShapeResult result = shape("SELECT * FROM asset_info",
                manifest(hide("PURCHASE_AMT", OPERATORS)), groups("staff"));

        assertThat(result.isRejected()).isTrue();
        assertThat(result.getInvalidColumns()).containsExactly("PURCHASE_AMT");
    }

    @Test
    void 다_막아_남는_열이_없으면_거부한다() {
        ShapeResult result = shape("SELECT * FROM asset_info",
                manifest(hide("ASSET_CODE, STATUS, PURCHASE_AMOUNT", OPERATORS)), groups("staff"));

        assertThat(result.isRejected()).isTrue();
        assertThat(result.getReason()).contains("보이는 컬럼이 없어");
    }

    @SuppressWarnings("unchecked")
    private static List<String> columnNames(Map<String, Object> manifest) {
        Map<String, Object> model = (Map<String, Object>) ((List<Object>) manifest.get("semantic_tables")).get(0);
        List<String> names = new ArrayList<>();
        for (Object element : (List<Object>) model.get("columns")) {
            names.add(((Map<String, Object>) element).get("name").toString());
        }
        return names;
    }
}
