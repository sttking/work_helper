package com.daquv.quvi.service;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Eval Run 보존일수·보존개수는 1 이상만 저장된다. 0 이하가 저장되면 다음 실행의 retention 이 방금 끝난 run 까지
 * 그 Universe 의 Eval Run 을 모두 지우고, 음수 보존개수는 그 뒤 매 실행의 정리를 실패시켰다. 비우기는 기본값으로 돌아가므로 받는다.
 */
class EvalRunRetentionSettingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void zeroAndNegativeRetentionAreRefused() {
        for (String body : List.of("{\"evalRetentionDays\":0}", "{\"evalRetentionDays\":-7}",
                "{\"evalRetentionMaxRuns\":0}", "{\"evalRetentionMaxRuns\":\"-1\"}")) {
            assertThatThrownBy(() -> SettingService.requireEvalRunRetention(JSON.readTree(body)))
                    .as(body).isInstanceOf(BusinessException.class).hasMessageContaining("1 이상");
        }
    }

    @Test
    void aPositiveRetentionClearingOrAbsenceIsAccepted() {
        for (String body : List.of("{\"evalRetentionDays\":1}", "{\"evalRetentionMaxRuns\":\"50\"}",
                "{\"evalRetentionDays\":null}", "{\"evalRetentionMaxRuns\":null}", "{\"tableTopK\":10}")) {
            assertThatCode(() -> SettingService.requireEvalRunRetention(JSON.readTree(body))).as(body).doesNotThrowAnyException();
        }
    }
}
