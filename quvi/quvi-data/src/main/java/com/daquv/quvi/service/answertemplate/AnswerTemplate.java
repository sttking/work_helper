package com.daquv.quvi.service.answertemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * 리터럴과 구멍으로 쪼갠 답변 템플릿. 구멍은 {@code {계산!변환:형식}} 셋으로 나뉜다.
 *
 * <p>이중 중괄호를 이스케이프로 읽지 않는다 — LLM 이 돌려준 이중 중괄호는 <b>축소가 먼저</b>
 * 일어나므로({@link AnswerTemplateRenderer}) 여기 닿을 때는 이미 홑겹이고, 답변 문장에 리터럴
 * 중괄호를 넣을 방법은 애초에 없다.
 *
 * <p><b>함정</b>: {@code !} 와 {@code :} 는 <b>대괄호 밖에서만</b> 구분자다 —
 * {@code df['a:b'].sum():,.0f} 의 첫 콜론은 컬럼 이름 안이다. 따옴표 안도 마찬가지다.
 */
record AnswerTemplate(List<Segment> segments) {

    sealed interface Segment {

        record Literal(String text) implements Segment {
        }

        /** @param conversion {@code s}/{@code r}/{@code a} 또는 {@code 0} */
        record Hole(String expression, char conversion, String formatSpec) implements Segment {
        }
    }

    static AnswerTemplate parse(String template) {
        List<Segment> segments = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c != '{') {
                literal.append(c);
                i++;
                continue;
            }
            int close = findClose(template, i + 1);
            if (literal.length() > 0) {
                segments.add(new Segment.Literal(literal.toString()));
                literal.setLength(0);
            }
            segments.add(hole(template.substring(i + 1, close)));
            i = close + 1;
        }
        if (literal.length() > 0) {
            segments.add(new Segment.Literal(literal.toString()));
        }
        return new AnswerTemplate(segments);
    }

    private static int findClose(String template, int start) {
        char quote = 0;
        for (int i = start; i < template.length(); i++) {
            char c = template.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '}') {
                return i;
            }
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "a '{' is never closed: " + template);
    }

    private static Segment.Hole hole(String body) {
        int depth = 0;
        char quote = 0;
        int conversionAt = -1;
        int specAt = -1;
        for (int i = 0; i < body.length() && specAt < 0; i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '[' || c == '(') {
                depth++;
            } else if (c == ']' || c == ')') {
                depth--;
            } else if (depth == 0 && c == ':') {
                specAt = i;
            } else if (depth == 0 && c == '!' && conversionAt < 0
                    && (i + 1 >= body.length() || body.charAt(i + 1) != '=')) {
                conversionAt = i;
            }
        }

        int end = specAt >= 0 ? specAt : body.length();
        String formatSpec = specAt >= 0 ? body.substring(specAt + 1) : "";
        char conversion = 0;
        if (conversionAt >= 0) {
            String marker = body.substring(conversionAt + 1, end);
            if (marker.length() != 1 || "sra".indexOf(marker.charAt(0)) < 0) {
                throw new TemplateEvalException(TemplateRule.FORMAT_SPEC, "only !s, !r and !a are accepted after '!': " + body);
            }
            conversion = marker.charAt(0);
            end = conversionAt;
        }
        String expression = body.substring(0, end).trim();
        if (expression.isEmpty()) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, "a hole is empty");
        }
        return new Segment.Hole(expression, conversion, formatSpec);
    }
}
