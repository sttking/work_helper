package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.Utf8Text;

/**
 * {@code quvi_layer_version} 의 사용자 입력 컬럼 폭. 넘겨서 저장하면 DB 가 거절해 Branch 생성·수정이나
 * PR open 이 통째로 500 으로 떨어지므로 진입 시점에 막는다.
 *
 * <p>단위가 문자가 아니라 <b>바이트</b>인 이유는 {@link Utf8Text} 참조 (PG 는 문자, Oracle 은 바이트).
 *
 * <p>자르지 않고 거부한다 — 사용자가 직접 쓴 텍스트를 조용히 잘라 저장하면 무엇이 사라졌는지 알 방법이
 * 없다. 반대로 merge 커밋 메시지는 자른다 (거기서 거부하면 라벨 때문에 반영 자체가 막힌다).
 */
public final class LayerVersionTextLimits {

    public static final int BRANCH_NAME_MAX_BYTES = 200;
    public static final int MESSAGE_MAX_BYTES = 1000;
    public static final int PR_TITLE_MAX_BYTES = 500;
    public static final int PR_DESCRIPTION_MAX_BYTES = 2000;

    private LayerVersionTextLimits() {}

    /** @param what 조사 '이' 가 붙는 명사 — "Branch 이름", "변경 내용", "PR 제목", "PR 설명" */
    public static void requireWithinBytes(String value, int maxBytes, String what) {
        if (value != null && Utf8Text.prefixEndWithinBytes(value, maxBytes) < value.length()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    what + "이 너무 깁니다 — UTF-8 " + maxBytes + "바이트 이하로 입력해주세요 (한글 약 "
                            + (maxBytes / 3) + "자).");
        }
    }
}
