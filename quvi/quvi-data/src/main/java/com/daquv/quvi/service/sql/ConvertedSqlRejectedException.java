package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.List;
import java.util.Map;

/**
 * 이름 해소로 바뀐 문장이 판정이나 DB 에서 거절됐다 — 문장을 고쳐 다시 쓰는 쪽이 바뀐 본문을 고칠 재료로
 * 읽는다. 본문은 셰이핑 전이다: 셰이핑된 본문은 Access Rule 의 조건을 드러낸다. 그래서 {@link #accessApplied()} 면
 * 이 본문은 실제로 돈 문장이 아니다.
 */
public class ConvertedSqlRejectedException extends BusinessException {

    private final String convertedSql;
    private final boolean accessApplied;
    private final transient List<Map<String, Object>> accessRules;

    public ConvertedSqlRejectedException(ExceptionMessage exceptionMessage, String detail, Throwable cause,
                                         String convertedSql) {
        this(exceptionMessage, detail, cause, convertedSql, false, null);
    }

    /** @param accessRules 성공한 결과가 싣는 것과 같은 이름표({@code AccessDisclosure#of}) — 걸린 규칙이 없으면 null */
    public ConvertedSqlRejectedException(ExceptionMessage exceptionMessage, String detail, Throwable cause,
                                         String convertedSql, boolean accessApplied,
                                         List<Map<String, Object>> accessRules) {
        super(exceptionMessage, detail, cause);
        this.convertedSql = convertedSql;
        this.accessApplied = accessApplied;
        this.accessRules = accessRules;
    }

    public String convertedSql() {
        return convertedSql;
    }

    public boolean accessApplied() {
        return accessApplied;
    }

    public List<Map<String, Object>> accessRules() {
        return accessRules;
    }
}
