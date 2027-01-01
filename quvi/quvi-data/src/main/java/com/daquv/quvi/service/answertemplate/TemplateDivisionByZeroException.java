package com.daquv.quvi.service.answertemplate;

/** 0 나누기 — 템플릿이 아니라 데이터 탓이라 고쳐 쓸 것이 없는 유일한 평가 실패다. */
public class TemplateDivisionByZeroException extends TemplateEvalException {

    public TemplateDivisionByZeroException(String message) {
        super(TemplateRule.DIVISION_BY_ZERO, message);
    }
}
