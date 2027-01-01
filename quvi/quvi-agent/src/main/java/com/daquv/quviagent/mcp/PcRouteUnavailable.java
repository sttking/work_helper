package com.daquv.quviagent.mcp;

import com.daquv.quviagent.words.Words;

/** PC 를 거쳐야 닿는 서버에 지금은 갈 수 없다 — 글은 사람에게 그대로 보인다. */
public class PcRouteUnavailable extends McpClientException {

    public enum Reason {
        SWITCH_OFF("pcRoute.switchOff",
                "this conversation's 「PC 경유 네트워크」 (network through the PC) is off; the person who made the conversation "
                        + "asks their own agent (the conversation called 에이전트, Agent in English) "
                        + "to turn it on for this session"),
        NOT_LINKED("pcRoute.notLinked",
                "the desktop app of the person who made this conversation is not linked; they start it and sign in"),
        NOT_OPENED("pcRoute.notOpened", "the person's PC did not open the connection"),
        OTHERS_TOKEN("pcRoute.othersToken",
                "its address is plain http, so the token of a person who did not make this conversation is not sent through that PC"),
        LOCAL_ADDRESS("pcRoute.localAddress", "loopback and link-local addresses are not opened through the PC"),
        ENDED("pcRoute.ended", "this conversation can no longer run");

        private final String told;
        private final String forModel;

        Reason(String told, String forModel) {
            this.told = told;
            this.forModel = forModel;
        }
    }

    private final Reason reason;

    public PcRouteUnavailable(Reason reason) {
        super(Words.say(reason.told));
        this.reason = reason;
    }

    /** @param words 앱이 연결을 열지 않은 까닭 — 앱이 사람에게 하는 말 그대로 */
    public PcRouteUnavailable(String words) {
        super(Words.say(Reason.NOT_OPENED.told) + (words == null || words.isBlank() ? "" : " " + words));
        this.reason = Reason.NOT_OPENED;
    }

    public Reason reason() {
        return reason;
    }

    /** 모델에게 가는 글이라 영문이다. */
    public String forModel() {
        return reason == Reason.NOT_OPENED ? reason.forModel + " (" + getMessage() + ")" : reason.forModel;
    }
}
