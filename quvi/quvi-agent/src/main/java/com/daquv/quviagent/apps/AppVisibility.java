package com.daquv.quviagent.apps;

import java.util.Locale;
import java.util.Optional;

/** 사람이 가진 앱을 누가 읽는가. 값의 집합은 앱이 쥔다(DB 는 글자만 둔다). */
enum AppVisibility {
    PERSONAL, USERS, GROUPS, ALL;

    static Optional<AppVisibility> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(text.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
