package com.daquv.quvi.agent.tool.dto;

import java.util.List;

/** Semantic Layer 편집 응답에 실리는, 그 편집이 닿는 Eval Case — evalCaseIds 는 StartEvalRun 이 받는 번호다. */
public record AffectedTests(List<String> matchedOn, List<Integer> evalCaseIds) {}
