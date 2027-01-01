package com.daquv.quvi.util;

import org.hibernate.exception.ConstraintViolationException;

import java.util.Locale;

/** 저장이 어느 UNIQUE 제약에 걸렸는지 읽는다. */
public final class UniqueViolation {

    private UniqueViolation() {}

    /**
     * UNIQUE 위반이면 제약 이름, 아니면 null. 제약 이름 추출은 dialect 구현이라 벤더에 따라 비어
     * 올 수 있고, 비면 판별 실패로 다룬다(제약 이름은 {@code uq_} 접두 규약을 따른다).
     */
    public static String constraintOf(Throwable e) {
        for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve) {
                String name = cve.getConstraintName();
                return name != null && name.toLowerCase(Locale.ROOT).contains("uq_") ? name : null;
            }
        }
        return null;
    }

    /** {@code constraint} 는 소문자 이름. 벤더가 스키마를 앞에 붙이거나 대문자로 돌려줘도 같은 제약으로 읽는다. */
    public static boolean isOn(Throwable e, String constraint) {
        String violated = constraintOf(e);
        return violated != null && violated.toLowerCase(Locale.ROOT).contains(constraint);
    }
}
