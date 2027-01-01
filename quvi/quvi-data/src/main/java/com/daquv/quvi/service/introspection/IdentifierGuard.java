package com.daquv.quvi.service.introspection;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

/**
 * introspection 에 들어오는 schema·tableName 검사. null 은 "지정 안 함" 이라 통과한다.
 */
final class IdentifierGuard {

    private IdentifierGuard() {
    }

    // 문자 종류는 묻지 않는다 — JDBC 는 바인드·DatabaseMetaData 인자로, PROXY 는 URL-encode 해서만 싣는다.
    // 영문 화이트리스트를 두면 한글·공백·$·# 가 든 실제 카탈로그 이름을 DB 에 묻기도 전에 거절한다.
    // 제어문자는 카탈로그 이름일 리 없고 에러 메시지·로그 줄에 그대로 실리므로 거른다.
    static void check(String identifier) {
        if (identifier == null) {
            return;
        }
        if (identifier.isEmpty() || identifier.chars().anyMatch(Character::isISOControl)) {
            throw invalid(identifier);
        }
    }

    static BusinessException invalid(String identifier) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "Invalid identifier: " + identifier.replaceAll("\\p{Cntrl}", "?"));
    }
}
