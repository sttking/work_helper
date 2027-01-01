package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse.EvalRefs;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Eval 의 references 추출이 서버 쪽에서 실패하면(분석기 생성·분석 호출), 그 Eval Case 의 error 칸에는
 * 정해진 문구와 오류 ID 만 오르고 예외 원문(내부 주소·드라이버 문구)은 오르지 않는다. turn-0 gold·pred·후속 턴 gold 모두 같다.
 * 사람이 쓴 SQL 을 읽지 못한 사유와 사람이 고칠 거절(4xx)은 그 문장 그대로다.
 *
 * Rule: SS-I9
 */
@ExtendWith(MockitoExtension.class)
class EvalReferenceFailureWordingTest {

    private static final Long VERSION_ID = 42L;
    private static final String RAW = "Connection refused: 10.0.0.5:5432";

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;

    @Mock
    private SqlAnalysisService sqlAnalysis;

    @InjectMocks
    private EvalCaseReferenceService service;

    @BeforeEach
    void setUp() {
        MDC.put("requestId", "req-1");
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void anAnalyzerThatCannotBeBuiltShowsTheFixedWordingAndTheErrorIdOnly() {
        storedCase("SELECT amt FROM sales", null);
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenThrow(new IllegalStateException(RAW));

        EvalRefs refs = service.extractReferences(VERSION_ID, List.of(1)).getReferences().get(1);

        assertThat(refs.getError()).contains("req-1").doesNotContain("10.0.0.5");
    }

    @Test
    void aFailedAnalysisOfGoldPredOrFollowUpTurnShowsTheErrorIdNotTheRawText() {
        storedCase("SELECT a FROM t0", "[{\"question\":\"q1\",\"goldSql\":\"SELECT b FROM t1\"}]");
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenReturn(sqlAnalysis);
        when(sqlAnalysis.analyze(eq("SELECT a FROM t0"), eq(false))).thenReturn(AnalysisFixtures.analyzed().build());
        when(sqlAnalysis.analyze(eq("SELECT b FROM t1"), eq(false))).thenThrow(new IllegalStateException(RAW));
        when(sqlAnalysis.analyze(eq("SELECT p FROM t0"), eq(false))).thenThrow(new IllegalStateException(RAW));

        EvalRefs refs = service.extractReferences(VERSION_ID, List.of(1),
                Map.of(1, List.of("SELECT p FROM t0"))).getReferences().get(1);

        assertThat(refs.getPredRefs().getError()).contains("req-1").doesNotContain("10.0.0.5");
        assertThat(refs.getTurns().get(0).getError()).contains("req-1").doesNotContain("10.0.0.5");
    }

    @Test
    void aRefusalThePersonCanActOnStaysAsWritten() {
        storedCase("SELECT amt FROM sales", null);
        String refusal = "Semantic Layer 버전을 찾을 수 없습니다.";
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, refusal));

        EvalRefs refs = service.extractReferences(VERSION_ID, List.of(1)).getReferences().get(1);

        assertThat(refs.getError()).isEqualTo(refusal);
    }

    @Test
    void aStatementTheAnalyzerCannotReadKeepsItsReason() {
        storedCase("SELECT WHERE x", null);
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenReturn(sqlAnalysis);
        when(sqlAnalysis.analyze(eq("SELECT WHERE x"), eq(false)))
                .thenReturn(AnalysisFixtures.unreadable("Expected table name at line 1"));

        EvalRefs refs = service.extractReferences(VERSION_ID, List.of(1)).getReferences().get(1);

        assertThat(refs.getError()).contains("Expected table name");
    }

    private void storedCase(String goldSql, String followUpJson) {
        Map<String, String> fields = new HashMap<>();
        fields.put("goldSql", goldSql);
        if (followUpJson != null) fields.put("followUpTurns", followUpJson);
        Map<String, Map<String, String>> textMap = new HashMap<>();
        textMap.put("1", fields);
        when(textStoreService.readBatchMultiField(any(TextStoreEntityType.class), any(), any())).thenReturn(textMap);
    }
}
