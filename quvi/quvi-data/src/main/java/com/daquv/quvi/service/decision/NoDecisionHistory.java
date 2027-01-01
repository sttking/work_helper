package com.daquv.quvi.service.decision;

import java.util.List;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.nl2sql.ConversationSeed;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;

/** 앞 turn 이 남긴 교환을 읽을 곳이 없다 — 판정은 앞머리 없이 그 turn 의 것만으로 선다. */
@Service
public class NoDecisionHistory implements DecisionHistory {

    private static final ConversationSeed EMPTY = new ConversationSeed(List.of(), null, null);

    @Override
    public ConversationSeed seed(String sessionId, NodeType node) {
        return EMPTY;
    }

    @Override
    public ConversationSeed seedBefore(Workflow turn, NodeType node) {
        return EMPTY;
    }

    @Override
    public List<Sourced> earlierWithSources(String workflowId, NodeType node) {
        return List.of();
    }
}
