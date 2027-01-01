package com.daquv.quviagent.storedvalue;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * enum 이 아니라 글자열로 저장되는 코드 칸 — 배포하는 동안에는 더 새 버전이 적은 값도 읽힌다(DL-I23). 종류·상태·범위 칸은 모두 이것을 붙이고,
 * 값이 늘면 그 값을 모르는 옛 버전이 어떻게 되는지 {@code // schema-overlap: <근거>} 로 적는다({@code script/check_schema_overlap.py}).
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface StoredCodes {

    /** 이 버전이 적는 값, 글자 그대로. 비어 있으면 값의 집합을 quring-agent 가 정하지 않는 칸이다. */
    String[] value();

    /** 모르는 값을 이 버전이 어떻게 읽는가. */
    String unread();
}
