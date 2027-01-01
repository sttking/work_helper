package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 소스를 가로지르는 expr 과 카탈로그에 없는 참조를 든 expr 은 저장 시점에
 *          거부된다. 그 관문은 <b>들어온 문으로 갈리지 않는다</b> — 운영자 콘솔·agent 에서
 *          거부되는 fragment 는 같은 내용을 JSON 으로 만들어 import 해도 저장되지 않는다.
 *
 * <p>거부의 대가는 그 항목 하나다: import 는 수백 건 배치라 전체를 되돌리면 정상 항목까지 함께
 * 잃는다. 그래서 거부된 항목은 결과 요약의 warning 으로 나오고, 같은 payload 의 나머지는 저장된다.
 * 그리고 거부는 <b>삭제로 번지지 않는다</b> — payload 에 있었으나 거부된 expr 의 기존 행은 "payload
 * 에 없는 것" 이 아니다. 이름도 화면의 저장과 같은 관문을 지난다 — Expression·Join·Semantic Context Skill 은 한
 * 이름공간이고 테이블 이름과도 겹칠 수 없다.
 *
 * <p>이 관문이 없으면 fragment 는 프롬프트에는 실리고 실행에서만 터진다 — 비용을 무는 사람이
 * 등록한 운영자가 아니라 질의한 사용자가 된다.
 */
@DisplayName("SL JSON import — expr 저장 관문")
class SlImportExprValidationTest extends BaseSlIntegrationTest {

    private static final Long CONN_A = 7010L;
    private static final Long CONN_B = 7020L;

    private static final String CROSS_SOURCE_JOIN = "JOIN customers ON orders.id = customers.grade";
    private static final String SAME_SOURCE_JOIN = "JOIN payments ON orders.id = payments.order_id";
    private static final String UNKNOWN_COLUMN_EXPR = "SUM(orders.no_such_column)";
    private static final String VALID_EXPR = "SUM(orders.amount)";

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private AgentCustomContextService customContextService;

    private Long universeId;
    private LayerVersion branch;

    /** 소스 둘짜리 Universe — orders·payments 는 A, customers 는 B 에 산다. */
    @BeforeEach
    void catalogSpanningTwoSources() {
        universeId = universeRepository.save(
                Universe.builder().name("expr-gate-universe").build()).getUniverseId();
        Long bindingA = bind(CONN_A);
        Long bindingB = bind(CONN_B);

        versionService.createVersionForUniverse(universeId, "initial main");
        branch = versionService.createBranchForUniverse(universeId, "expr-gate", "import", "tester");

        model(bindingA, "orders", "t_orders", "id", "amount");
        model(bindingA, "payments", "t_payments", "order_id");
        model(bindingB, "customers", "t_customers", "grade");
    }

    @Test
    @DisplayName("소스를 가로지르는 join 은 import 로도 들어오지 못한다")
    void crossSourceJoin_notImported() {
        Map<String, Object> summary = mergeJoins(CROSS_SOURCE_JOIN);

        assertThat(joinRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
        assertThat(count(summary, "joins", "added")).isZero();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("서로 다른 소스"));
    }

