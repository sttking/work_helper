package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 주석 밖 SQL 에 쓴 {@code [[..]]} 인용과 닫히지 않은 주석은 방언과 무관하게 같은 이유로
 *          저장 전에 거부된다. 대괄호를 식별자 인용으로 쓰는 방언은 인용을 이유를 알 수 없는 "닫히지 않은 [ 인용"
 *          으로, 나머지 방언은 배열로 읽어 통과시켰다 — 앞은 편집이 막히고 뒤는 실행에서 깨질 SQL 이 저장된다.
 *          Join 은 호출하지 않으므로 호출을 거부하되, 문자열 리터럴·주석 안의 글은 호출로 읽지 않는다.
 */
@DisplayName("SL expr 저장 관문 — 주석 밖 인용·닫히지 않은 주석")
class SlValidationFragmentGateTest extends BaseSlIntegrationTest {

    private static final Long ANY_VERSION = 1L;

    @Autowired private SlValidationService validationService;

    @ParameterizedTest
    @ValueSource(strings = {"sap_iq", "tsql", "postgres", "oracle"})
    @DisplayName("Expression 본문의 [[..]] 인용은 어느 방언에서도 인용 자리를 짚어 거부되고, 다른 Expression 은 EXPRESSION() 으로 부르라고 안내한다")
    void expressionCitationInSql_rejectedInEveryDialect(String dialect) {
        assertThatThrownBy(() -> validationService.validateExpressionExpr(ANY_VERSION,
                "SUM(CASE WHEN [[T_ACCT.KND]] = '01' THEN 1 ELSE 0 END)", new SqlAnalysisService(null, dialect)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[T_ACCT.KND]]")
                .hasMessageContaining("주석 안에서만")
                .hasMessageContaining("EXPRESSION('이름') 으로 부르고");
    }

    @ParameterizedTest
    @ValueSource(strings = {"sap_iq", "postgres"})
    @DisplayName("Join 본문의 [[..]] 인용도 같은 이유로 거부되고, Join 은 부르지 않으니 풀어 쓰라고 안내한다")
    void joinCitationInSql_rejected(String dialect) {
        assertThatThrownBy(() -> validationService.validateJoinExpr(ANY_VERSION,
                "JOIN T_CUST ON [[T_ACCT.CUST_NO]] = T_CUST.CUST_NO", new SqlAnalysisService(null, dialect)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("주석 안에서만")
                .hasMessageContaining("그 식을 풀어 씁니다")
                .hasMessageNotContaining("EXPRESSION('");
    }

    @ParameterizedTest
    @ValueSource(strings = {"sap_iq", "postgres"})
    @DisplayName("닫히지 않은 주석은 파서가 조용히 삼키더라도 거부된다")
    void unclosedComment_rejected(String dialect) {
        assertThatThrownBy(() -> validationService.validateExpressionExpr(ANY_VERSION,
                "SUM(T_ACCT.AMT) /* 합계 [[T_ACCT.AMT]]", new SqlAnalysisService(null, dialect)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("닫히지 않은 /* 주석");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "JOIN T_CUST ON T_ACCT.CUST_NO = T_CUST.CUST_NO AND T_CUST.NOTE = 'EXPRESSION(x)'",
            "JOIN T_CUST ON T_ACCT.CUST_NO = T_CUST.CUST_NO AND T_CUST.NOTE = 'a ''EXPRESSION ('' b'",
            "JOIN T_CUST ON T_ACCT.CUST_NO = T_CUST.CUST_NO /* EXPRESSION('x') */"})
    @DisplayName("Join 의 문자열 리터럴·주석 안에 적힌 EXPRESSION( 은 호출이 아니어서 호출 거부에 걸리지 않는다")
    void joinTextInLiteralOrComment_isNoCall(String join) {
        assertThatThrownBy(() -> validationService.validateJoinExpr(ANY_VERSION, join,
                new SqlAnalysisService(null, "postgres")))
                .hasMessageNotContaining("EXPRESSION() 을 쓰지");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "JOIN T_CUST ON T_ACCT.CUST_NO = T_CUST.CUST_NO AND EXPRESSION('x')",
            "JOIN T_CUST ON T_ACCT.CUST_NO = T_CUST.CUST_NO AND T_CUST.NOTE = 'a' AND expression ('x')"})
    @DisplayName("Join 본문의 EXPRESSION() 호출은 거부된다")
    void joinCall_rejected(String join) {
        assertThatThrownBy(() -> validationService.validateJoinExpr(ANY_VERSION, join,
                new SqlAnalysisService(null, "postgres")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXPRESSION() 을 쓰지");
    }
}
