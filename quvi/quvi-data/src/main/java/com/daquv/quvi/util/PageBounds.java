package com.daquv.quvi.util;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * 부르는 쪽이 정한 쪽 번호로 목록을 자르는 자리는 모두 여기를 지난다 — 건너뛸 행 수(쪽 × 크기)를 JPA 와 {@code List} 가 int 로
 * 받아, 넘는 값은 500 이 되거나 한 바퀴 돌아 엉뚱한 쪽을 가리킨다. 넘지 않으면 끝을 지난 쪽도 거절하지 않는다(빈 쪽이다).
 */
public final class PageBounds {

    private PageBounds() {}

    /** @throws BusinessException 건너뛸 행 수가 int 를 넘을 때 (400) */
    public static PageRequest of(int page, int size) {
        return of(page, size, Sort.unsorted());
    }

    /** @throws BusinessException 건너뛸 행 수가 int 를 넘을 때 (400) */
    public static PageRequest of(int page, int size, Sort sort) {
        PageRequest paging = PageRequest.of(page, size, sort);
        requireFits(page, size);
        return paging;
    }

    /** @throws BusinessException 건너뛸 행 수가 int 를 넘을 때 (400) */
    public static int offset(int page, int size) {
        requireFits(page, size);
        return page * size;
    }

    public static boolean fits(int page, int size) {
        return (long) page * size <= Integer.MAX_VALUE;
    }

    private static void requireFits(int page, int size) {
        if (!fits(page, size)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 뒤 쪽은 읽을 수 없습니다. 더 앞 쪽을 요청해 주세요.");
        }
    }
}
