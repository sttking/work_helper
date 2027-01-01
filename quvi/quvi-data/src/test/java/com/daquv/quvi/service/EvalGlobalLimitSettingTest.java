package com.daquv.quvi.service;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Eval 전역 시간·Tool 호출 수 상한은 1 이상만 저장된다. 이 상한은 자기 값이 없는 Eval Case 전부의
 * fallback 이라, 0 이나 음수가 저장되면 정답인 case 까지 모두 상한 초과로 실패한다. 비우기는 "검사하지 않음"이라 받는다.
 */
class EvalGlobalLimitSettingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void zeroAndNegativeLimitsAreRefused() {
        for (String body : List.of("{\"evalGlobalMaxNl2sqlTimeMs\":0}", "{\"evalGlobalMaxSqlExecTimeMs\":-1}",
                "{\"evalGlobalMaxTotalToolCalls\":0}", "{\"evalGlobalMaxNl2sqlTimeMs\":\"-5\"}")) {
            assertThatThrownBy(() -> SettingService.requireEvalLimits(JSON.readTree(body)))
                    .as(body).isInstanceOf(BusinessException.class).hasMessageContaining("1 이상");
        }
    }

    @Test
    void aPositiveLimitClearingOrAbsenceIsAccepted() {
        for (String body : List.of("{\"evalGlobalMaxNl2sqlTimeMs\":1}", "{\"evalGlobalMaxSqlExecTimeMs\":\"3000\"}",
                "{\"evalGlobalMaxTotalToolCalls\":12}", "{\"evalGlobalMaxTotalToolCalls\":null}", "{\"tableTopK\":10}")) {
            assertThatCode(() -> SettingService.requireEvalLimits(JSON.readTree(body))).as(body).doesNotThrowAnyException();
        }
    }
}
