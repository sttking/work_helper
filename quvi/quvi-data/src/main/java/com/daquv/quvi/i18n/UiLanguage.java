package com.daquv.quvi.i18n;

import java.util.Optional;

/** 화면 언어. web_quvi 의 {@code UiLanguage} 와 같은 집합이다 — 화면에 그 언어 파일이 있어야 고를 수 있다. */
public enum UiLanguage {
    EN("en"),
    KO("ko");

    private final String code;

    UiLanguage(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static Optional<UiLanguage> of(String code) {
        if (code == null) {
            return Optional.empty();
        }
        for (UiLanguage language : values()) {
            if (language.code.equalsIgnoreCase(code.strip())) {
                return Optional.of(language);
            }
        }
        return Optional.empty();
    }
}
