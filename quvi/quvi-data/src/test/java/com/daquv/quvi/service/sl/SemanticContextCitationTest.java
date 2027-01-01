package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — Semantic Context(Universe 소유이고 SQL_AGENT 에 실리는 custom context)와 Semantic Layer 는
 * {@code [[이름]]} 인용으로 서로를 가리키되, 인용이 가리킬 수 있는 Semantic Context 는 Skill 뿐이다. Semantic Context
 * Skill 의 이름을 바꾸면 그 version 의 테이블·컬럼 설명, Expression·Join 주석(SQL 은 그대로), 다른 Universe custom
 * context 본문, 자기 본문의 인용이 새 이름으로 고쳐진다. Semantic Context 가 아닌 항목이나 Semantic Context Memory 의
 * 이름이 바뀌어도 인용은 그대로다. version 검증은 Semantic Context Skill 이름을 살아 있는 대상으로 보고, 지운 뒤에는
 * 남은 인용을 깨진 인용으로 잡는다. Memory 이름의 인용은 처음부터 깨진 인용이다. 화면이 읽는 목록에는 Semantic Context
 * 만 오고, 항목마다 본문이 가리키는 것과 그 항목을 가리키는 것이 함께 온다 — Memory 를 가리키는 것은 없다.
 *
 * Rule: SL-I32, SL-I33, SL-I38, SL-C12, ACC-C3, ACC-I24
 */
