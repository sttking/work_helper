package com.daquv.quviagent.account;

import java.util.Locale;
import java.util.Optional;

/**
 * 화면 점검 문이 한 계정으로 들어올 수 있는 정도 — 계정 행의 {@code ui_probe_allowed} 코드의 이쪽 모양이다.
 *
 * <p>계약: 모르는 코드나 빈 값은 {@link #OFF} 로 닫는다 — 열어 주는 쪽으로 읽지 않는다.
 */
public enum UiProbeMode {

    OFF(0),
    READ_ONLY(1),
    FULL(2);

    private final int code;

    UiProbeMode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static UiProbeMode ofCode(Integer code) {
        if (code != null) {
            for (UiProbeMode mode : values()) {
                if (mode.code == code) {
                    return mode;
                }
            }
        }
        return OFF;
    }

    /** 이름({@code OFF}·{@code READ_ONLY}·{@code FULL})으로 읽는다 — 대소문자를 가리지 않고, 모르는 이름은 비어 있다. */
    public static Optional<UiProbeMode> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String wanted = name.strip().toUpperCase(Locale.ROOT);
        for (UiProbeMode mode : values()) {
            if (mode.name().equals(wanted)) {
                return Optional.of(mode);
            }
        }
        return Optional.empty();
    }
}
