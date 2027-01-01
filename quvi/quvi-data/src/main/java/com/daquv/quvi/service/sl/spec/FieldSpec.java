package com.daquv.quvi.service.sl.spec;

import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * SL version 관리 대상 엔티티의 단일 필드 접근자.
 * diff 계산(getter)과 merge 반영(setter)을 같은 선언에서 파생시켜
 * 한 쪽에 필드를 추가하고 다른 쪽에서 누락하는 drift를 구조적으로 차단한다.
 *
 * setter가 null이면 diff-only(스냅샷 투영 등).
 */
public record FieldSpec<T>(String name,
                           Function<T, String> getter,
                           BiConsumer<T, String> setter) {

    public static <T> FieldSpec<T> readOnly(String name, Function<T, String> getter) {
        return new FieldSpec<>(name, getter, null);
    }

    public boolean supportsWrite() {
        return setter != null;
    }
}
