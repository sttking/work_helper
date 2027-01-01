package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ReadStarterQuestions 의 Starter Questions 화면 기록 view 들의 filters.
 *
 * @param skip 앞에서 건너뛸 행 수 — ReadStarterQuestions 의 offset 은 잘린 본문을 이어 읽는 글자 자리라 이름을 가른다
 * @param from ISO 날짜. 글로 받아 읽지 못하면 그 까닭으로 거절한다 — 역직렬화가 터지면 무엇이 틀렸는지 못 받는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StarterQuestionViewArgs(Integer limit, Integer skip, String from, String to) {}
