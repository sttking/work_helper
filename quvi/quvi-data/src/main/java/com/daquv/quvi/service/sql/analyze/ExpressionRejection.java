package com.daquv.quvi.service.sql.analyze;

/**
 * 이름 해소가 문장을 거부한 까닭 — {@code EXPRESSION('name')} 을 펴지 못했거나 테이블 이름이 하나로 정해지지 않았다. 실행하지
 * 않고 부른 쪽(agent·사람)에게 돌려준다.
 *
 * @param code    {@code ExecuteSql} 의 {@code rejected.error} 로 나가는 값
 * @param message 고칠 방법까지 담은 한 문장
 */
public record ExpressionRejection(String code, String message) {

    public static final String BAD_CALL = "expression_bad_call";
    public static final String UNKNOWN = "expression_unknown";
    /** 접은 이름이 대소문자만 다른 expression 둘 이상에 맞는다. */
    public static final String NAME_AMBIGUOUS = "expression_name_ambiguous";
    public static final String NOT_REFERENCEABLE = "expression_not_referenceable";
    public static final String MISPLACED = "expression_misplaced";
    public static final String TABLE_MISSING = "expression_table_missing";
    public static final String TABLE_AMBIGUOUS = "expression_table_ambiguous";
    public static final String CYCLE = "expression_cycle";
    public static final String TOO_DEEP = "expression_too_deep";
    public static final String EXPANSION_FAILED = "expression_expansion_failed";
    /** schema 없이 쓴 테이블 이름이 한 소스 안의 물리 테이블 둘 이상에 맞는다. */
    public static final String AMBIGUOUS_TABLE = "ambiguous_table";
}
