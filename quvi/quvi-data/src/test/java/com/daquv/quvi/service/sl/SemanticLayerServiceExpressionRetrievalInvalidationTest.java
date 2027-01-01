package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.sqlast.dialect.Dialect;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;

/**
 * Purpose: invariant — Expression·Join 을 만들고 고치고 지우는 쓰기는 성공하면 그 Version 의 변경을 낸다.
 *          검색·참조·label·join 인접 색인은 그 이벤트로만 커밋 뒤에 비워진다 — 내지 않으면 바뀐 식이 다음
 *          무효화까지 옛 색인으로 실리고, 트랜잭션 안에서 직접 비우면 커밋 전 창에 옛 데이터로 다시 채워진다.
 *          같은 이름으로 거부된 쓰기는 내지 않는다.
 *          verify-mock 은 delegation 검증이 아니라 cross-cutting stale-state 게이트다 — 이벤트를 냈는지 자체가 부작용이다.
 */
@ExtendWith(MockitoExtension.class)
class SemanticLayerServiceExpressionRetrievalInvalidationTest {

    @Mock SemanticTableRepository tableRepository;
    @Mock SemanticColumnRepository columnRepository;
    @Mock SemanticExpressionRepository expressionRepository;
    @Mock SemanticJoinRepository joinRepository;
    @Mock SlCascadeService cascadeService;
    @Mock SlValidationService validationService;
    @Mock VersionWriteGuard versionWriteGuard;
    @Mock ColumnDescriptionHelper columnDescriptionHelper;
    @Mock CustomContextCitations customContextCitations;
    @Mock TransactionTemplate transactionTemplate;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    SemanticLayerService service;

    @BeforeEach
    void wireNamespace() {
        ReflectionTestUtils.setField(service, "semanticNamespace",
                new SemanticNamespace(expressionRepository, joinRepository, tableRepository, semanticContexts));
    }

    /** transactionTemplate.execute(cb) 가 콜백을 즉시 실행하도록 stub — write 로직이 콜백 안으로 옮겨졌다. */
    private void runTransactionCallbackInline() {
        when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });
    }

    @Test
    @DisplayName("createExpression: 성공 시 Version 변경을 낸다")
    void createExpressionPublishesVersionChange() {
        Long versionId = 100L;
        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("총매출");
        dto.setExpr("/* 총 매출 */ SUM(orders.amount)");

        runTransactionCallbackInline();
        when(expressionRepository.save(any(SemanticExpression.class)))
                .thenAnswer(inv -> {
                    SemanticExpression e = inv.getArgument(0);
                    ReflectionTestUtils.setField(e, "expressionId", 1L);
                    return e;
                });

        service.createExpression(versionId, dto);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("updateExpression: 성공 시 Version 변경을 낸다")
    void updateExpressionPublishesVersionChange() {
        Long expressionId = 7L;
        Long versionId = 100L;
        SemanticExpression existing = expression(expressionId, versionId,
                "총매출", "/* old desc */ SUM(orders.amount)");
        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(expressionId, versionId))).thenReturn(Optional.of(existing));
        when(expressionRepository.save(any(SemanticExpression.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setExpr("/* new desc */ SUM(orders.amount)");

        service.updateExpression(versionId, expressionId, dto);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("deleteExpression: 성공 시 Version 변경을 낸다")
    void deleteExpressionPublishesVersionChange() {
        Long expressionId = 7L;
        Long versionId = 100L;
        SemanticExpression existing = expression(expressionId, versionId,
                "총매출", "SUM(orders.amount)");
        when(expressionRepository.findById(new SemanticExpression.PK(expressionId, versionId))).thenReturn(Optional.of(existing));
        when(cascadeService.callGraph(eq(versionId), any()))
                .thenReturn(ExpressionCallGraph.of(List.of(), (Dialect) null));

        service.deleteExpression(versionId, expressionId, true);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("createExpression: 같은 이름 거부 시 Version 변경을 내지 않는다")
    void createExpressionDuplicateDoesNotPublish() {
        Long versionId = 100L;
        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("총매출");
        dto.setExpr("SUM(orders.amount)");

        SemanticExpression dup = expression(1L, versionId, "총매출", "SUM(orders.amount)");
        runTransactionCallbackInline();
        when(expressionRepository.findByVersionIdAndName(versionId, "총매출"))
                .thenReturn(Optional.of(dup));

        // 삼키지 않고 잠근다 — 거부가 사라지면(=중복이 통과하면) 이 테스트가 먼저 깨져야 한다.
        assertThatThrownBy(() -> service.createExpression(versionId, dto))
                .isInstanceOf(BusinessException.class);

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("updateExpression: 이름을 바꿔도 Version 변경을 낸다")
    void renameExpressionPublishesVersionChange() {
        Long expressionId = 7L;
        Long versionId = 100L;
        SemanticExpression existing = expression(expressionId, versionId, "총매출", "SUM(orders.amount)");
        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(expressionId, versionId))).thenReturn(Optional.of(existing));
        when(expressionRepository.save(any(SemanticExpression.class))).thenAnswer(inv -> inv.getArgument(0));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("순매출");

        service.updateExpression(versionId, expressionId, dto);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("updateJoin: 이름을 바꿔도 Version 변경을 낸다")
    void renameJoinPublishesVersionChange() {
        Long joinId = 3L;
        Long versionId = 100L;
        SemanticJoin existing = SemanticJoin.builder()
                .versionId(versionId).name("주문_고객").expr("orders.cid = customers.id").build();
        ReflectionTestUtils.setField(existing, "joinId", joinId);
        runTransactionCallbackInline();
        when(joinRepository.findById(new SemanticJoin.PK(joinId, versionId))).thenReturn(Optional.of(existing));
        when(joinRepository.save(any(SemanticJoin.class))).thenAnswer(inv -> inv.getArgument(0));

        SlJoinDto dto = new SlJoinDto();
        dto.setName("주문_회원");

        service.updateJoin(versionId, joinId, dto);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("createJoin: 성공 시 Version 변경을 낸다")
    void createJoinPublishesVersionChange() {
        Long versionId = 100L;
        SlJoinDto dto = new SlJoinDto();
        dto.setName("주문_고객");
        dto.setExpr("orders.cid = customers.id");
        runTransactionCallbackInline();
        when(joinRepository.save(any(SemanticJoin.class))).thenAnswer(inv -> inv.getArgument(0));

        service.createJoin(versionId, dto);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    @Test
    @DisplayName("deleteJoin: 성공 시 Version 변경을 낸다")
    void deleteJoinPublishesVersionChange() {
        Long joinId = 3L;
        Long versionId = 100L;
        SemanticJoin existing = SemanticJoin.builder()
                .versionId(versionId).name("주문_고객").expr("orders.cid = customers.id").build();
        ReflectionTestUtils.setField(existing, "joinId", joinId);
        when(joinRepository.findById(new SemanticJoin.PK(joinId, versionId))).thenReturn(Optional.of(existing));

        service.deleteJoin(versionId, joinId);

        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }

    private static SemanticExpression expression(Long id, Long versionId,
                                                   String name, String expr) {
        SemanticExpression e = SemanticExpression.builder()
                .versionId(versionId)
                .name(name)
                .expr(expr)
                .build();
        ReflectionTestUtils.setField(e, "expressionId", id);
        return e;
    }
}
