package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * SuggestDeleteEvalCase 인자. 번호는 displayNo. {@code evalCaseId}(한 건만 받던 때의 이름)와 {@code testIds}·{@code testId}(옛 도구
 * 이름 시절의 이름)는 남은 대화 기록과 다른 client 가 그 이름으로 번호를 보내므로 계속 읽는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SuggestDeleteEvalCaseArgs(
        @JsonAlias({"evalCaseId", "testIds", "testId"}) @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY) List<Integer> evalCaseIds,
        String reason, String said) {}
