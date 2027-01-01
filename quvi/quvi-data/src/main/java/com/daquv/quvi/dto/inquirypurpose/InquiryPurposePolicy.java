package com.daquv.quvi.dto.inquirypurpose;

import java.util.List;

/**
 * 한 Universe 의 조회 목적 설정.
 *
 * <p>{@code attributeName} 은 고른 목적의 코드가 실리는 Request Attribute 이름이고, 사유는 그 이름에 {@code Reason} 을 붙인
 * 이름에 실린다. 제품은 이름을 예약하지 않으므로 운영자가 고르고, 비우면 {@link #DEFAULT_ATTRIBUTE} 다.
 *
 * <p>{@code allowChange} 는 시점이 {@link InquiryPurposeTiming#AT_LOGIN} 일 때만 뜻이 있다. {@code countOutputs} 는 결과 파일
 * 내려받기·내보내기도 조회로 세는가이고, 비워 보내면 세지 않는다.
 */
public record InquiryPurposePolicy(boolean enabled, boolean allowChange, String attributeName,
                                   List<InquiryPurposeOption> options, InquiryPurposeTiming timing,
                                   boolean countOutputs) {

    public InquiryPurposePolicy {
        timing = timing == null ? InquiryPurposeTiming.AT_LOGIN : timing;
    }

    /** 시점·산출물을 말하지 않은 설정 — 로그인 때 한 번, 산출물은 세지 않는다. */
    public InquiryPurposePolicy(boolean enabled, boolean allowChange, String attributeName,
                                List<InquiryPurposeOption> options) {
        this(enabled, allowChange, attributeName, options, InquiryPurposeTiming.AT_LOGIN, false);
    }

    public static final String DEFAULT_ATTRIBUTE = "inquiryPurpose";

    public static final String REASON_SUFFIX = "Reason";

    public static InquiryPurposePolicy off() {
        return new InquiryPurposePolicy(false, true, DEFAULT_ATTRIBUTE, List.of(), InquiryPurposeTiming.AT_LOGIN, false);
    }

    public String reasonAttributeName() {
        return attributeName + REASON_SUFFIX;
    }

    public InquiryPurposeOption option(String code) {
        if (code == null) {
            return null;
        }
        return options.stream().filter(o -> o.code().equals(code)).findFirst().orElse(null);
    }
}
