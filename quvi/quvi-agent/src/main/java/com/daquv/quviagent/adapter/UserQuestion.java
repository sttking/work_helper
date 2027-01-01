package com.daquv.quviagent.adapter;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 에이전트가 사람에게 묻는 질문 하나 — {@code AskUserQuestion} 의 인자이자 화면으로 나가는 모양 그대로다.
 *
 * <p>{@code options} 가 비면 열린 질문이다(사람이 자기 말로 답한다). 선택지가 있어도 사람은 늘 직접 쓸 수 있으므로
 * 선택지에 "기타" 를 두지 않는다. 선택지의 {@code preview} 는 고르기 전에 읽을 글(메일 초안 전문 등)이고, 글의 줄바꿈과 들여쓰기가
 * 뜻이라 다듬지 않는다.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserQuestion(String header, String question, List<Option> options, boolean multiSelect) {

    public UserQuestion {
        options = options == null ? List.of() : options;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Option(String label, String description, String preview) {

        public Option(String label, String description) {
            this(label, description, null);
        }
    }
}
