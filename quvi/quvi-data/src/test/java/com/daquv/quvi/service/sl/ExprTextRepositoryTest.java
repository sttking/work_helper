package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — Expression·Join 의 expr 은 컬럼이 아니라 text_store 에 산다. repository 를 거쳐 저장하면 같은
 *          값이 4000자를 넘어도 그대로 돌아오고, 고치면 새 값이, 지우면 text_store 행까지 사라진다. 이 층이 없으면
 *          호출자마다 채우고 쓰는 일을 빼먹을 수 있고, 빼먹은 읽기는 expression 이 조용히 빈다.
 */
@DisplayName("expr 은 text_store 에 저장되고 repository 를 거치면 채워져 나온다")
class ExprTextRepositoryTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private TextStoreService textStoreService;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("4000자를 넘는 expr(주석 포함)도 그대로 저장되고 읽힌다 — 이름은 컬럼에 있다")
    void longExprRoundTrips() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        String body = "/* " + "설명 ".repeat(1500) + "*/ SUM(amount)";
        assertThat(body.length()).isGreaterThan(4000);

        SemanticExpression saved = expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("긴_식").expr(body).build());

        SemanticExpression found = expressionRepository
                .findByVersionIdAndName(main.getVersionId(), "긴_식").orElseThrow();
        assertThat(found.getExpressionId()).isEqualTo(saved.getExpressionId());
        assertThat(found.getExpr()).isEqualTo(body);
    }

    @Test
    @DisplayName("목록으로 읽어도 항목마다 expr 이 채워져 나온다")
    void listLoadHydratesEveryRow() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("a").expr("SUM(a)").build());
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("b").expr("/* 둘째 */ SUM(b)").build());

        List<SemanticExpression> all = expressionRepository
                .findByVersionIdOrderByExpressionIdAsc(main.getVersionId());

        assertThat(all).extracting(SemanticExpression::getExpr).containsExactly("SUM(a)", "/* 둘째 */ SUM(b)");
    }

    @Test
    @DisplayName("이름만 읽는 질의는 그 version 의 Expression·Join 이름만 돌려준다")
    void nameProjectionReturnsNamesOfTheVersionOnly() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        Long branch = versionService.createBranchForUniverse(universeId, "names-" + UUID.randomUUID()
                .toString().substring(0, 6), "names", "tester").getVersionId();
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("총매출").expr("SUM(a)").build());
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(branch).name("다른식").expr("SUM(b)").build());
        joinRepository.saveAndFlush(SemanticJoin.builder()
                .versionId(main.getVersionId()).name("orders_self").expr("LEFT JOIN t ON a = b").build());

        assertThat(expressionRepository.findNamesByVersionId(main.getVersionId())).containsExactly("총매출");
        assertThat(joinRepository.findNamesByVersionId(main.getVersionId())).containsExactly("orders_self");
    }

    @Test
    @DisplayName("expr 을 고쳐 저장하면 새 값이 읽히고, 이름만 고치면 expr 은 그대로다")
    void updateWritesOnlyWhatChanged() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("합계").expr("SUM(a)").build());

        SemanticExpression found = expressionRepository.findByVersionIdAndName(main.getVersionId(), "합계").orElseThrow();
        found.setExpr("/* 새 설명 */ SUM(a)");
        expressionRepository.saveAndFlush(found);
        assertThat(expressionRepository.findByVersionIdAndName(main.getVersionId(), "합계").orElseThrow().getExpr())
                .isEqualTo("/* 새 설명 */ SUM(a)");

        SemanticExpression renamed = expressionRepository.findByVersionIdAndName(main.getVersionId(), "합계").orElseThrow();
        renamed.setName("총합");
        expressionRepository.saveAndFlush(renamed);
        assertThat(expressionRepository.findByVersionIdAndName(main.getVersionId(), "총합").orElseThrow().getExpr())
                .isEqualTo("/* 새 설명 */ SUM(a)");
    }

    @Test
    @DisplayName("지우면 text_store 행도 함께 지워지고, version 째 지워도 그 version 의 행이 남지 않는다")
    void deleteRemovesTextRows() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticExpression expression = expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("x").expr("SUM(x)").build());
        SemanticJoin join = joinRepository.saveAndFlush(SemanticJoin.builder()
                .versionId(main.getVersionId()).name("j").expr("LEFT JOIN t ON a = b").build());
        String expressionKey = SlTextStoreKey.of(main.getVersionId(), expression.getExpressionId());
        String joinKey = SlTextStoreKey.of(main.getVersionId(), join.getJoinId());
        assertThat(textStoreService.read(TextStoreEntityType.EXPRESSION, expressionKey, "expr")).isEqualTo("SUM(x)");
        assertThat(textStoreService.read(TextStoreEntityType.JOIN, joinKey, "expr")).isEqualTo("LEFT JOIN t ON a = b");

        expressionRepository.delete(expression);
        joinRepository.deleteByVersionId(main.getVersionId());

        assertThat(textStoreService.read(TextStoreEntityType.EXPRESSION, expressionKey, "expr")).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.JOIN, joinKey, "expr")).isNull();
    }

    @Test
    @DisplayName("PK 로 지워도(deleteById) text_store 행이 남지 않는다")
    void deleteByIdRemovesTextRows() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticExpression expression = expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("byid").expr("SUM(x)").build());
        String key = SlTextStoreKey.of(main.getVersionId(), expression.getExpressionId());

        expressionRepository.deleteById(new SemanticExpression.PK(expression.getExpressionId(), main.getVersionId()));

        assertThat(textStoreService.read(TextStoreEntityType.EXPRESSION, key, "expr")).isNull();
    }

    @Test
    @DisplayName("같은 version 안에서 같은 name 은 둘 수 없다")
    void nameIsUniquePerVersion() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        String name = "dup_" + UUID.randomUUID().toString().substring(0, 6);
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name(name).expr("SUM(a)").build());

        assertThatThrownBy(() -> expressionRepository.saveAndFlush(
                        SemanticExpression.builder().versionId(main.getVersionId()).name(name).expr("SUM(b)").build()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
