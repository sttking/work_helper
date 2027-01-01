package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;

/**
 * Purpose: incident — 대소문자만 바꾸는 expr 편집이 변경 감지를 우회했다. 변경 감지가
 *          {@code equalsIgnoreCase} 였던 반면 저장은 새 값으로 이뤄져, {@code sum(a)} → {@code SUM(a)}
 *          편집이 "변경 없음"으로 분류되면서 검증 없이 저장됐다.
 *
 *          expr 은 raw SQL fragment 라 {@code status = 'A'} 와 {@code status = 'a'} 는 서로 다른
 *          SQL 이다 — 그래서 대소문자만 바뀐 편집도 실제 변경이고 expr 검증을 거친다. 식별자는 name 이라 이
 *          편집이 다른 항목과 충돌하는 일은 없고, 충돌은 name 에서만 난다(대소문자까지 같은 name).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("expr 대소문자 변경 — 변경 감지를 우회하지 못하고, 충돌은 name 에서만 난다")
class SemanticLayerServiceExprCaseChangeTest {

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

    private void runTransactionCallbackInline() {
        when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });
    }

    @Test
    @DisplayName("expression: 대소문자만 바뀌어도 '실제 변경' 이므로 expr validation 을 거쳐 저장된다")
    void expressionCaseOnlyChangeIsValidatedAndSaved() {
        Long versionId = 100L;
        SemanticExpression edited = expression(7L, versionId, "합계", "sum(orders.amount)");

        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(7L, versionId))).thenReturn(Optional.of(edited));
        when(expressionRepository.save(any(SemanticExpression.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setExpr("SUM(orders.amount)");

        SemanticExpression saved = service.updateExpression(versionId, 7L, dto);

        verify(validationService).validateExpressionExpr(versionId, "SUM(orders.amount)", null);
        assertThat(saved.getExpr()).isEqualTo("SUM(orders.amount)");
    }

    @Test
    @DisplayName("expression: 주석만 고친 편집도 실제 변경이라 저장된다")
    void expressionCommentOnlyChangeIsSaved() {
        Long versionId = 100L;
        SemanticExpression edited = expression(7L, versionId, "합계", "/* 옛 설명 */ SUM(orders.amount)");

        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(7L, versionId))).thenReturn(Optional.of(edited));
        when(expressionRepository.save(any(SemanticExpression.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setExpr("/* 새 설명 */ SUM(orders.amount)");

        SemanticExpression saved = service.updateExpression(versionId, 7L, dto);

        assertThat(saved.getExpr()).isEqualTo("/* 새 설명 */ SUM(orders.amount)");
        verify(expressionRepository).save(any(SemanticExpression.class));
    }

    @Test
    @DisplayName("expression: 이미 있는 name 으로 바꾸면 거부된다")
    void expressionRenameToExistingNameIsRejected() {
        Long versionId = 100L;
        SemanticExpression edited = expression(7L, versionId, "합계", "SUM(orders.amount)");
        SemanticExpression other = expression(8L, versionId, "총합", "SUM(orders.total)");

        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(7L, versionId))).thenReturn(Optional.of(edited));
        when(expressionRepository.findByVersionIdAndName(versionId, "총합")).thenReturn(Optional.of(other));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("총합");

        assertThatThrownBy(() -> service.updateExpression(versionId, 7L, dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 있습니다");

        verify(expressionRepository, never()).save(any(SemanticExpression.class));
    }

    @Test
    @DisplayName("join: join 이름이 expression 이름과도 겹칠 수 없다 — [[이름]] 인용이 한 이름공간이다")
    void joinRenameToExistingExpressionNameIsRejected() {
        Long versionId = 100L;
        SemanticJoin edited = join(3L, versionId, "LEFT JOIN items ON a = b");
        SemanticExpression expression = expression(8L, versionId, "합계", "SUM(orders.amount)");

        runTransactionCallbackInline();
        when(joinRepository.findById(new SemanticJoin.PK(3L, versionId))).thenReturn(Optional.of(edited));
        when(expressionRepository.findByVersionIdAndName(versionId, "합계")).thenReturn(Optional.of(expression));

        SlJoinDto dto = new SlJoinDto();
        dto.setName("합계");

        assertThatThrownBy(() -> service.updateJoin(versionId, 3L, dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 있습니다");

        verify(joinRepository, never()).save(any(SemanticJoin.class));
    }

    @Test
    @DisplayName("expression: 대소문자만 바꾸는 rename 은 대소문자를 접는 collation 에서 자기 행이 조회돼도 통과한다")
    void expressionCaseOnlyRenamePassesWhenCollationFoldsCase() {
        Long versionId = 100L;
        SemanticExpression edited = expression(7L, versionId, "abc", "SUM(orders.amount)");

        runTransactionCallbackInline();
        when(expressionRepository.findById(new SemanticExpression.PK(7L, versionId))).thenReturn(Optional.of(edited));
        when(expressionRepository.findByVersionIdAndName(versionId, "Abc")).thenReturn(Optional.of(edited));
        when(expressionRepository.save(any(SemanticExpression.class))).thenAnswer(inv -> inv.getArgument(0));

        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("Abc");

        assertThat(service.updateExpression(versionId, 7L, dto).getName()).isEqualTo("Abc");
    }

    @Test
    @DisplayName("join: 대소문자만 바꾸는 rename 은 대소문자를 접는 collation 에서 자기 행이 조회돼도 통과한다")
    void joinCaseOnlyRenamePassesWhenCollationFoldsCase() {
        Long versionId = 100L;
        SemanticJoin edited = join(3L, versionId, "LEFT JOIN items ON a = b");

        runTransactionCallbackInline();
        when(joinRepository.findById(new SemanticJoin.PK(3L, versionId))).thenReturn(Optional.of(edited));
        when(joinRepository.findByVersionIdAndName(versionId, "JOIN_3")).thenReturn(Optional.of(edited));
        when(joinRepository.save(any(SemanticJoin.class))).thenAnswer(inv -> inv.getArgument(0));

        SlJoinDto dto = new SlJoinDto();
        dto.setName("JOIN_3");

        assertThat(service.updateJoin(versionId, 3L, dto).getName()).isEqualTo("JOIN_3");
    }

    private static SemanticExpression expression(Long id, Long versionId, String name, String expr) {
        SemanticExpression e = SemanticExpression.builder()
                .versionId(versionId).name(name).expr(expr).build();
        ReflectionTestUtils.setField(e, "expressionId", id);
        return e;
    }

    private static SemanticJoin join(Long id, Long versionId, String expr) {
        SemanticJoin j = SemanticJoin.builder().versionId(versionId).name("join_" + id).expr(expr).build();
        ReflectionTestUtils.setField(j, "joinId", id);
        return j;
    }
}
