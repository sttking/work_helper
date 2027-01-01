package com.daquv.quvi.dto.inquirypurpose;

/** 고를 수 있는 목적 하나. {@code code} 는 Access Rule 이 읽는 값, {@code name} 은 사람이 보는 이름이다. */
public record InquiryPurposeOption(String code, String name, Reason reason) {

    /** 이 목적을 고를 때 이용 사유를. */
    public enum Reason {
        REQUIRED, OPTIONAL, NONE
    }

    public Reason reasonOrDefault() {
        return reason != null ? reason : Reason.OPTIONAL;
    }
}
