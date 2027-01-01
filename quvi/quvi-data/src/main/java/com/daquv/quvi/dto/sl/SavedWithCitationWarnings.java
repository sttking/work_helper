package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.util.List;

/**
 * 화면 저장의 응답 — 저장한 것의 칸은 그대로 펴지고 {@code descriptionWarnings} 만 더해진다(없으면 빠진다). 저장한 것이 없는
 * 쓰기(본문 고치기)는 {@code saved} 가 null 이다.
 */
public record SavedWithCitationWarnings<T>(
        @JsonUnwrapped T saved,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<DescriptionCitationWarning> descriptionWarnings) {
}
