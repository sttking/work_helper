package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.i18n.Said;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 확인 카드의 글 — 사람은 제 언어로, agent 는 영어로 같은 말을 읽는다.
 *
 * @param lead     누르면 무엇을 하는지 한 문장. 카드의 첫 줄이다
 * @param effect   누른 뒤 무엇이 따라오는지. 없으면 null
 * @param warning  누르기 전에 읽어야 하는 것 — 접히지 않는다. 없으면 null
 * @param forAgent agent 만 읽는 영어 — 다음에 무엇을 읽고 부를지. 사람의 카드에는 서지 않는다. 사람이 알아야 할 것을 여기 두지 않는다. 없으면 null
 */
public record CardSpeech(Said lead, Said effect, Said warning, String forAgent) {

    public CardSpeech {
        Objects.requireNonNull(lead, "a card says first what it does");
    }

    public static CardSpeech of(Said lead) {
        return new CardSpeech(lead, null, null, null);
    }

    public static CardSpeech of(Said lead, Said effect) {
        return new CardSpeech(lead, effect, null, null);
    }

    public CardSpeech warning(Said newWarning) {
        return new CardSpeech(lead, effect, newWarning, forAgent);
    }

    public CardSpeech forAgent(String english) {
        return new CardSpeech(lead, effect, warning, english);
    }

    /** agent 에게 하는 말 — 없으면 null. */
    String english() {
        String all = Stream.of(effect == null ? null : effect.english(), forAgent,
                        warning == null ? null : "The card warns the person: " + warning.english())
                .filter(s -> s != null && !s.isBlank()).reduce((a, b) -> a + " " + b).orElse(null);
        return all;
    }

    List<String> says() {
        return effect == null ? List.of() : List.of(effect.here());
    }
}
