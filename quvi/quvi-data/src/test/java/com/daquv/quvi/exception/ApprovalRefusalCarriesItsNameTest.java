package com.daquv.quvi.exception;

import com.daquv.quvi.dto.common.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 승인 틀의 거절은 web_quvi 로 상태 코드와 함께 사건의 이름을 응답 본문의 {@code code} 로 보낸다. 화면은 문장이 아니라
 * 이 이름으로 가르므로, 모든 거절이 자기 이름과 정해진 상태로 나가야 한다.
 */
class ApprovalRefusalCarriesItsNameTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void everyRefusalLeavesWithItsOwnNameAndStatus() {
        for (ApprovalRefusal refusal : ApprovalRefusal.values()) {
            ResponseEntity<ErrorResponse<Void>> response =
                    handler.handleApprovalRefusal(new ApprovalRefusalException(refusal));

            assertThat(response.getStatusCode()).as(refusal.name()).isEqualTo(refusal.getHttpStatus());
            assertThat(response.getBody().getCode()).isEqualTo(refusal.name());
            assertThat(response.getBody().getMessage()).isEqualTo(refusal.getMessage());
            assertThat(response.getBody().isSuccess()).isFalse();
        }
    }
}
