package com.daquv.quvi.dto.nl2sql;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.tool.ConversationMessage;

/**
 * 같은 대화의 앞 turn 들로 이번 turn 의 agent 대화를 시작하는 재료.
 *
 * @param continues       {@code messages} 가 곧 그 turn 이 끝났을 때의 대화인 workflowId — 이번 turn 은 그 뒤에 붙인 것만
 *                        저장한다. 저장된 대화가 아닌 재료(옛 turn 의 재생)가 섞였으면 null
 * @param lastInputTokens {@code messages} 가 이은 저장된 대화의 turn 이 마지막에 실측한 입력 토큰 — 그 뒤에 재생이 붙었으면
 *                        실제 입력은 그보다 크다. 모르면 null
 * @param rowSources      {@code messages} 의 결과 메시지 자리 → 그 결과를 낸 turn 의 workflowId. 이번 turn 이 이것을 앞머리째
 *                        저장하면 다음 turn 이 그 결과를 지금의 Masking 으로 다시 가린다
 * @param replayedStatements {@code messages} 중 저장된 대화가 아니라 재생으로 실은 문장들 — 원본 그대로라, 이 turn 이 첫 LLM
 *                        입력을 기록하기 전에 그 조건값을 걷어야 기록에서 가려진다
 */
public record ConversationSeed(List<ConversationMessage> messages, String continues, Integer lastInputTokens,
                               Map<Integer, String> rowSources, List<String> replayedStatements) {

    public ConversationSeed {
        rowSources = rowSources == null ? Map.of() : Map.copyOf(rowSources);
        replayedStatements = replayedStatements == null ? List.of() : List.copyOf(replayedStatements);
    }

    public ConversationSeed(List<ConversationMessage> messages, String continues, Integer lastInputTokens,
                            Map<Integer, String> rowSources) {
        this(messages, continues, lastInputTokens, rowSources, List.of());
    }

    public ConversationSeed(List<ConversationMessage> messages, String continues, Integer lastInputTokens) {
        this(messages, continues, lastInputTokens, Map.of());
    }
}
