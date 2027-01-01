package com.daquv.quvi.service.answertemplate;

/**
 * 답변 템플릿이 값을 채우지 못한 채 끝났음을 알린다 — 문법 밖, 없는 컬럼, 정의되지 않는 집계가
 * 모두 여기로 모인다. message 는 템플릿을 쓴 쪽이 고쳐 다시 부를 수 있게 그대로 돌려준다.
 *
 * <p>{@link #rule()} 은 어긴 규칙의 갈래다. 정하지 않은 던지는 곳은 {@link TemplateRule#OTHER} 로 읽힌다.
 */
public class TemplateEvalException extends RuntimeException {

    private final TemplateRule rule;

    public TemplateEvalException(String message) {
        this(TemplateRule.OTHER, message);
    }

    public TemplateEvalException(TemplateRule rule, String message) {
        super(message);
        this.rule = rule;
    }

    public TemplateEvalException(String message, Throwable cause) {
        super(message, cause);
        this.rule = TemplateRule.OTHER;
    }

    public TemplateRule rule() {
        return rule;
    }
}
