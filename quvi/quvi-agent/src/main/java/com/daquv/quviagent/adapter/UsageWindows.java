package com.daquv.quviagent.adapter;

import java.time.Instant;

/** 오케스트레이터가 알려 온 계정의 사용 창 둘. 이번에 알려 오지 않은 창은 null 이고, 지난 값을 지우라는 뜻이 아니다. */
public record UsageWindows(Window primary, Window secondary) {

    /** {@code usedPercent} 는 %, {@code minutes} 는 창의 길이. 리셋 시각과 길이는 모르면 null. */
    public record Window(int usedPercent, Instant resetsAt, Integer minutes) {
    }
}
