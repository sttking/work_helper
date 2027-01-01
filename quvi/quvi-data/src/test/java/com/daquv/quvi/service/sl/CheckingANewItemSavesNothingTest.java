package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;

/**
 * Purpose: refactor-safety — 새 Expression·Join 의 식을 저장 검사에만 돌리면 저장이 낼 거절 문구를 그대로 돌려주고, 통과해도 아무것도
 * 저장하지 않는다. 미리 보기가 저장으로 새면 main 에 대고 묻는 일이 main 을 바꾼다.
 */
@ExtendWith(MockitoExtension.class)
class CheckingANewItemSavesNothingTest {

    private static final long MAIN = 1L;

    @Mock private SlValidationService validationService;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private TransactionTemplate transactionTemplate;
    @Mock private VersionWriteGuard versionWriteGuard;

    @InjectMocks private SemanticLayerService service;

    @BeforeEach
    void nothingMaySave() {
        lenient().when(expressionRepository.save(any(SemanticExpression.class)))
                .thenThrow(new AssertionError("a check saved an Expression"));
        lenient().when(joinRepository.save(any(SemanticJoin.class)))
                .thenThrow(new AssertionError("a check saved a Join"));
        lenient().when(transactionTemplate.execute(any()))
                .thenThrow(new AssertionError("a check opened a write"));
        lenient().doThrow(new AssertionError("a check asked for a writable Version"))
                .when(versionWriteGuard).checkWritable(anyLong());
    }

    @Test
    void anExpressionThatPassesTheSaveGateIsReportedAsPassedAndNotSaved() {
        assertThat(service.refusalOfNewExpression(MAIN, "weekend_days", "orders.day_no IN (6, 7)", true)).isNull();
    }

    @Test
    void anExpressionNamingAMissingColumnGetsTheSaveGatesOwnRefusal() {
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "Expression expr 카탈로그 검증 실패: orders.venue_name"))
                .when(validationService).validateExpressionExpr(eq(MAIN), eq("orders.venue_name = 'A'"), isNull());

        assertThat(service.refusalOfNewExpression(MAIN, "venue_a", "orders.venue_name = 'A'", true))
                .contains("orders.venue_name");
    }

    @Test
    void aJoinThatFailsTheSaveGateGetsTheSameRefusal() {
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "Join expr 파싱 실패: near JOIN"))
                .when(validationService).validateJoinExpr(anyLong(), anyString(), isNull());

        assertThat(service.refusalOfNewJoin(MAIN, "orders_regions", "JOIN regions ON")).contains("파싱 실패");
    }

    @Test
    void aJoinThatPassesIsNotSaved() {
        assertThat(service.refusalOfNewJoin(MAIN, "orders_regions",
                "JOIN regions ON orders.region_id = regions.region_id")).isNull();
    }

    @Test
    void anEmptyNameIsRefusedBeforeAnyCheckRuns() {
        assertThat(service.refusalOfNewExpression(MAIN, " ", "1 = 1", false)).contains("이름");
    }
}
