package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Expression·Join·Semantic Context Skill 은 한 version 에서 한 이름공간이고 테이블 이름과도 겹칠 수
 * 없다: {@code [[이름]]} 인용이 가리키는 것이 글자만으로 정해져야 한다. Skill 을 등록·rename 하거나 실릴 자리를 바꿔 Semantic
 * Context 로 만들 때 막힌다. merge 는 diff 를 다 반영한 뒤에 보고 JSON import 는 그 파일이 지울 Join 을 빼고 본다 — 같은
 * 변경에서 지운 이름을 다른 종류가 이어받는 것은 겹침이 아니다. 인용 대상이 아닌 custom context(memory, sqlAgent 에 실리지
 * 않는 Skill)는 이 이름공간 밖이다.
 *
 * Rule: SL-I21
 */
@DisplayName("Expression·Join·Semantic Context Skill 은 한 이름공간이고 테이블 이름과도 겹치지 않는다")
class SemanticNamespaceTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SlExportImportService exportImportService;

    private Long universeId;
    private Long branch;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        branch = versionService.createBranchForUniverse(universeId, "ns", "namespace", "tester").getVersionId();
        SemanticTable orders = tableRepository.save(SemanticTable.builder().versionId(branch)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("orders").tableName("t_orders").build());
        columnRepository.save(SemanticColumn.builder().versionId(branch).tableId(orders.getTableId())
                .name("amount").column("amount").type("NUMBER").visibility(ColumnVisibility.INCLUDED).build());
        expressionRepository.save(SemanticExpression.builder().versionId(branch).name("총매출")
                .expr("SUM(orders.amount)").build());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Expression 과 같은 이름의 Semantic Context Skill 은 등록되지 않는다")
    void skillNamedLikeAnExpression_refused() {
        assertThatThrownBy(() -> semanticSkill("총매출"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Expression");
    }

    @Test
    @DisplayName("테이블 이름(대소문자 무관)과 같은 Semantic Context Skill 은 등록되지 않는다")
    void skillNamedLikeATable_refused() {
        assertThatThrownBy(() -> semanticSkill("T_ORDERS"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("테이블");
    }

    @Test
    @DisplayName("Semantic Context Skill 을 Expression 이름으로 바꿀 수 없다")
    void renamingSkillToAnExpressionName_refused() {
        AgentCustomContext skill = semanticSkill("매출 판단 기준");

        assertThatThrownBy(() -> customContextService.updateContentTrusted(skill.getId(), "총매출",
                customContextService.readBody(skill.getId()), "매출을 볼 때"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Expression");
    }

    @Test
    @DisplayName("인용 대상이 아닌 custom context 는 Expression 과 이름이 같아도 등록된다")
    void notCitable_mayShareTheName() {
        assertThatCode(() -> customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY,
                "총매출", null, "본문", branch, null, Set.of(NodeType.SQL_AGENT), "tester"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("실릴 자리를 바꿔 Semantic Context Skill 이 되는 Skill 이 Expression 과 이름이 같으면 막힌다")
    void becomingSemanticContext_refusedWhenTheNameIsTaken() {
        AgentCustomContext bot = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL,
                "총매출", "매출을 볼 때", "본문", branch, Set.of(AgentType.BOT), Set.of(NodeType.QUVI_BOT),
                "tester");

        assertThatThrownBy(() -> customContextService.updateScope(bot.getId(),
                Set.of(AgentType.BOT, AgentType.NL2SQL), Set.of(NodeType.QUVI_BOT, NodeType.SQL_AGENT)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Expression");
    }

    @Test
    @DisplayName("Branch 에서 Join 을 지우고 그 이름으로 Expression 을 세우면 merge 된다 — 반영 도중의 겹침은 겹침이 아니다")
    void joinReplacedByExpressionOfTheSameName_merges() {
        Long base = versionService.createBranchForUniverse(universeId, "seed", "seed", "tester").getVersionId();
        joinRepository.save(SemanticJoin.builder().versionId(base).name("주문_결제")
                .expr("JOIN payments ON orders.id = payments.order_id").build());
        LayerVersion main = mergeService.merge("tester", base);

        Long swap = versionService.createBranchForUniverse(universeId, "swap", "swap", "tester").getVersionId();
        joinRepository.findByVersionIdAndName(swap, "주문_결제").ifPresent(joinRepository::delete);
        expressionRepository.save(SemanticExpression.builder().versionId(swap).name("주문_결제")
                .expr("COUNT(payments.order_id)").build());

        LayerVersion merged = mergeService.merge("tester", swap);

        assertThat(merged.getVersionId()).isNotEqualTo(main.getVersionId());
        assertThat(expressionRepository.findByVersionIdAndName(merged.getVersionId(), "주문_결제")).isPresent();
        assertThat(joinRepository.findByVersionIdAndName(merged.getVersionId(), "주문_결제")).isEmpty();
    }

    @Test
    @DisplayName("merge 가 세울 Expression 이 대상의 Join 과 이름이 같으면 merge 를 멈춘다")
    void expressionCollidingWithATargetJoin_stopsTheMerge() {
        Long base = versionService.createBranchForUniverse(universeId, "seed", "seed", "tester").getVersionId();
        joinRepository.save(SemanticJoin.builder().versionId(base).name("주문_결제")
                .expr("JOIN payments ON orders.id = payments.order_id").build());
        mergeService.merge("tester", base);

        // 화면은 이 겹침을 막는다 — merge 의 검사만 보려고 저장소로 바로 세운다.
        Long clash = versionService.createBranchForUniverse(universeId, "clash", "clash", "tester").getVersionId();
        expressionRepository.save(SemanticExpression.builder().versionId(clash).name("주문_결제")
                .expr("COUNT(payments.order_id)").build());

        assertThatThrownBy(() -> mergeService.merge("tester", clash))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("주문_결제")
                .hasMessageContaining("Join");
    }

    @Test
    @DisplayName("Join 을 같은 이름의 Expression 으로 바꾼 JSON 파일은 Expression 을 들이고 Join 을 지운다 — 둘 다 잃지 않는다")
    void importReplacingAJoinWithAnExpressionOfTheSameName_keepsTheExpression() {
        joinRepository.save(SemanticJoin.builder().versionId(branch).name("주문_결제")
                .expr("JOIN orders o2 ON o2.amount = orders.amount").build());
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "주문_결제");
        entry.put("expr", "SUM(orders.amount)");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(entry));
        payload.put("joins", List.of());

        exportImportService.mergeImport(branch, payload, ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdAndName(branch, "주문_결제")).isPresent();
        assertThat(joinRepository.findByVersionIdAndName(branch, "주문_결제")).isEmpty();
    }

    @Test
    @DisplayName("JSON import 가 물리 테이블로 붙인 Semantic Table 에 Expression 이름을 주면 이름은 그대로 두고 나머지는 반영한다")
    void importRenamingATableToAnExpressionName_keepsTheName() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "총매출");
        table.put("tableName", "t_orders");
        table.put("description", "주문");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(table));

        Map<String, Object> summary = exportImportService.mergeImport(branch, payload, ExportScope.SL);

        SemanticTable orders = tableRepository.findByVersionIdAndName(branch, "orders").orElseThrow();
        assertThat(orders.getDescription()).isEqualTo("주문");
        assertThat(tableRepository.findByVersionIdAndName(branch, "총매출")).isEmpty();
        assertThat((List<?>) summary.get("warnings"))
                .anyMatch(w -> w.toString().contains("총매출") && w.toString().contains("Expression"));
    }

    @Test
    @DisplayName("JSON import 가 같은 파일이 지우는 Join 의 이름을 Semantic Table 에 주면 이름이 바뀌고 Join 은 지워진다")
    void importRenamingATableToTheNameOfAJoinItDeletes_renames() {
        joinRepository.save(SemanticJoin.builder().versionId(branch).name("주문_결제")
                .expr("JOIN orders o2 ON o2.amount = orders.amount").build());
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "주문_결제");
        table.put("tableName", "t_orders");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(table));
        payload.put("joins", List.of());

        exportImportService.mergeImport(branch, payload, ExportScope.SL);

        assertThat(tableRepository.findByVersionIdAndName(branch, "주문_결제")).isPresent();
        assertThat(joinRepository.findByVersionIdAndName(branch, "주문_결제")).isEmpty();
    }

    private AgentCustomContext semanticSkill(String title) {
        return customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, title,
                "매출을 볼 때", "본문", branch, null, Set.of(NodeType.SQL_AGENT), "tester");
    }
}
