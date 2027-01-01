package com.daquv.quvi.service.eval.spill;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

/**
 * 채점 비교가 결과를 디스크에 두지 못했다 — 디스크 상한·입출력 실패.
 *
 * <p>함정: 비교 층마다 있는 {@code catch (RuntimeException)}("정규화 실패 — 원본으로 비교")가 이것을 삼키면 판정이
 * 조용히 바뀐다. 그 자리들은 이 예외를 먼저 다시 던진다.
 */
public class SpillException extends BusinessException {

    private final boolean limitReached;

    public SpillException(String detail) {
        super(ExceptionMessage.INTERNAL_ERROR, detail);
        this.limitReached = false;
    }

    public SpillException(String detail, Throwable cause) {
        super(ExceptionMessage.INTERNAL_ERROR, detail, cause);
        this.limitReached = false;
    }

    private SpillException(String detail, boolean limitReached) {
        super(ExceptionMessage.INTERNAL_ERROR, detail);
        this.limitReached = limitReached;
    }

    /** 상한에 걸렸다 — {@code detail} 은 원문 없이 제품이 쓴 문장이어야 한다. 채점 결과가 그 문장을 화면에 그대로 싣는다. */
    public static SpillException limitReached(String detail) {
        return new SpillException(detail, true);
    }

    public boolean isLimitReached() {
        return limitReached;
    }
}
