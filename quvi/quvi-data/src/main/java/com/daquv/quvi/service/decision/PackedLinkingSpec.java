package com.daquv.quvi.service.decision;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import com.daquv.quvi.service.agent.StandardStep;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 후보 전체를 한 prompt 에 나열하고 후보마다 답 자리를 두어 판정하는 Linking node — 학습과 운영이 이 계약으로 같은 글을 그린다.
 * 답 자리는 prompt 끝의 머리글({@link #slotHeader}) 뒤에 후보마다 한 줄({@code \n이름:})이고, 순서는 나열한 후보의 순서다.
 */
public interface PackedLinkingSpec extends DecisionNodeSpec {

    /** 후보 하나 — 답 자리에 적히는 이름과 목록에 실리는 설명(한 줄로 접은 것). */
    record Candidate(String name, String description) {
    }

    /**
     * 판정과 학습이 후보를 prompt 에 나열하는 순서 — 이름순 하나다. head 가 답 자리에서 읽는 hidden state 는 그 앞에 나열한 후보 전체에
     * 따라 달라서, 둘이 다르게 나열하면 head 는 학습 때 본 적 없는 입력으로 판정한다.
     */
    static List<Candidate> listed(List<Candidate> candidates) {
        return candidates.stream().sorted(Comparator.comparing(Candidate::name)).toList();
    }

    /** 후보 전체를 나열한 prompt — 끝의 답 자리 줄이 후보마다 하나이고 순서가 같다. 모델 형식은 호출자가 입힌다. */
    Prompt renderPacked(StandardStep step, String question, List<Candidate> candidates);

    /** Training Example 의 판정 입력에서 후보 — {@link #normalize} 가 남긴 칸을 읽는다. */
    Candidate candidateOf(ObjectNode input);

    /** 학습한 head 가 읽는 자리를 정하는 머리글 — 고치면 prompt 지문이 달라져 옛 head 가 쉰다. */
    String slotHeader();

    @Override
    default boolean packed() {
        return true;
    }

    @Override
    default Kind kind() {
        return Kind.LINKING;
    }

    @Override
    default Prompt render(StandardStep step, ObjectNode input) {
        throw new UnsupportedOperationException("후보 하나로는 prompt 를 그릴 수 없습니다 — 후보 전체가 한 prompt 입니다");
    }

    /** prompt 끝에 붙는 답 자리 — 머리글과 후보마다 한 줄. */
    default String packedAnswerSlots(List<Candidate> candidates) {
        StringBuilder sb = new StringBuilder(slotHeader());
        for (Candidate c : candidates) {
            sb.append("\n").append(c.name()).append(":");
        }
        return sb.toString();
    }

    /**
     * 고른 답을 답 자리의 모양으로 — 후보마다 {@code 이름: 이름표} 한 줄, 나열한 순서대로. 앞 turn 의 교환으로 다음 판정의 prompt 에
     * 실린다.
     */
    default String answered(List<Candidate> candidates, Collection<String> picked) {
        StringBuilder sb = new StringBuilder();
        // 답은 prompt 의 답 자리 순서로 적는다 — 앞 turn 으로 다시 보낼 때 자리와 답이 어긋나지 않게
        for (Candidate c : listed(candidates)) {
            if (!sb.isEmpty()) {
                sb.append("\n");
            }
            sb.append(c.name()).append(": ").append(labels().get(picked.contains(c.name()) ? 0 : 1));
        }
        return sb.toString();
    }

    /**
     * 설명을 한 줄로 접는다 — 목록은 후보마다 한 줄이다. 자르지 않는다: 생성 판정이 보는 것과 같은 설명을 head 도 보고, 길이는 prompt 가
     * 모델 창에 드는지({@link DecisionPromptBudget})만이 막는다.
     */
    static String flatten(String description) {
        return description == null ? "" : description.replaceAll("\\s+", " ").trim();
    }
}
