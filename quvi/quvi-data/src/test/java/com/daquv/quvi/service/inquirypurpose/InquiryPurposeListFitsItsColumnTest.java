package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption.Reason;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Universe 설정 행의 한 칸에 두는 조회 목적 목록은 그 칸의 크기(UTF-8 byte) 안에서만 저장된다. 글자 수로는
 * 들어가도 byte 로 넘치는 목록은 저장 전에 "너무 깁니다" 로 거절되고, 설정은 그대로다 — H2 는 글자 수로 재므로 이 검사가 없으면 여기서는
 * 저장되고 byte 로 재는 DBMS 에서만 DB 오류로 깨진다.
 *
 * Rule: DL-I20
 */
class InquiryPurposeListFitsItsColumnTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 987_660_101L;

    @Autowired private InquiryPurposeService service;

    @Test
    void aListOverTheColumnInBytesIsRefusedBeforeTheWrite() {
        // 한글 40자 이름 30개 — 직렬화하면 4000자 아래지만 4000 byte 를 넘는다.
        List<InquiryPurposeOption> options = new ArrayList<>();
        for (int i = 0; i < InquiryPurposeService.MAX_OPTIONS; i++) {
            options.add(new InquiryPurposeOption("P" + i, "가".repeat(40), Reason.OPTIONAL));
        }

        assertThatThrownBy(() -> service.writePolicy(UNIVERSE, new InquiryPurposePolicy(true, true, null, options)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("너무 깁니다");
                });
        assertThat(service.policyOf(UNIVERSE).enabled()).isFalse();
        assertThat(service.policyOf(UNIVERSE).options()).isEmpty();
    }
}
