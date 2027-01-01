package com.daquv.quvi.service.eval;

/**
 * 결과 비교가 gold 가 실행된 소스의 방언을 모르거나 이식되지 않아 판정 없이 끝난 사건. message 는 제품이 쓴 문장이라 케이스
 * 결과에 그대로 오른다.
 */
final class ComparisonDialectException extends IllegalArgumentException {

    ComparisonDialectException(String message) {
        super(message);
    }
}
