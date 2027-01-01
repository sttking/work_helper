package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;

/**
 * Purpose: invariant — 검증에서 거절된 expression·join 편집은 branch 의 마지막 변경 시각을 옮기지 않는다.
 *
 *          시각과 쓴 사람은 편집 트랜잭션 안의 쓰기 게이트가 남긴다(커밋된 뒤 찍힌다). 트랜잭션 밖의 앞선 판정은
 *          아무것도 남기지 않으므로, 검증이 던진 편집은 그 게이트에 닿지 못한다.
 *
 * Rule: SV-I25
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("expression·join 편집 — 검증에서 거절되면 쓰기 게이트가 시각을 남기지 않는다")
class SemanticLayerEditStampsAfterValidationTest {

    private static final Long VERSION_ID = 100L;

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
    @Mock SemanticContexts semanticContexts;
    @Mock ApplicationEventPublisher eventPublisher;

    @InjectMocks
    SemanticLayerService service;

    @Test
    @DisplayName("검증이 던진 expression 생성은 앞선 판정만 지나고 시각을 남기는 게이트에 닿지 않는다")
    void rejectedExpressionCreateNeverReachesTheStampingGate() {
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "invalid expr"))
                .when(validationService).validateExpressionExpr(any(), any(), any());

        SlExpressionDto dto = new SlExpressionDto();
        dto.setName("합계");
        dto.setExpr("SUM(");

        assertThatThrownBy(() -> service.createExpression(VERSION_ID, dto)).isInstanceOf(BusinessException.class);

        verify(versionWriteGuard).checkWritable(VERSION_ID);
        verify(versionWriteGuard, never()).rejectIfNotWritable(any(Long.class));
    }

    @Test
    @DisplayName("검증이 던진 join 생성은 앞선 판정만 지나고 시각을 남기는 게이트에 닿지 않는다")
    void rejectedJoinCreateNeverReachesTheStampingGate() {
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "invalid join"))
                .when(validationService).validateJoinExpr(any(), any(), any());

        SlJoinDto dto = new SlJoinDto();
        dto.setName("주문-고객");
        dto.setExpr("a.id = b.id");

        assertThatThrownBy(() -> service.createJoin(VERSION_ID, dto)).isInstanceOf(BusinessException.class);

        verify(versionWriteGuard).checkWritable(VERSION_ID);
        verify(versionWriteGuard, never()).rejectIfNotWritable(any(Long.class));
    }
}
