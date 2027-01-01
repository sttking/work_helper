package com.daquv.quviagent.relay;

import com.daquv.quviagent.words.Words;

/** PC 파일을 읽은 대화가 묻지 않고 열어도 되는 웹 주소(PCF-I14). */
@FunctionalInterface
public interface OpenableAddresses {

    OpenableAddresses NONE = (sessionId, url) -> false;

    /** 앱이 사람의 이름으로 대화에 넣는 알림의 첫머리 — 이렇게 시작하는 말은 사람이 쓴 것이 아니다. */
    static String appNotice() {
        return Words.say("app.notice");
    }

    static boolean isAppNotice(String text) {
        return Words.every("app.notice").stream().anyMatch(text::startsWith);
    }

    /** 사람이 이 대화에 썼거나 검색이 돌려준 주소이거나, 사람이 이 대화에서 이미 승인한 사이트의 주소다. */
    boolean opens(String sessionId, String url);
}
