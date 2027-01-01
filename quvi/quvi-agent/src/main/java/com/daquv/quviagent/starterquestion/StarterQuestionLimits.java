package com.daquv.quviagent.starterquestion;

import java.util.ArrayList;
import java.util.List;

/** 한 곳이 내는 Starter Question 목록의 한도 — 앱 매니페스트마다 같은 수·같은 규칙을 쓴다(SQ-I6, SQ-I7). */
public final class StarterQuestionLimits {

    public static final int MAX_COUNT = 10;
    public static final int MAX_LENGTH = 200;

    /** 한도를 넘거나 비었거나 겹친다 — 메시지가 이유이고 그대로 거절 글이 된다. */
    public static final class Violation extends IllegalArgumentException {
        Violation(String message) {
            super(message);
        }
    }

    private StarterQuestionLimits() {
    }

    /**
     * @param field 거절 글에 쓸 이름
     * @return 앞뒤 빈칸을 걷은 문장들, 적은 순서 그대로. {@code values} 가 null 이면 null
     * @throws Violation 개수·글자 수 한도를 넘거나, 빈 문장이 있거나, 같은 문장이 두 번 있을 때
     */
    public static List<String> normalize(String field, List<String> values) {
        if (values == null) {
            return null;
        }
        if (values.size() > MAX_COUNT) {
            throw new Violation(field + " has at most " + MAX_COUNT + " entries");
        }
        List<String> out = new ArrayList<>();
        for (String value : values) {
            String question = value == null ? "" : value.strip();
            if (question.isEmpty()) {
                throw new Violation(field + " entries are not blank");
            }
            if (question.length() > MAX_LENGTH) {
                throw new Violation(field + " is at most " + MAX_LENGTH + " characters");
            }
            // 같은 문장이 두 줄로 서면 화면이 고장 나 보인다.
            if (out.contains(question)) {
                throw new Violation(field + " has \"" + question + "\" twice");
            }
            out.add(question);
        }
        return out;
    }
}
