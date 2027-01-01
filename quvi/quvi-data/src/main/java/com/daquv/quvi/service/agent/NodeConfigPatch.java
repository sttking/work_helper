package com.daquv.quvi.service.agent;

import java.util.List;

/**
 * node 편집기가 돌려보내는 것. <b>{@code contextName} 이 없는 것이 이 묶음의 요점이다</b> — 그것은
 * 코드가 정하는 값이라 사람이 고칠 대상이 아니고, 자유 입력으로 열어두면 오타 한 번이 그 node 의
 * 프롬프트와 response format 을 동시에 조용히 날린다.
 *
 * <p>계약: 각 항목의 {@code null} 은 <b>손대지 않음</b>이고, 빈 문자열이 <b>비움</b>이다. 셋을
 * 뭉치면 "안 보낸 칸" 과 "비운 칸" 이 구별되지 않아 모달이 안 보여준 칸까지 지워진다.
 */
public record NodeConfigPatch(
        String userPromptDescription,
        String systemPromptDescription,
        List<String> toolNames,
        NodeOverride override) {}
