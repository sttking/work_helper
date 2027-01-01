package com.daquv.quvi.entity;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 컬럼 정의의 물리 축({@code column})·id·소속 version 은 setter 로 바꿀 수 없다. 갱신은 그 칸을 뺀
 * {@code update(...)} 계열을 지난다 — 클래스 전체에 setter 를 열면 그 보호를 건너뛰는 호출이 한 줄로 생긴다.
 */
class SemanticColumnHasNoWholesaleSettersTest {

    @Test
    void onlyTheFieldsServicesAssignHaveASetter() {
        List<String> setters = Arrays.stream(SemanticColumn.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()) && m.getName().startsWith("set"))
                .map(Method::getName).sorted().toList();

        assertThat(setters).containsExactly("setDescription", "setVisibility");
    }
}
