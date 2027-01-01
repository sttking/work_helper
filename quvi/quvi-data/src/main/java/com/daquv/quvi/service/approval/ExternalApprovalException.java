package com.daquv.quvi.service.approval;

import lombok.Getter;

/**
 * 바깥 승인 시스템에 닿지 못했다 — 메시지는 분류 이름뿐이다. 원인 예외를 잇지 않는다: 그 메시지에 주소가 들어 있어 log 에 찍히면 새 나간다.
 */
@Getter
public class ExternalApprovalException extends RuntimeException {

    private final String category;

    public ExternalApprovalException(String category) {
        super(category);
        this.category = category;
    }
}
