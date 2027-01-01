package com.daquv.quviagent.adapter;

import java.util.ArrayList;
import java.util.List;

/**
 * 질문에 대한 사람의 답.
 *
 * @param selected 보기 중 고른 것. 보기가 없는 질문이면 빈 목록
 * @param text     직접 쓴 답. 질문 카드로 답하면 카드의 답 글 하나(질문이 여럿이면 줄마다 {@code 머리글: 답}). 없으면 null
 * @param answers  질문 카드의 질문마다 답, 질문 순서대로. 화면이 나눠 보내지 않았으면 빈 목록 — 그때는 {@code text} 가 모든
 *                 질문의 답이다
 * @param notYet   답이 아니다 — 사람이 카드에 답하지 않고 다른 말을 했다. 도구 호출만 풀고 카드는 열어 둔다
 */
public record Answer(List<String> selected, String text, List<Part> answers, boolean notYet) {

    /** 답을 받지 못한 채 풀린 질문의 도구 결과. {@code quvi-agent/sidecar/claude/src/session.ts} 의 {@code NOT_YET} 과 같은 글이다. */
    public static final String NOT_YET = "Not answered yet. The person said something else instead, and it follows as their"
            + " message. The card of this question stays open: when they answer it, the answer comes to you as their"
            + " message. Now answer what they said. Do not take it as the answer to this question unless it plainly says so,"
            + " do not choose for them, and do not ask the same thing again. Go on only with work that does not depend on"
            + " the answer. When it is unclear whether they mean this question, leave the card and ask them once. If you are"
            + " a sub-agent, end your work and report what could not be decided.";

    private static final Answer LEFT_OPEN = new Answer(List.of(), null, List.of(), true);

    public Answer {
        selected = selected == null ? List.of() : List.copyOf(selected);
        answers = answers == null ? List.of() : List.copyOf(answers);
    }

    public Answer(List<String> selected, String text) {
        this(selected, text, List.of(), false);
    }

    public static Answer ofText(String text) {
        return new Answer(List.of(), text);
    }

    /** 질문 카드의 답 — {@code text} 는 카드의 답 글 하나, {@code answers} 는 질문마다의 답. */
    public static Answer ofCard(String text, List<Part> answers) {
        return new Answer(List.of(), text, answers, false);
    }

    /** 사람이 카드에 답하지 않고 말을 했다 — 질문은 답 없이 열린 채 남는다. */
    public static Answer leftOpen() {
        return LEFT_OPEN;
    }

    /** 질문 하나의 답 — 고른 label 과 직접 쓴 말. */
    public record Part(List<String> selected, String text) {

        public Part {
            selected = selected == null ? List.of() : List.copyOf(selected);
        }

        /** 고른 label 과 직접 쓴 말을 쉼표로 이은 것 — 질문 카드가 한 질문의 답을 쓰는 모양. 비면 빈 문자열. */
        public String words() {
            List<String> parts = new ArrayList<>(selected);
            if (text != null && !text.isBlank()) {
                parts.add(text.strip());
            }
            return String.join(", ", parts);
        }
    }

    /** 모델에게 도구 결과로 돌려줄 글. */
    public String asToolResult() {
        if (notYet) {
            return NOT_YET;
        }
        StringBuilder sb = new StringBuilder();
        if (!selected.isEmpty()) {
            sb.append("selected: ").append(String.join(", ", selected));
        }
        if (text != null && !text.isBlank()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(text);
        }
        return sb.length() == 0 ? "(no answer)" : sb.toString();
    }
}
