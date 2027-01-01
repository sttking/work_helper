package com.daquv.quviagent.llm.common;

import java.util.List;
import java.util.Map;

/**
 * provider 의 판정 API 에 보내는 판정 하나 — 공유 입력 하나에 서로를 읽지 않는 질문 여럿. 질문의 답은 provider 가 낸 확률이 그대로
 * 판정이다(학습한 head 가 없다).
 *
 * @param input 모든 질문이 함께 읽는 글
 */
public record DecisionAsk(String input, List<Question> questions) {

    public enum Type {
        /** 예/아니오 — 답은 {@code true} 의 확률. */
        YES_NO,
        /** 이름 붙은 선택지 중 하나. */
        CHOICE
    }

    /**
     * @param name    판정 안에서 겹치지 않는 이름 — 답이 이 이름으로 돌아온다
     * @param options CHOICE 는 선택지 이름 → 기준(순서 유지), YES_NO 는 {@code true}·{@code false} → 그 뜻. YES_NO 는 비어도 된다
     */
    public record Question(String name, Type type, String instructions, Map<String, String> options) {
    }

    public static final String TRUE = "true";
    public static final String FALSE = "false";
}
