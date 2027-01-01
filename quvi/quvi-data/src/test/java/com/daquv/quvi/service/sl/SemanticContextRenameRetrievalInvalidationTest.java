package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Context Skill 의 이름을 바꿔 그 version 의 테이블 설명과 Expression 주석 속 인용이
 * 고쳐 쓰이면, 그 version 의 Version 변경이 난다. 그 이벤트가 retriever·참조·label 색인을 커밋 뒤에 함께 비우므로, 나지 않으면
 * 색인이 옛 이름을 들고 남는다. 실제 evict 는 {@code AFTER_COMMIT} 리스너라 @Transactional 테스트에선 발화하지 않아 발행
 * contract 만 잠근다.
 *
 * Rule: SLR-I7
 */
@RecordApplicationEvents
@DisplayName("Semantic Context Skill 이름 바꾸기 — 인용을 고친 version 의 Version 변경")
class SemanticContextRenameRetrievalInvalidationTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private ApplicationEvents events;
    @PersistenceContext private EntityManager em;

    private Long branch;
    private AgentCustomContext semantic;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        branch = versionService.createBranchForUniverse(universeId, "sc-" + suffix(), "sc", "tester").getVersionId();
        String skill = "월별 매출 추이 " + suffix();

        SemanticTable orders = tableRepository.save(SemanticTable.builder().versionId(branch)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("orders").tableName("orders")
                .description("매출은 [[" + skill + "]] 기준으로 본다").build());
        columnRepository.save(SemanticColumn.builder().versionId(branch).tableId(orders.getTableId()).name("amount")
                .column("amount").type("NUMBER").visibility(ColumnVisibility.INCLUDED).build());
        expressionRepository.save(SemanticExpression.builder().versionId(branch).name("총매출")
                .expr("/* [[" + skill + "]] 의 재는 값 */\nSUM(orders.amount)").build());
        semantic = customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, skill,
                "월별 매출을 볼 때", "월별로 묶는다.", branch, null, Set.of(NodeType.SQL_AGENT), "tester");
        em.flush();
        em.clear();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("이름을 바꿔 인용을 고쳐 쓰면 그 Branch 의 Version 변경이 난다")
    void renameThatRewritesCitationsPublishesItsVersion() {
        events.clear();

        customContextService.updateContentTrusted(semantic.getId(), "월별 매출 " + suffix(),
                customContextService.readBody(semantic.getId()), "월별 매출을 볼 때");

        // 함정: 이 이벤트가 없으면 참조 색인(expr 에서 인용 괄호만 벗긴 키)이 옛 Skill 이름을 든 채 남아 scope 판정이 근거를 잃는다.
        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class).map(SemanticCacheEvents.VersionChanged::versionId))
                .contains(branch);
    }

    @Test
    @DisplayName("이름이 그대로면 인용을 고치지 않으므로 Version 변경이 나지 않는다")
    void unchangedTitlePublishesNothing() {
        events.clear();

        customContextService.updateContentTrusted(semantic.getId(), semantic.getTitle(),
                customContextService.readBody(semantic.getId()), "월별 매출을 볼 때");

        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class).map(SemanticCacheEvents.VersionChanged::versionId))
                .doesNotContain(branch);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
