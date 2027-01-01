package com.daquv.quvi.service.tool;

import com.daquv.quvi.i18n.PersonSentence;
import com.daquv.quvi.i18n.UiLanguage;

/**
 * 사용자가 실행을 끊었을 때 남기는 문구 — <b>누가 읽느냐로 갈린다.</b> 같은 사건이지만 나가는
 * 화면이 둘이라 말이 둘이다.
 *
 * <p>끊긴 실행의 {@code errorAnswer} 는 그대로 화면까지 간다: 질의·리포트 경로의 것은 고객 채팅
 * 화면의 답 자리에 서고, 운영자 agent 와 테스트 실행의 것은 운영자 콘솔·운영 화면에 찍힌다.
 * 고객 화면은 그 turn 의 언어를 쓰고 운영자 화면은 영어 하나다.
 *
 * <p>⛔ 문구로 취소를 판정하지 말 것 — 판정은 취소 토큰과 {@code errorAnswer} 의 유무로 한다.
 * 문구에 기대면 이 값을 고치는 순간 취소가 실패로 기록된다.
 */
public final class CancelMessages {

    /** 고객이 읽는다 — 질의(nl2sql)·리포트 저작. language 는 그 turn 의 언어, null 이면 한국어. */
    public static String customer(UiLanguage language) {
        return PersonSentence.STOPPED_BY_USER.in(language);
    }

    /** 운영자가 읽는다 — 콘솔 agent·테스트 실행. */
    public static final String OPERATOR = "Interrupted by user.";

    private CancelMessages() {
    }
}
