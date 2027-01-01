package com.daquv.quviagent.areas;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import com.daquv.quviagent.relay.CardValue;

/** epoch 밀리초로 저장된 때를 확인 카드의 값으로 — 사람의 시간대를 모르므로 서버의 시간대와 그 차이를 함께 적는다. */
public final class CardTimes {

    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'xxx", Locale.ROOT);

    private CardTimes() {
    }

    /** @param millis 없으면 null */
    public static CardValue of(Long millis) {
        return millis == null ? CardValue.none() : CardValue.coded(millis, text(millis));
    }

    public static String text(long millis) {
        return SHOWN.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }
}
