package com.daquv.quvi.service.decision;

import java.util.List;
import java.util.Optional;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;
import com.daquv.quvi.service.expressionlinking.ExpressionLinkingDecision;
import com.daquv.quvi.service.schemalinking.SchemaLinkingDecision;
import com.daquv.quvi.service.sl.columnlabel.LabelReviewDecision;

/** Decision Node 목록. */
public final class DecisionNodes {

    private static final List<DecisionNodeSpec> ALL = List.of(LabelReviewDecision.SPEC, AnalysisIntentDecision.SPEC,
            SchemaLinkingDecision.SPEC, ExpressionLinkingDecision.SPEC);

    private DecisionNodes() {
    }

    public static List<DecisionNodeSpec> all() {
        return ALL;
    }

    public static Optional<DecisionNodeSpec> of(NodeType nodeType) {
        return ALL.stream().filter(s -> s.nodeType() == nodeType).findFirst();
    }

    public static DecisionNodeSpec require(NodeType nodeType) {
        return of(nodeType).orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                nodeType + " 는 Decision Node 가 아닙니다"));
    }
}
