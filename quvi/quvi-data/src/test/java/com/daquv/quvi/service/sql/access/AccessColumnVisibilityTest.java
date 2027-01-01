package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;

/**
 * Purpose: invariant — 열 권한 자리는 값이 아니라 컬럼 이름이다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>속성으로 채운 열 권한 목록은 <b>식별자</b>로 꽂힌다 — 따옴표를 두르면 뷰가 컬럼 대신
 *       문자열 상수를 내보내 SQL 은 멀쩡히 돌고 제한만 사라진다.</li>
 *   <li>그 모델의 컬럼이 아닌 이름은 안 꽂는다 — 임의 문자열을 식별자로 꽂으면 그것이 곧 주입이다.</li>
 *   <li>목록을 아는 배포에서는 어휘 표면이 보이는 컬럼만 내준다.</li>
 *   <li>가린 컬럼을 본문에 쓰는 expression 과 join edge 도 어휘 표면에서 빠진다 — 응답 expression·join 이
 *       쓰는 이름은 응답 columns 에 있다. 보이는 어휘와 겹치는 이름만 쓰는 것은 남는다.</li>
 *   <li>그 semantic table 자기 이름으로 수식한 리터럴 목록도 아는 목록이다 — 실행 전 판정이 그 출력 이름으로
 *       막는 목록을 어휘 표면이 안 좁히면 agent 가 가린 컬럼을 써서 한 turn 을 헛돈다.</li>
 *   <li>못 채운 자리가 남으면 <b>하나도 안 가린다</b> — 반쯤 아는 목록으로 좁히면 실재하는
 *       컬럼이 이유 없이 사라진다.</li>
 * </ul>
 *
 * Rule: AS-I3c, AS-I17, NR-C9
 */
class AccessColumnVisibilityTest {

    private static Map<String, Object> manifest(String columnRule) {
        List<Object> elements = new ArrayList<>();
        elements.add(element("assetCode", "ASSET_CODE"));
        elements.add(element("status", "STATUS"));
        elements.add(element("purchaseAmount", "PURCHASE_AMOUNT"));
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", "assets");
        model.put("node_relation", Map.of("alias", "asset_info"));
        model.put("columns", elements);
        model.put("access_rules", List.of(Map.of(
                "type", "column", "enforcement", "mandatory", "expression", columnRule)));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        manifest.put("expressions", List.of());
        return manifest;
    }

    private static Map<String, Object> element(String name, String column) {
        return Map.of("name", name, "column", column);
    }

