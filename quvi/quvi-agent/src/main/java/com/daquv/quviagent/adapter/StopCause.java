package com.daquv.quviagent.adapter;

/** 턴이 왜 끊겼는가 — 끊긴 호출의 결과에 실린다. 싣지 않으면 모델은 다음에 온 말을 보고 까닭을 지어낸다. */
public enum StopCause {

    PERSON("The person stopped it."),
    /** 도는 턴에 보탠 말을 사람이 지금 받게 했다. */
    WORDS_SENT_NOW("The person had the words they sent meanwhile taken at once, and that ended it."),
    UNKNOWN("What ended it is not known here: say so if asked, and name no reason.");

    private final String said;

    StopCause(String said) {
        this.said = said;
    }

    /** 모델에게 전하는 글. */
    public String said() {
        return said;
    }

    /** 끊긴 호출의 결과 글. */
    public String interrupted() {
        return "The turn was interrupted. " + said;
    }
}
