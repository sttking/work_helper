package com.daquv.quvi.service.agent;

/**
 * node 프롬프트 선택지의 한 칸.
 *
 * @param tag 이 version 에서 실물을 찾지 못하는 저장된 description 에만 붙는 사유 꼬리표. 살아 있으면 빈 문자열
 */
public record PromptChoiceView(
        String description,
        String tag) {}
