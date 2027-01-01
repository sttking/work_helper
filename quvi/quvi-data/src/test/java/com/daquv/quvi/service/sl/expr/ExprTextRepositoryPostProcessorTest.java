package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — repository 를 감싼 층은 읽을 때 expr 을 채우고, 저장할 때 바뀐 expr 만 text_store 에 쓰고,
 *          지울 때 text_store 의 본문을 먼저 지운 뒤 행을 지운다. 저장소는 mock 이라 이 층의 판정만 본다.
 */
class ExprTextRepositoryPostProcessorTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<TextStoreService> provider = mock(ObjectProvider.class);
    private final TextStoreService text = mock(TextStoreService.class);
    private final SemanticExpressionRepository target = mock(SemanticExpressionRepository.class);
    private final SemanticExpressionRepository repo;

    ExprTextRepositoryPostProcessorTest() {
        when(provider.getObject()).thenReturn(text);
        repo = (SemanticExpressionRepository) new ExprTextRepositoryPostProcessor(provider)
                .postProcessAfterInitialization(target, "semanticExpressionRepository");
    }

    private static SemanticExpression saved(long id, String expr) {
        SemanticExpression e = SemanticExpression.builder().versionId(1L).name("n" + id).expr(expr).build();
        ReflectionTestUtils.setField(e, "expressionId", id);
        return e;
    }

    @Test
    @DisplayName("새로 저장하면 expr 을 {versionId}:{id} 키로 text_store 에 쓴다")
    void saveWritesNewExpr() {
        SemanticExpression e = saved(5L, "SUM(a)");
        when(target.saveAndFlush(e)).thenReturn(e);

        repo.saveAndFlush(e);

        verify(text).write(TextStoreEntityType.EXPRESSION, "1:5", "expr", "SUM(a)");
    }

    @Test
    @DisplayName("읽으면 text_store 의 값이 채워져 나오고, 다시 저장해도 바뀌지 않았으면 쓰지 않는다")
    void loadHydratesAndUnchangedSaveWritesNothing() {
        SemanticExpression row = saved(5L, null);
        when(target.findByVersionIdOrderByExpressionIdAsc(1L)).thenReturn(List.of(row));
        when(text.readBatch(eq(TextStoreEntityType.EXPRESSION), any(), eq("expr"))).thenReturn(Map.of("1:5", "SUM(a)"));

        List<SemanticExpression> loaded = repo.findByVersionIdOrderByExpressionIdAsc(1L);

        assertThat(loaded.get(0).getExpr()).isEqualTo("SUM(a)");
        when(target.save(row)).thenReturn(row);
        repo.save(row);
        verify(text, never()).write(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Optional 로 읽어도 채워진다")
    void optionalLoadHydrates() {
        SemanticExpression row = saved(5L, null);
        when(target.findByVersionIdAndName(1L, "n5")).thenReturn(Optional.of(row));
        when(text.readBatch(eq(TextStoreEntityType.EXPRESSION), any(), eq("expr"))).thenReturn(Map.of("1:5", "SUM(a)"));

        assertThat(repo.findByVersionIdAndName(1L, "n5").orElseThrow().getExpr()).isEqualTo("SUM(a)");
    }

    @Test
    @DisplayName("이름만 읽으면 text_store 를 읽지 않는다")
    void nameProjectionReadsNoText() {
        when(target.findNamesByVersionId(1L)).thenReturn(List.of("n5", "n6"));

        assertThat(repo.findNamesByVersionId(1L)).containsExactly("n5", "n6");
        verify(text, never()).readBatch(any(), any(), any());
    }

    @Test
    @DisplayName("고친 뒤 저장하면 새 값만 쓴다")
    void changedSaveWritesNewValue() {
        SemanticExpression row = saved(5L, null);
        when(target.findByVersionIdOrderByExpressionIdAsc(1L)).thenReturn(List.of(row));
        when(text.readBatch(eq(TextStoreEntityType.EXPRESSION), any(), eq("expr"))).thenReturn(Map.of("1:5", "SUM(a)"));
        repo.findByVersionIdOrderByExpressionIdAsc(1L);
        row.setExpr("/* 설명 */ SUM(a)");
        when(target.save(row)).thenReturn(row);

        repo.save(row);

        verify(text).write(TextStoreEntityType.EXPRESSION, "1:5", "expr", "/* 설명 */ SUM(a)");
    }

    @Test
    @DisplayName("엔티티·PK·version 으로 지우면 text_store 도 지운다")
    void deleteRemovesTextRows() {
        SemanticExpression row = saved(5L, "SUM(a)");

        repo.delete(row);
        verify(text).deleteByEntityIds(TextStoreEntityType.EXPRESSION, List.of("1:5"));

        repo.deleteById(new SemanticExpression.PK(6L, 1L));
        verify(text).deleteByEntityIds(TextStoreEntityType.EXPRESSION, List.of("1:6"));

        when(target.findIdsByVersionId(1L)).thenReturn(List.of(7L, 8L));
        repo.deleteByVersionId(1L);
        verify(text).deleteByEntityIds(TextStoreEntityType.EXPRESSION, List.of("1:7", "1:8"));
        verify(text, never()).deleteByEntityIdPrefix(any(), any());
    }

    @Test
    @DisplayName("지울 때는 text_store 의 본문을 먼저 지우고 행을 지운다 — 자식이 부모보다 먼저다")
    void deleteRemovesTextBeforeRow() {
        SemanticExpression row = saved(5L, "SUM(a)");
        when(target.findIdsByVersionId(1L)).thenReturn(List.of(7L));

        repo.delete(row);
        repo.deleteByVersionId(1L);

        InOrder order = inOrder(text, target);
        order.verify(text).deleteByEntityIds(TextStoreEntityType.EXPRESSION, List.of("1:5"));
        order.verify(target).delete(row);
        order.verify(text).deleteByEntityIds(TextStoreEntityType.EXPRESSION, List.of("1:7"));
        order.verify(target).deleteByVersionId(1L);
    }

    @Test
    @DisplayName("저장이 넘긴 것과 다른 인스턴스(merge 사본)를 돌려줘도 expr 은 그 사본으로 건너가 저장된다")
    void mergedCopyReceivesTheExprBeforeWriting() {
        SemanticExpression passed = SemanticExpression.builder().versionId(1L).name("n9").expr("SUM(b)").build();
        // Spring Data 는 복합 PK 엔티티를 merge 로 저장한다 — 사본은 id 를 갖지만 비영속 expr 은 비어 있다.
        SemanticExpression merged = SemanticExpression.class.cast(newEmptyCopy(9L, "n9"));
        when(target.save(passed)).thenReturn(merged);

        SemanticExpression result = repo.save(passed);

        assertThat(result).isSameAs(merged);
        assertThat(result.getExpr()).isEqualTo("SUM(b)");
        verify(text).write(TextStoreEntityType.EXPRESSION, "1:9", "expr", "SUM(b)");
    }

    private static SemanticExpression newEmptyCopy(long id, String name) {
        // 읽어 온 것처럼 비영속 필드가 비어 있는 인스턴스 — protected 생성자라 리플렉션으로 만든다.
        try {
            var ctor = SemanticExpression.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            SemanticExpression e = ctor.newInstance();
            ReflectionTestUtils.setField(e, "expressionId", id);
            ReflectionTestUtils.setField(e, "versionId", 1L);
            ReflectionTestUtils.setField(e, "name", name);
            return e;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
