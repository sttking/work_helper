package com.daquv.quviagent.relay;

import com.daquv.quviagent.words.Words;

/** 쓰기가 만들어 한 번 보일 값을 누르기 전에 알리는 글 — 무엇이고, 누구에게 어떻게 전하고, 놓치면 어떻게 하는가. */
public final class IssuedWords {

    public static final String CALL_KEY = "call key";

    private IssuedWords() {
    }

    /** @param name 카드가 내는 값의 이름({@link ConfirmCard#issues}) */
    public static String before(String name) {
        return switch (name) {
            case "password" -> Words.say("card.issues.password");
            case "code" -> Words.say("card.issues.signupCode");
            case "token" -> Words.say("card.issues.scimToken");
            case CALL_KEY -> Words.say("card.issues.callKey");
            default -> Words.say("card.issues.other", "name", name);
        };
    }
}
