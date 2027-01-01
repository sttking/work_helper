package com.daquv.quvi.exception;

import lombok.Getter;

/**
 * 권한 셰이핑의 거부 — 열람 컬럼 제한·table 거부({@code access_column_denied})와 규칙 적용 불가({@code access_rejected})를
 * {@link #getCode()} 로 가른다. 셋을 같은 권한 오류로 접으면 읽는 쪽이 원인 layer 를 짚지 못한다. 실행 전 거절로 읽힌다 —
 * 보고서 갱신은 그 사유를 일시적 실패가 아니라 고칠 사유로 보인다. 목록을 quvi-data 가 모르는 배포에서는 열람 컬럼 위반이 DB 의
 * "그런 컬럼 없음" 으로만 오므로 그 실행 실패도 이것으로 바꿔 던진다(cause 가 DB 오류다) — 다시 해도 같은 결과인 것은 같다.
 */
@Getter
public class AccessRefusalException extends RefusedBeforeExecutionException {

    private final String code;

    public AccessRefusalException(String code, String detail) {
        super(ExceptionMessage.NOT_AUTHORIZED, detail);
        this.code = code;
    }

    public AccessRefusalException(String code, String detail, Throwable cause) {
        super(ExceptionMessage.NOT_AUTHORIZED, detail, cause);
        this.code = code;
    }
}
