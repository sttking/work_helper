package com.daquv.quvi.entity;

import java.util.Optional;

/**
 * 자동 UI 점검이 이 계정으로 들어올 수 있는 정도. 저장 값은 {@code quvi_user.ui_probe_allowed} 의 코드다.
 *
 * <p>계약: 저장 값의 허용 집합은 이 enum 이 진다(DB 제약 없음). 읽을 때 모르는 코드는 {@link #OFF} 로 닫는다 — 열어 주는 쪽으로
 * 읽지 않는다.
 */
public enum UiProbeMode {

    /** 문이 이 계정으로 세우지 않는다. 기본이다. */
    OFF(0),
    /** 세우되 쓰기를 못 한다 — 관리자 역할이 붙은 계정도 된다. */
    READ_ONLY(1),
    /** 그 계정의 역할 그대로 세운다. 관리자 역할이 붙은 계정에는 줄 수 없다. */
    FULL(2);

    private final int code;

    UiProbeMode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** 요청이 말한 값 — 모르는 값은 비어 있다(거절할 것). */
    public static Optional<UiProbeMode> parse(Integer code) {
        if (code != null) {
            for (UiProbeMode mode : values()) {
                if (mode.code == code) {
                    return Optional.of(mode);
                }
            }
        }
        return Optional.empty();
    }

    /** 저장된 값 — 비었거나 모르는 값은 {@link #OFF}. */
    public static UiProbeMode stored(Integer code) {
        return parse(code).orElse(OFF);
    }
}
