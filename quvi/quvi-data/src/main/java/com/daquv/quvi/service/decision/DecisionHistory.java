package com.daquv.quvi.service.decision;

import java.util.List;

import com.daquv.quvi.dto.nl2sql.ConversationSeed;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.dto.tool.ConversationMessage;

/** Decision Node 의 Decision Head 가 앞 turn 들에 남긴 교환 — 운영이 이어 판정하고, 학습이 운영 표본을 그때의 앞머리로 그린다. */
public interface DecisionHistory {

    /** 같은 대화의 앞 turn 들이 남긴 교환을 저장된 그대로 이은 것. 남긴 것이 없으면 빈 seed. */
    ConversationSeed seed(String sessionId, NodeType node);

    /**
     * {@link #seed} 를 {@code turn} 보다 먼저 시작한 turn 들로만 — turn 이 끝난 뒤 따로 도는 판정은 다음 turn 이 먼저 교환을 남겼을 수
     * 있다. 그 판정의 교환은 잇지 않는다.
     */
    ConversationSeed seedBefore(Workflow turn, NodeType node);

    /** 그 turn 의 판정이 앞머리로 보낸 대화. 그 turn 이 남긴 교환이 없거나 잇지 못하면 빈 목록. */
    default List<ConversationMessage> earlier(String workflowId, NodeType node) {
        return earlierWithSources(workflowId, node).stream().map(Sourced::message).toList();
    }

    /**
     * {@link #earlier} 의 메시지마다 그것을 보낸 turn 을 짝지은 것. 어느 turn 인지 저장되어 있지 않은 메시지(대화 전체를 가진 turn 이 앞머리로
     * 안고 있던 교환)는 {@code workflowId} 가 null 이다.
     */
    List<Sourced> earlierWithSources(String workflowId, NodeType node);

    record Sourced(ConversationMessage message, String workflowId) {
    }
}
