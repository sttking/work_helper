package com.daquv.quvi.util;

import java.util.regex.Pattern;

/**
 * catalog(database/project) 한정자로 쓸 수 있는 식별자인지 검사하는 유틸.
 *
 * <p>catalog 값은 실행 SQL의 FROM절 3-part 앞자리(BigQuery project / Snowflake·Databricks catalog)에
 * 그대로 방출된다. PROXY transport DbSource 의 {@code databaseName}은 실행에서 소비되지 않는 자유 입력
 * 필드라(gateway로 host+port만 전달) "Custom API" 같은 표시용 label이 들어있을 수 있는데, 그런 값을
 * catalog로 주입하면 {@code `Custom API`.dataset.table} 처럼 깨진 3-part를 만든다.
 * 공백·특수문자를 거부해 이 label 함정을 차단한다.</p>
 */
public final class CatalogIdentifiers {

    /** 보수적 catalog 식별자: 영숫자와 {@code _ . $ -}만 허용(공백·인용부호·세미콜론 등 거부). */
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9_.$-]+$");

    private CatalogIdentifiers() {
    }

    /**
     * catalog 한정자로 사용 가능한 값이면 true. null/blank는 false(= catalog 미한정, 2-part).
     */
    public static boolean isValid(String value) {
        return value != null && !value.isBlank() && VALID.matcher(value).matches();
    }
}
