package com.daquv.quvi.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 승인 틀이 거절하는 사건 — 화면이 문장이 아니라 이 이름({@link #name()})으로 가른다. 응답 본문의 {@code code} 가 이것이다. */
@Getter
@RequiredArgsConstructor
public enum ApprovalRefusal {

    NO_APPROVAL_RULE(HttpStatus.CONFLICT, "이 Universe 에는 이 동작의 Approval Rule 이 없어 신청할 수 없습니다."),
    NOT_ASKER(HttpStatus.FORBIDDEN, "이 결과를 질문한 사람만 신청할 수 있습니다."),
    NO_SUCH_RESULT(HttpStatus.NOT_FOUND, "신청할 결과를 찾을 수 없습니다."),
    NOTHING_MASKED(HttpStatus.CONFLICT, "이 결과에는 Masking 으로 가려진 열이 없습니다."),
    ALREADY_REQUESTED(HttpStatus.CONFLICT, "이 결과에는 진행 중인 신청이나 유효한 Permit 이 이미 있습니다."),
    DAYS_OUT_OF_RANGE(HttpStatus.BAD_REQUEST, "기간은 1일 이상 90일 이하여야 합니다."),
    REASON_REQUIRED(HttpStatus.BAD_REQUEST, "신청 사유를 적어야 합니다."),
    CUSTOM_ROLE_IN_USE(HttpStatus.CONFLICT, "Approval Rule 이 승인할 사람으로 가리키는 Custom Role 은 지울 수 없습니다."),
    EXTERNAL_UNAVAILABLE(HttpStatus.CONFLICT, "이 배포는 바깥 승인 방식을 쓰도록 설정되지 않았습니다."),
    SELF_DECISION(HttpStatus.FORBIDDEN, "자기 신청은 직접 결정할 수 없습니다."),
    NOT_DECIDER(HttpStatus.FORBIDDEN, "이 신청을 결정할 수 있는 사람이 아닙니다."),
    NOT_PENDING(HttpStatus.CONFLICT, "결정을 기다리는 신청이 아닙니다."),
    NOT_APPROVED(HttpStatus.CONFLICT, "승인되어 아직 유효한 신청이 아닙니다."),
    NO_SUCH_REQUEST(HttpStatus.NOT_FOUND, "신청을 찾을 수 없습니다."),
    INVALID_DECISION(HttpStatus.BAD_REQUEST, "받아들일 수 없는 결정입니다."),
    BAD_SIGNATURE(HttpStatus.UNAUTHORIZED, "서명이나 시각이 맞지 않아 바깥 결정을 받지 않았습니다."),
    REPLAY(HttpStatus.CONFLICT, "이미 받은 바깥 결정이라 다시 받지 않았습니다.");

    private final HttpStatus httpStatus;
    private final String message;
}
