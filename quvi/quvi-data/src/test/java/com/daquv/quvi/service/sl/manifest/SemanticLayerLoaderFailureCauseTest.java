package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.exception.BusinessException;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.JsonProcessingException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551) manifest 를 읽다 난 NPE·DB 예외가 원인 없이 "... - null" 로만 다시 던져져
 *          어디서 났는지 알 수 없었다. 로더가 다시 던지는 예외에는 원래 예외가 원인으로 남는다.
 *          그 message 에는 원문(DB driver 문구·manifest JSON 조각)과 userId 가 실리지 않는다 — message 는 tool 결과로
 *          LLM 에 간다(#4851).
 */
class SemanticLayerLoaderFailureCauseTest {

    private static final Long VERSION_ID = 7L;
    private static final String USER_ID = "user1";
    private static final String DRIVER_MESSAGE = "ORA-00942: table or view \"HR\".\"SALARY_SECRET\" does not exist";

    @Test
    void loadFailureKeepsTheOriginalException() {
        SemanticService semanticService = mock(SemanticService.class);
        IllegalStateException original = new IllegalStateException(DRIVER_MESSAGE);
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenThrow(original);

        assertThatThrownBy(() -> new SemanticLayerLoader(USER_ID, semanticService, VERSION_ID).loadSemanticLayer())
                .isInstanceOf(BusinessException.class)
                .hasCause(original)
                .message().doesNotContain("SALARY_SECRET", "ORA-00942", USER_ID);
    }

    @Test
    void parseFailureKeepsTheOriginalException() {
        SemanticService semanticService = mock(SemanticService.class);
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn("{\"SALARY_SECRET\": not json");

        assertThatThrownBy(() -> new SemanticLayerLoader(USER_ID, semanticService, VERSION_ID).loadSemanticLayer())
                .isInstanceOf(BusinessException.class)
                .hasCauseInstanceOf(JsonProcessingException.class)
                .message().doesNotContain("SALARY_SECRET", USER_ID);
    }
}
