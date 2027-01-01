package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.Locale;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionNodes;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;

/** Decision Training 도구의 인자 해석 — 거절은 고칠 값을 함께 말한다. */
final class DecisionToolArgs {

    private DecisionToolArgs() {
    }

    static DecisionNodeSpec node(String node) {
        List<String> names = DecisionNodes.all().stream().map(s -> s.nodeType().name()).toList();
        if (node == null || node.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "node is required — one of " + names);
        }
        String wanted = node.strip().toUpperCase(Locale.ROOT);
        return DecisionNodes.all().stream().filter(s -> s.nodeType().name().equals(wanted)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "node " + node + " is not a Decision Node — one of " + names));
    }

    /** @return null 이면 거르지 않는다. 선택지의 뜻은 대소문자를 가린다 — 저장된 값이 그대로 답이다 */
    static String answer(DecisionNodeSpec spec, String answer) {
        if (answer == null || answer.isBlank()) {
            return null;
        }
        String a = answer.strip();
        if (DecisionTrainingSetService.NO_ANSWER.equalsIgnoreCase(a)) {
            return DecisionTrainingSetService.NO_ANSWER;
        }
        if (!spec.meanings().contains(a)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "answer " + answer + " is not a choice of "
                    + spec.nodeType() + " — one of " + spec.meanings() + ", or " + DecisionTrainingSetService.NO_ANSWER);
        }
        return a;
    }

    static <E extends Enum<E>> E enumOf(Class<E> type, String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    field + " must be one of " + List.of(type.getEnumConstants()));
        }
    }

    static NodeType nodeType(String node) {
        return node(node).nodeType();
    }
}
