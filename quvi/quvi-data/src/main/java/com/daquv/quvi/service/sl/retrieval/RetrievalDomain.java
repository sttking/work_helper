package com.daquv.quvi.service.sl.retrieval;

import java.util.Locale;

/**
 * Retrieval 매개변수 저장의 domain 식별자.
 * DB 의 {@code quvi_retrieval_config.domain} 컬럼에는 {@link #value()} 의 lowercase 문자열로 저장.
 */
public enum RetrievalDomain {
    EXPRESSION,
    TABLE;

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static RetrievalDomain fromValue(String v) {
        if (v == null) {
            throw new IllegalArgumentException("domain value is null");
        }
        return valueOf(v.toUpperCase(Locale.ROOT));
    }
}
