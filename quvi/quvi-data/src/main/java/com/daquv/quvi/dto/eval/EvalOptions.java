package com.daquv.quvi.dto.eval;

import lombok.Builder;
import lombok.Getter;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Getter
@Builder(toBuilder = true)
public class EvalOptions {
    public static final boolean DEFAULT_CODE_LABEL_EQUIVALENT = false;
    public static final double PLAIN_TOLERANCE = 0;
    public static final double COMPUTED_TOLERANCE = 0.01;
    /** 개별 설정도 전역 설정도 없을 때의 값 — 기본값은 이 클래스의 builder 가 한 곳에서 정한다. */
    public static final EvalOptions DEFAULTS = EvalOptions.builder().build();

    @Builder.Default
    private final List<Integer> conditionCols = Collections.emptyList();
    @Builder.Default
    private final boolean ignoreRowOrder = true;
    @Builder.Default
    private final boolean ignoreColumnOrder = true;
    @Builder.Default
    private final boolean allowExtraColumn = true;
    /** null 이면 제품 기본이다 — gold 가 그 열을 저장된 컬럼 그대로 읽으면 0, 아니면 {@link #COMPUTED_TOLERANCE}. */
    private final Double tolerance;
    /** gold 범위로 잘라 맞는 pred 의 판정 — true 면 Pass, false 면 이 축을 판정하지 않는다. null 이면 Range 로 남는다. */
    private final Boolean allowWiderRange;
    /** 코드값과 그 Code Mapping 이름을 같은 값으로 본다 — null 이면 제품 기본({@link #DEFAULT_CODE_LABEL_EQUIVALENT})이다. */
    private final Boolean codeLabelEquivalent;
    /** 옵션이 아니라 입력이다 — 등록된 코드 컬럼별 코드값 → 이름 사전. {@code codeLabelEquivalent} 가 참일 때만 읽는다. */
    @Builder.Default
    private final List<Map<String, String>> codeDictionaries = Collections.emptyList();
    /** 옵션이 아니라 입력이다 — gold 가 저장된 컬럼 그대로 읽는 열의 이름(소문자). {@code tolerance} 가 null 일 때만 읽는다. */
    @Builder.Default
    private final List<String> plainColumns = Collections.emptyList();
}
