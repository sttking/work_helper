package com.daquv.quvi.dto.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Getter;
import org.springframework.data.domain.Page;

import java.util.List;

@Getter
@Builder
public class PageResponseDto<T> {
    private final List<T> content;
    private final int page;
    private final int size;
    private final long totalElements;
    private final int totalPages;
    private final boolean first;
    private final boolean last;
    /** 실제로 건 정렬 {@code 열,방향} — 정렬을 고르는 목록만 싣는다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final String sort;

    public static <T> PageResponseDto<T> from(Page<T> page) {
        return from(page, null);
    }

    public static <T> PageResponseDto<T> from(Page<T> page, String sort) {
        return PageResponseDto.<T>builder()
                .content(page.getContent())
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .first(page.isFirst())
                .last(page.isLast())
                .sort(sort)
                .build();
    }
}
