package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — expression 의 부를 수 있음 표시가 text_store 칸에서 그 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 표시는 기동
 * 한 번으로 그 칸의 행에만 서고(칸이 없던 행은 다른 version 의 같은 expression 이어도 꺼진 그대로), 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ExpressionReferenceableColumnMigrationTest extends BaseIntegrationTest {

    private static final Long BRANCH = 990_071L;
    private static final Long MAIN = 990_072L;

    @Autowired private ExpressionReferenceableColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ExpressionReferenceableColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredMarkLandsOnItsOwnVersionsRowOnly() {
        SemanticExpression marked = newExpression(BRANCH, "vip");
        SemanticExpression plain = newExpression(BRANCH, "region");
        SemanticExpression mainCopy = newExpression(MAIN, "vip");
        old(marked);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(reload(marked).isReferenceable()).isTrue();
        assertThat(reload(plain).isReferenceable()).isFalse();
        assertThat(reload(mainCopy).isReferenceable()).isFalse();
        assertThat(startupCorrections.existsById(ExpressionReferenceableColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        SemanticExpression expression = newExpression(BRANCH, "vip");

        migration.run(null);
        old(expression);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(reload(expression).isReferenceable()).isFalse();
    }

    private SemanticExpression newExpression(Long versionId, String name) {
        return expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(versionId).name(name).expr("1 = 1").build());
    }

    private SemanticExpression reload(SemanticExpression expression) {
        return expressionRepository.findById(
                new SemanticExpression.PK(expression.getExpressionId(), expression.getVersionId())).orElseThrow();
    }

    private void old(SemanticExpression expression) {
        textStoreService.write(TextStoreEntityType.EXPRESSION,
                expression.getVersionId() + ":" + expression.getExpressionId(),
                ExpressionReferenceableColumnMigration.REFERENCEABLE_FIELD, "true");
    }
}
