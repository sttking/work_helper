package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.repository.UserRoleRepository;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-07-21, 긴 expression 을 골라 PR 을 열면 PR 생성이 통째로 실패했다.
 *          선택 식별자를 원문으로 저장하던 컬럼이 VARCHAR(500) 이라, 약 900자 expression 이 PostgreSQL
 *          22001 로 배치 INSERT 를 통째 롤백시켰다.
 *
 *          지금은 expression 의 identity 가 name 이고 SQL 은 text store 가 4000자씩 쪼개 담는다. 이 테스트는
 *          한 조각(4000)을 넘는 SQL 도 PR open → merge 를 지나 손실 없이 반영되는지 잠근다.
 *
 * Rule: SV-I9
 */
@DisplayName("SL PR — 경계 길이 expression 선택 (2026-07-21 overflow 회귀 차단)")
class SlPrLongExpressionTest extends BaseUniverseIntegrationTest {

    @AfterEach
    void leaveTheApprover() {
        SecurityContextHolder.clearContext();
    }

    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @Autowired private SlReviewService reviewService;

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;

    private static final Integer DB_CONN_ID = 1;

    /** text store 한 조각(4000)을 넘어 여러 조각으로 갈리는 길이. */
    private static final int EXPR_COLUMN_WIDTH = 9000;

    private static String exprOfLength(int length) {
        StringBuilder body = new StringBuilder("SUM(CASE WHEN ");
        while (body.length() < length) {
            body.append("acct_dpsg_hstr.txn_amt > 0 AND acct_dpsg_hstr.txn_dt BETWEEN '20250101' AND '20251231' OR ");
        }
        return body.substring(0, length);
    }

    @Test
    @DisplayName("text store 한 조각을 넘는 긴 SQL 의 expression 으로 PR open → merge 가 성공한다")
    void openAndMergePullRequest_withMaxWidthExpression() {
        // Given: text store 한 조각(4000)을 넘는 SQL 의 expression 을 branch 에 추가
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-long-expr", "long expr", "tester");
        String expr = exprOfLength(EXPR_COLUMN_WIDTH);
        expressionRepository.save(SemanticExpression.builder().name("long_expr")
                .versionId(branch.getVersionId())
                .expr(expr)
                .build());

        String entryKey = "expression:" + "long_expr";

        // When: PR open — 종전에는 여기서 22001 로 트랜잭션이 통째 롤백됐다
        versionService.openPullRequest(branch.getVersionId(), "PR title", "desc", List.of(entryKey));

        // Then: 저장된다. 선택 식별자는 name 이라 SQL 길이와 무관하다.
        List<PrSelectedEntry> stored = prSelectedEntryRepository.findByVersionId(branch.getVersionId());
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).getEntryKeyHash()).hasSize(64);
        assertThat(stored.get(0).getEntryKey().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(500);

        // And: 잘린 라벨에도 불구하고 merge 시 대조가 성립해 실제로 반영된다
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", branch.getVersionId());
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(newMain.getVersionId()))
                .extracting(SemanticExpression::getExpr)
                .contains(expr);
    }

    @Test
    @DisplayName("한글이 섞인 긴 expression 도 PR open 이 성공한다 (바이트 소진 경로)")
    void openPullRequest_withMultibyteExpression() {
        // Given: 다국어에서는 문자 수보다 바이트가 먼저 소진된다 — Oracle VARCHAR2 는 바이트 단위다
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-ko-expr", "ko expr", "tester");
        String expr = ("SUM(CASE WHEN 정기예적금_입출금_구분 = '입금' THEN 거래금액 ELSE 0 END) -- 집계 "
                .repeat(20));
        expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                .versionId(branch.getVersionId())
                .expr(expr)
                .build());
        String entryKey = "expression:" + expr;
        assertThat(entryKey.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(500);

        // When
        versionService.openPullRequest(branch.getVersionId(), "PR title", "desc", List.of(entryKey));

        // Then
        List<PrSelectedEntry> stored = prSelectedEntryRepository.findByVersionId(branch.getVersionId());
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).getEntryKey().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(500);
        assertThat(stored.get(0).getEntryKey()).doesNotContain("�");
    }
}