@DisplayName("Semantic Context ↔ Semantic Layer 인용")
class SemanticContextCitationTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticContextQueryService queryService;
    @Autowired private SlValidationService validationService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;
    @PersistenceContext private EntityManager em;

    private Long branch;
    private String skill;
    private SemanticTable orders;
    private SemanticColumn amount;
    private SemanticExpression revenue;
    private SemanticJoin join;
    private AgentCustomContext semantic;
    private AgentCustomContext memory;
    private AgentCustomContext scMemory;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        branch = versionService.createBranchForUniverse(universeId, "sc-" + suffix(), "sc", "tester").getVersionId();
        skill = "월별 매출 추이 " + suffix();

        orders = tableRepository.save(SemanticTable.builder().versionId(branch)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("orders").tableName("orders")
                .description("매출은 [[" + skill + "]] 기준으로 본다").build());
        amount = columnRepository.save(SemanticColumn.builder().versionId(branch).tableId(orders.getTableId())
                .name("amount").column("amount").type("NUMBER").visibility(ColumnVisibility.INCLUDED).build());
        columnDescriptionHelper.write(branch, amount.getColumnId(), "[[" + skill + "]] 가 합하는 값");
        revenue = expressionRepository.save(SemanticExpression.builder().versionId(branch).name("총매출")
                .expr("/* [[" + skill + "]] 의 재는 값 */\nSUM(orders.amount)").build());
        join = joinRepository.save(SemanticJoin.builder().versionId(branch).name("orders_self")
                .expr("/* [[" + skill + "]] 가 쓰는 join */\nINNER JOIN orders o2 ON o2.amount = orders.amount").build());

        semantic = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, skill,
                "월별 매출을 볼 때", "[[orders.amount]] 를 [[총매출]] 로 재고 [[없는것]] 은 무시한다. 다시 [[" + skill + "]].",
                branch, null, Set.of(NodeType.SQL_AGENT), "tester");
        memory = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY,
                "표 고르기 " + suffix(), null, "매출 질문이면 [[" + skill + "]] 를 따른다", branch, null,
                Set.of(NodeType.SCHEMA_LINKING), "tester");
        scMemory = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.MEMORY,
                "매출 규칙 " + suffix(), null, "[[orders]] 는 취소 건을 뺀다", branch, null,
                Set.of(NodeType.SQL_AGENT), "tester");
        em.flush();
        em.clear();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Semantic Context 이름을 바꾸면 그것을 인용한 설명·주석·본문이 새 이름을 가리키고 SQL 은 그대로다")
    void renamingASemanticContextRewritesEveryCitation() {
        String renamed = "월별 매출 흐름 " + suffix();

        customContextService.updateContentTrusted(semantic.getId(), renamed,
                customContextService.readBody(semantic.getId()), "월별 매출을 볼 때");
        em.flush();
        em.clear();

        String cite = "[[" + renamed + "]]";
        assertThat(model().getDescription()).isEqualTo("매출은 " + cite + " 기준으로 본다");
        assertThat(columnDescription()).isEqualTo(cite + " 가 합하는 값");
        SemanticExpression expression = expressionRepository
                .findById(new SemanticExpression.PK(revenue.getExpressionId(), branch)).orElseThrow();
        assertThat(ExprComments.extract(expression.getExpr())).isEqualTo(cite + " 의 재는 값");
        assertThat(ExprComments.strip(expression.getExpr())).isEqualTo("SUM(orders.amount)");
        SemanticJoin storedJoin = joinRepository.findById(new SemanticJoin.PK(join.getJoinId(), branch)).orElseThrow();
        assertThat(ExprComments.extract(storedJoin.getExpr())).isEqualTo(cite + " 가 쓰는 join");
        assertThat(ExprComments.strip(storedJoin.getExpr()))
                .isEqualTo("INNER JOIN orders o2 ON o2.amount = orders.amount");
        assertThat(customContextService.readBody(memory.getId())).isEqualTo("매출 질문이면 " + cite + " 를 따른다");
        assertThat(customContextService.readBody(semantic.getId())).endsWith("다시 " + cite + ".");
    }

    @Test
    @DisplayName("SQL_AGENT 에 실리지 않는 항목의 이름이 바뀌어도 그 이름의 인용은 그대로다")
    void renamingAnItemThatIsNotSemanticContextLeavesCitations() {
        String oldTitle = memory.getTitle();
        model().update(null, "[[" + oldTitle + "]] 참고", null, null, null);
        em.flush();

        customContextService.updateContentTrusted(memory.getId(), "표 고르기 새이름 " + suffix(),
                customContextService.readBody(memory.getId()), null);
        em.flush();
        em.clear();

        assertThat(model().getDescription()).isEqualTo("[[" + oldTitle + "]] 참고");
    }

    @Test
    @DisplayName("Semantic Context Memory 의 이름이 바뀌어도 그 이름의 인용은 그대로다 — Memory 는 인용이 가리킬 수 없다")
    void renamingASemanticContextMemoryLeavesCitations() {
        String oldTitle = scMemory.getTitle();
        model().update(null, "[[" + oldTitle + "]] 참고", null, null, null);
        em.flush();

        customContextService.updateContentTrusted(scMemory.getId(), "매출 규칙 새이름 " + suffix(),
                customContextService.readBody(scMemory.getId()), null);
        em.flush();
        em.clear();

        assertThat(model().getDescription()).isEqualTo("[[" + oldTitle + "]] 참고");
    }

    @Test
    @DisplayName("version 검증 — Semantic Context Memory 의 이름을 인용하면 깨진 인용이다")
    void validationReportsACitedMemoryAsBroken() {
        model().update(null, "[[" + scMemory.getTitle() + "]] 참고", null, null, null);
        em.flush();
        em.clear();

        assertThat(brokenCitationsOf(scMemory.getTitle()))
                .extracting(ValidationIssue::getEntityKind, i -> i.getMessage().contains("Memory"))
                .containsExactly(tuple("TABLE", true));
    }

    @Test
    @DisplayName("version 검증 — Semantic Context Skill 이름은 살아 있는 대상이고, 지우면 남은 인용이 깨진 인용이 된다")
    void validationTreatsSemanticContextAsLiveUntilDeleted() {
        assertThat(brokenCitationsOf(skill)).isEmpty();

        customContextService.deleteTrusted(semantic.getId());
        em.flush();
        em.clear();

        assertThat(brokenCitationsOf(skill)).extracting(ValidationIssue::getEntityKind)
                .contains("TABLE", "COLUMN", "EXPRESSION", "JOIN", "MEMORY");
    }

    @Test
    @DisplayName("목록에는 Semantic Context 만 오고, 본문의 인용과 그 항목을 인용한 자리가 함께 온다")
    void listingCarriesOnlySemanticContextWithCitationsBothWays() {
        SemanticContextListDto listed = queryService.list(branch);

        assertThat(listed.items()).extracting(SemanticContextListDto.Item::title)
                .containsExactlyInAnyOrder(skill, scMemory.getTitle());
        SemanticContextListDto.Item item = itemTitled(listed, skill);
        assertThat(item.kind()).isEqualTo("SKILL");
        assertThat(item.when()).isEqualTo("월별 매출을 볼 때");
        assertThat(item.active()).isTrue();
        assertThat(item.agentTypes()).containsExactly("NL2SQL");
        assertThat(item.nodes()).containsExactly("SQL_AGENT");
        assertThat(item.citations())
                .extracting(SemanticContextListDto.Citation::name, SemanticContextListDto.Citation::targetKind,
                        SemanticContextListDto.Citation::status)
                .containsExactly(
                        tuple("orders.amount", "COLUMN", "LIVE"),
                        tuple("총매출", "EXPRESSION", "LIVE"),
                        tuple("없는것", null, "MISSING"),
                        tuple(skill, "CONTEXT", "LIVE"));
        assertThat(item.citedBy())
                .extracting(SemanticContextListDto.CitedBy::kind, SemanticContextListDto.CitedBy::id)
                .containsExactlyInAnyOrder(
                        tuple("TABLE", orders.getTableId()),
                        tuple("COLUMN", amount.getColumnId()),
                        tuple("EXPRESSION", revenue.getExpressionId()),
                        tuple("JOIN", join.getJoinId()),
                        tuple("MEMORY", memory.getId()));
    }

    @Test
    @DisplayName("목록 — Memory 이름의 인용은 아무것도 가리키지 않고, Memory 를 가리키는 것은 없다")
    void listingNeverResolvesACitationToAMemory() {
        String memoryTitle = scMemory.getTitle();
        model().update(null, "[[" + memoryTitle + "]] 참고", null, null, null);
        customContextService.updateContentTrusted(semantic.getId(), skill, "[[" + memoryTitle + "]] 를 따른다",
                "월별 매출을 볼 때");
        em.flush();
        em.clear();

        SemanticContextListDto listed = queryService.list(branch);

        assertThat(itemTitled(listed, skill).citations())
                .extracting(SemanticContextListDto.Citation::targetKind, SemanticContextListDto.Citation::status)
                .containsExactly(tuple(null, "MISSING"));
        assertThat(itemTitled(listed, memoryTitle).citedBy()).isEmpty();
    }

    private static SemanticContextListDto.Item itemTitled(SemanticContextListDto listed, String title) {
        return listed.items().stream().filter(i -> i.title().equals(title)).findFirst().orElseThrow();
    }

    private List<ValidationIssue> brokenCitationsOf(String name) {
        return validationService.validateVersion(branch).getIssues().stream()
                .filter(i -> i.getType() == ValidationIssue.IssueType.DESCRIPTION_CITATION_BROKEN)
                .filter(i -> i.getMessage().contains("[[" + name + "]]"))
                .toList();
    }

    private SemanticTable model() {
        return tableRepository.findById(new SemanticTable.PK(orders.getTableId(), branch)).orElseThrow();
    }

    private String columnDescription() {
        SemanticColumn e = columnRepository.findById(new SemanticColumn.PK(amount.getColumnId(), branch))
                .orElseThrow();
        columnDescriptionHelper.populate(List.of(e));
        return e.getDescription();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
