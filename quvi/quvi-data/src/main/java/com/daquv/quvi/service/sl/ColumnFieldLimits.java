package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.Utf8Text;

/**
 * Semantic Column 의 label(VARCHAR 500)·Encryption Key Name·Decryption Key Name(VARCHAR 200) 폭. 단위는 문자가 아니라
 * <b>바이트</b>다 ({@link Utf8Text} 참조) — 넘겨 저장하면 DB 오류가 그대로 500 이 된다. 이름은 {@link SemanticNameRules}.
 */
public final class ColumnFieldLimits {

    public static final int LABEL_MAX_BYTES = 500;
    public static final int KEY_NAME_MAX_BYTES = 200;

    private ColumnFieldLimits() {}

    public static boolean exceeds(String value, int maxBytes) {
        return Utf8Text.exceedsBytes(value, maxBytes);
    }

    /** @param what 칸 이름 — "label", "Encryption Key Name" */
    public static void require(String value, int maxBytes, String what) {
        if (exceeds(value, maxBytes)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    what + " 의 길이가 UTF-8 " + maxBytes + "바이트를 넘습니다 (한글 약 " + (maxBytes / 3) + "자).");
        }
    }
}
