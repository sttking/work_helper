package com.daquv.quvi.agent.common.tool;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.dto.agent.UserQuestion;

/**
 * {@code AskUserQuestion} 의 인자를 거르고 글로 푼다.
 *
 * <p>글(본문)은 늘 함께 나간다: 구조를 그릴 줄 모르는 쪽(MCP·외부 client·옛 화면)은 응답의 {@code text}/답 본문의
 * 이 글로 지금 그대로 되묻는다. 사람의 답도 글 하나로 돌아온다 — 고른 선택지의 label, 여럿이면 쉼표로 이은 것, 직접 쓴 말.
 */
public final class UserQuestions {

    public static final int MAX_QUESTIONS = 4;
    public static final int MIN_OPTIONS = 2;
    public static final int MAX_OPTIONS = 4;
    public static final int MAX_HEADER = 12;

    private UserQuestions() {
    }

    /** 통과하면 null, 아니면 모델이 고쳐 다시 부를 수 있는 사유. */
    public static String invalidReason(List<UserQuestion> questions) {
        if (questions == null || questions.isEmpty()) {
            return "questions is required — at least one question.";
        }
        if (questions.size() > MAX_QUESTIONS) {
            return "At most " + MAX_QUESTIONS + " questions in one call — ask the ones that decide the result.";
        }
        for (int i = 0; i < questions.size(); i++) {
            UserQuestion q = questions.get(i);
            String at = "questions[" + i + "]";
            if (q == null || isBlank(q.question())) {
                return at + ".question is required.";
            }
            if (isBlank(q.header()) || q.header().strip().length() > MAX_HEADER) {
                return at + ".header must be 1 to " + MAX_HEADER + " characters.";
            }
            List<UserQuestion.Option> options = q.options();
            if (options == null || options.isEmpty()) {
                if (q.multiSelect()) {
                    return at + ".multiSelect needs options — omit it for an open question.";
                }
                continue;
            }
            if (options.size() < MIN_OPTIONS || options.size() > MAX_OPTIONS) {
                return at + ".options must have " + MIN_OPTIONS + " to " + MAX_OPTIONS
                        + " entries — omit options for an open question; the user can always type another answer.";
            }
            for (int j = 0; j < options.size(); j++) {
                UserQuestion.Option o = options.get(j);
                if (o == null || isBlank(o.label())) {
                    return at + ".options[" + j + "].label is required.";
                }
            }
        }
        return null;
    }

    /** 앞뒤 공백을 걷은 사본. {@link #invalidReason} 를 통과한 목록에만 쓴다. */
    public static List<UserQuestion> normalized(List<UserQuestion> questions) {
        List<UserQuestion> out = new ArrayList<>();
        for (UserQuestion q : questions) {
            List<UserQuestion.Option> options = new ArrayList<>();
            if (q.options() != null) {
                for (UserQuestion.Option o : q.options()) {
                    options.add(new UserQuestion.Option(o.label().strip(),
                            isBlank(o.description()) ? null : o.description().strip()));
                }
            }
            out.add(new UserQuestion(q.header().strip(), q.question().strip(), options, q.multiSelect()));
        }
        return out;
    }

    /**
     * 질문을 사람이 읽는 글로 푼다. 구조를 못 그리는 쪽이 이 글만으로 묻고 답을 받을 수 있어야 한다.
     *
     * <pre>
     * [기준일] 어느 날짜 기준으로 집계할까요?
     * 1) 출고일 — 출고가 일어난 날
     * 2) 수주일
     * (여러 개 선택 가능)
     * </pre>
     */
    public static String renderText(List<UserQuestion> questions) {
        StringBuilder sb = new StringBuilder();
        for (UserQuestion q : questions) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append('[').append(q.header()).append("] ").append(q.question());
            List<UserQuestion.Option> options = q.options();
            if (options == null || options.isEmpty()) {
                continue;
            }
            for (int i = 0; i < options.size(); i++) {
                UserQuestion.Option o = options.get(i);
                sb.append('\n').append(i + 1).append(") ").append(o.label());
                if (!isBlank(o.description())) {
                    sb.append(" — ").append(o.description());
                }
            }
            if (q.multiSelect()) {
                sb.append("\n(여러 개 선택 가능)");
            }
        }
        return sb.toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