    @Test
    @DisplayName("카탈로그에 없는 column 을 든 expression 은 import 로도 들어오지 못한다")
    void unknownColumnExpression_notImported() {
        Map<String, Object> summary = mergeExpressions(UNKNOWN_COLUMN_EXPR);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId()))
                .isEmpty();
        assertThat(count(summary, "expressions", "added")).isZero();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("no_such_column"));
    }

    @Test
    @DisplayName("거부된 항목 하나가 같은 payload 의 나머지를 끌고 내려가지 않는다")
    void rejectedItem_doesNotFailTheImport() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(exprEntry(CROSS_SOURCE_JOIN), exprEntry(SAME_SOURCE_JOIN)));
        payload.put("expressions", List.of(exprEntry(UNKNOWN_COLUMN_EXPR), exprEntry(VALID_EXPR)));

        Map<String, Object> summary =
                exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(joinRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()))
                .extracting(SemanticJoin::getExpr).containsExactly(SAME_SOURCE_JOIN);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId()))
                .extracting(SemanticExpression::getExpr).containsExactly(VALID_EXPR);
        assertThat(warnings(summary))
                .anyMatch(w -> w.contains("서로 다른 소스"))
                .anyMatch(w -> w.contains("no_such_column"))
                .noneMatch(w -> w.contains(SAME_SOURCE_JOIN))
                .noneMatch(w -> w.contains(VALID_EXPR));
    }

    @Test
    @DisplayName("거부는 저장을 막을 뿐 기존 행을 지우지는 않는다")
    void rejectedItem_doesNotDeleteTheExistingRow() {
        // 관문이 없던 시절에 들어와 이미 앉아 있는 행.
        SemanticJoin legacy = joinRepository.save(SemanticJoin.builder().name("join_" + System.nanoTime())
                .versionId(branch.getVersionId()).expr(CROSS_SOURCE_JOIN).build());

        mergeJoins(CROSS_SOURCE_JOIN);

        assertThat(joinRepository.findById(new SemanticJoin.PK(legacy.getJoinId(), legacy.getVersionId()))).isPresent();
    }

    @Test
    @DisplayName("같은 이름의 join 이 있는 expression 은 import 로 들어오지 못한다 — Expression·Join 은 한 이름공간이다")
    void expressionNamedLikeAJoin_notImported() {
        joinRepository.save(SemanticJoin.builder().name("order_pay").versionId(branch.getVersionId())
                .expr(SAME_SOURCE_JOIN).build());
        Map<String, Object> entry = exprEntry(VALID_EXPR);
        entry.put("name", "order_pay");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(entry));

        Map<String, Object> summary =
                exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("order_pay") && w.contains("Join"));
    }

    @Test
    @DisplayName("테이블 이름과 같은 join 은 import 로 들어오지 못한다")
    void joinNamedLikeATable_notImported() {
        Map<String, Object> entry = exprEntry(SAME_SOURCE_JOIN);
        entry.put("name", "orders");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(entry));

        Map<String, Object> summary =
                exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(joinRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("orders") && w.contains("테이블 이름"));
    }

    @Test
    @DisplayName("Semantic Context Skill 과 같은 이름의 expression 은 import 로 들어오지 못한다")
    void expressionNamedLikeASemanticContextSkill_notImported() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        try {
            customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "매출 판단",
                    "매출을 볼 때", "본문", branch.getVersionId(), null, Set.of(NodeType.SQL_AGENT), "tester");
        } finally {
            SecurityContextHolder.clearContext();
        }
        Map<String, Object> entry = exprEntry(VALID_EXPR);
        entry.put("name", "매출 판단");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(entry));

        Map<String, Object> summary =
                exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("매출 판단") && w.contains("Skill"));
    }

    // ===== Helpers =====

    private Map<String, Object> mergeJoins(String... exprs) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", Arrays.stream(exprs).map(this::exprEntry).toList());
        return exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);
    }

    private Map<String, Object> mergeExpressions(String... exprs) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", Arrays.stream(exprs).map(this::exprEntry).toList());
        return exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);
    }

    private Map<String, Object> exprEntry(String expr) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("expr", expr);
        entry.put("description", "");
        return entry;
    }

    private Long bind(Long dbConnectionId) {
        return universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeId)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(dbConnectionId)
                .build()).getUniverseSourceId();
    }

    private void model(Long binding, String name, String tableName, String... columns) {
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(binding)
                .name(name)
                .tableName(tableName)
                .build());
        for (String column : columns) {
            columnRepository.save(SemanticColumn.builder()
                    .versionId(m.getVersionId())
               .tableId(m.getTableId())
                    .name(column)
                    .column(column)
                    .type("string")
                    .visibility(ColumnVisibility.INCLUDED)
                    .build());
        }
    }

    @SuppressWarnings("unchecked")
    private int count(Map<String, Object> summary, String section, String field) {
        return ((Number) ((Map<String, Object>) summary.get(section)).get(field)).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? List.of() : (List<String>) w;
    }
}
