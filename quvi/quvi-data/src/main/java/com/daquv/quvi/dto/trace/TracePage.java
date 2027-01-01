package com.daquv.quvi.dto.trace;

import java.util.List;

/**
 * 페이지 한 장. Spring 의 {@code Page} 를 그대로 직렬화하지 않는 이유는 그 JSON 모양이
 * version 에 따라 흔들려서다 — 소비자가 붙는 값만 명시한다.
 */
public record TracePage<T>(List<T> content, int page, int size, long totalElements, String sort) {

    public static <T> TracePage<T> of(List<T> content, int page, int size, long totalElements) {
        return new TracePage<>(content, page, size, totalElements, null);
    }

    /** @param sort 실제로 건 정렬 {@code 열,방향} — 요청이 모르는 값이었으면 기본 정렬이 실린다 */
    public static <T> TracePage<T> of(List<T> content, int page, int size, long totalElements, String sort) {
        return new TracePage<>(content, page, size, totalElements, sort);
    }
}
