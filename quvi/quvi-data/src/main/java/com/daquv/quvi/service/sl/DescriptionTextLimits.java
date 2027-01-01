package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.Utf8Text;

/**
 * {@code @Column(length = 4000)} 인 Semantic Table 설명과 Code Mapping 설명·수집 쿼리의 폭. 단위는 문자가 아니라
 * <b>바이트</b>다 ({@link Utf8Text} 참조) — 넘겨 저장하면 DB 오류가 그대로 500 이 된다.
 *
 * <p>자르지 않고 거부한다 — 사용자가 쓴 글을 조용히 잘라 저장하면 무엇이 사라졌는지 알 방법이 없다. 불러오기는
 * {@link #exceeds} 로 보고 그 항목만 건너뛰며 알린다. (DB 에서 가져오는 테이블 comment 는 사람이 쓴 글이 아니라
 * 그쪽이 자른다.)
 */
public final class DescriptionTextLimits {

    public static final int MAX_BYTES = 4000;

    private DescriptionTextLimits() {}

    public static boolean exceeds(String value) {
        return value != null && Utf8Text.prefixEndWithinBytes(value, MAX_BYTES) < value.length();
    }

    /** @param what 칸 이름 — "Semantic Table 설명", "수집 쿼리" */
    public static void require(String value, String what) {
        if (exceeds(value)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    what + " 의 길이가 UTF-8 " + MAX_BYTES + "바이트를 넘습니다 (한글 약 " + (MAX_BYTES / 3) + "자).");
        }
    }
}