    @Test
    void 속성으로_채운_목록은_식별자로_꽂힌다() {
        ShapeResult result = AccessShaper.shape("SELECT * FROM asset_info", "postgres",
                manifest("{{cols}}"),
                RequestAttributes.of(Map.of("cols", List.of("ASSET_CODE", "STATUS"))), true);

        assertThat(result.getShapedSql())
                .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM asset_info) asset_info");
        assertThat(result.getShapedSql()).doesNotContain("'");
        assertThat(result.getPlaceholders()).isEmpty();
    }

    @Test
    void 논리_이름으로_실어_와도_물리_컬럼으로_꽂힌다() {
        ShapeResult result = AccessShaper.shape("SELECT * FROM asset_info", "postgres",
                manifest("{{cols}}"),
                RequestAttributes.of(Map.of("cols", List.of("assetCode"))), true);

        assertThat(result.getShapedSql()).contains("SELECT ASSET_CODE FROM asset_info");
    }

    @Test
    void 이_모델의_컬럼이_아닌_이름은_안_꽂는다() {
        // 임의 문자열을 식별자로 꽂으면 그것이 곧 주입이다 — 안 채우고 남기면 mandatory 가 막는다.
        ShapeResult result = AccessShaper.shape("SELECT * FROM asset_info", "postgres",
                manifest("{{cols}}"),
                RequestAttributes.of(Map.of("cols", List.of("ASSET_CODE FROM x --"))), true);

        assertThat(result.getShapedSql()).contains("{{cols}}");
    }

    @Test
    void 목록을_아는_배포는_어휘_표면이_보이는_컬럼만_내준다() {
        Map<String, Object> narrowed = AccessColumnVisibility.withNarrowedColumns(
                manifest("{{cols}}"),
                RequestAttributes.of(Map.of("cols", List.of("ASSET_CODE", "STATUS"))));

        assertThat(columnNames(narrowed)).containsExactly("assetCode", "status");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 가린_컬럼을_쓰는_expression_은_스키마_응답에_실리지_않는다() {
        Map<String, Object> manifest = manifest("ASSET_CODE, STATUS");
        Map<String, Object> other = new LinkedHashMap<>();
        other.put("name", "purchases");
        other.put("node_relation", Map.of("alias", "purchase_log"));
        other.put("columns", List.of(element("amount", "PURCHASE_AMOUNT")));
        manifest.put("semantic_tables", List.of(
                ((List<Object>) manifest.get("semantic_tables")).get(0), other));
        manifest.put("expressions", List.of(
                Map.of("name", "active", "expr", "asset_info.STATUS = 'ACTIVE'"),
                Map.of("name", "big", "expr", "asset_info.purchaseAmount > 1000000"),
                // 같은 물리 컬럼명이 다른 semantic table 에서 보인다 — 그 이름으로 걸면 보이는 쪽 expression 까지 사라진다.
                Map.of("name", "big_purchase", "expr", "purchase_log.PURCHASE_AMOUNT > 1000000")));

        Map<String, Object> narrowed = AccessColumnVisibility.withNarrowedColumns(
                manifest, RequestAttributes.empty());

        // 보이는 물리 테이블 이름을 함께 짚어도 가린 컬럼을 쓰면 빠진다.
        Map<String, Object> schema = SemanticSchemaBuilder.build(narrowed, List.of("assets"));
        assertThat((List<Map<String, Object>>) schema.get("expressions"))
                .extracting(e -> e.get("name"))
                .containsExactly("active");
        assertThat((List<Map<String, Object>>) narrowed.get("expressions"))
                .extracting(e -> e.get("name"))
                .containsExactly("active", "big_purchase");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 가린_컬럼을_쓰는_join_edge_는_스키마_응답에_실리지_않는다() {
        Map<String, Object> manifest = manifest("ASSET_CODE, STATUS");
        Map<String, Object> other = new LinkedHashMap<>();
        other.put("name", "purchases");
        other.put("node_relation", Map.of("alias", "purchase_log"));
        other.put("columns", List.of(element("assetCode", "ASSET_CODE"), element("amount", "AMOUNT")));
        manifest.put("semantic_tables", List.of(
                ((List<Object>) manifest.get("semantic_tables")).get(0), other));
        manifest.put("join_graph", Map.of("edges", List.of(
                Map.of("name", "by_code", "expr", "asset_info.ASSET_CODE = purchase_log.ASSET_CODE"),
                Map.of("name", "by_amount", "expr", "asset_info.PURCHASE_AMOUNT = purchase_log.AMOUNT"))));

        Map<String, Object> narrowed = AccessColumnVisibility.withNarrowedColumns(
                manifest, RequestAttributes.empty());

        Map<String, Object> schema = SemanticSchemaBuilder.build(narrowed, List.of("assets", "purchases"));
        assertThat((List<Map<String, Object>>) schema.get("joins"))
                .extracting(e -> e.get("name"))
                .containsExactly("by_code");
        assertThat(SemanticSchemaBuilder.filterJoinsByTables(narrowed, List.of("assets")))
                .extracting(e -> e.get("name"))
                .containsExactly("by_code");
    }

    @Test
    void 리터럴_목록도_같은_판정을_받는다() {
        Map<String, Object> narrowed = AccessColumnVisibility.withNarrowedColumns(
                manifest("ASSET_CODE, STATUS"), RequestAttributes.empty());

        assertThat(columnNames(narrowed)).containsExactly("assetCode", "status");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 한글_컬럼_규칙도_보이는_컬럼만_내주고_그_열로_뷰를_만든다() {
        Map<String, Object> manifest = manifest("자산코드, STATUS");
        Map<String, Object> model =
                (Map<String, Object>) ((List<Object>) manifest.get("semantic_tables")).get(0);
        ((List<Object>) model.get("columns")).add(element("자산코드", "자산코드"));

        assertThat(columnNames(AccessColumnVisibility.withNarrowedColumns(manifest, RequestAttributes.empty())))
                .containsExactly("status", "자산코드");
        assertThat(AccessShaper.shape("SELECT * FROM asset_info", "postgres", manifest,
                RequestAttributes.empty(), true).getShapedSql())
                .contains("자산코드", "STATUS")
                .doesNotContain("ASSET_CODE", "PURCHASE_AMOUNT");
    }

    @Test
    void 자기_이름으로_수식한_목록도_보이는_컬럼만_내준다() {
        Map<String, Object> bySemanticName = manifest("assets.ASSET_CODE, assets.STATUS");
        Map<String, Object> byPhysicalName = manifest("asset_info.ASSET_CODE, STATUS");

        assertThat(columnNames(AccessColumnVisibility.withNarrowedColumns(bySemanticName,
                RequestAttributes.empty()))).containsExactly("assetCode", "status");
        assertThat(columnNames(AccessColumnVisibility.withNarrowedColumns(byPhysicalName,
                RequestAttributes.empty()))).containsExactly("assetCode", "status");
        // 실행 전 판정도 같은 목록으로 막는다.
        assertThat(AccessShaper.shape("SELECT PURCHASE_AMOUNT FROM asset_info", "postgres", bySemanticName,
                RequestAttributes.empty(), true).getDeniedColumns()).isNotEmpty();
    }

    @Test
    void 다른_이름으로_수식한_목록은_좁히지_않는다() {
        Map<String, Object> manifest = manifest("b.ASSET_CODE, STATUS");

        assertThat(AccessColumnVisibility.withNarrowedColumns(manifest, RequestAttributes.empty()))
                .isSameAs(manifest);
    }

    @Test
    void 못_채운_자리가_남으면_하나도_안_가린다() {
        Map<String, Object> manifest = manifest("{{cols}}");

        assertThat(AccessColumnVisibility.withNarrowedColumns(manifest, RequestAttributes.empty()))
                .isSameAs(manifest);
    }

    @Test
    void 별칭이_섞이면_보이는_이름을_단정하지_않는다() {
        Map<String, Object> manifest = manifest("ASSET_CODE AS code, STATUS");

        assertThat(AccessColumnVisibility.withNarrowedColumns(manifest, RequestAttributes.empty()))
                .isSameAs(manifest);
    }

    @SuppressWarnings("unchecked")
    private static List<String> columnNames(Map<String, Object> manifest) {
        Map<String, Object> model =
                (Map<String, Object>) ((List<Object>) manifest.get("semantic_tables")).get(0);
        List<String> names = new ArrayList<>();
        for (Object element : (List<Object>) model.get("columns")) {
            names.add(String.valueOf(((Map<String, Object>) element).get("name")));
        }
        return names;
    }
}
