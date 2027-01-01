package com.daquv.quvi.service.decision;

import java.util.List;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agent.StandardStep;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Decision Node 하나의 정의 — 제품 소유라 코드에 산다. 선택지의 뜻({@link #meanings()})이 저장되는 값이고, 답 자리의 이름표
 * ({@link #labels()})는 모델 token 이다. 둘은 같은 순서로 짝을 이룬다.
 */
public interface DecisionNodeSpec {

    NodeType nodeType();

    DecisionQuestionType questionType();

    /** 답 자리 이름표 — 서빙 모델에서 token 하나여야 채점된다. */
    List<String> labels();

    List<String> meanings();

    /** 판정 입력의 칸 — {@link #normalize} 가 남기는 칸과 같은 순서다. 화면이 예제를 이 칸으로 그린다. */
    List<String> inputFields();

    /** 판정 대상의 이름(LABEL_REVIEW 는 column). 입력이 그것을 갖지 않으면 던진다. */
    String itemName(ObjectNode input);

    /** 사람이 넣은 판정 입력을 이 node 가 읽는 칸만 남겨 다듬는다. 필수 칸이 비면 {@code IllegalArgumentException}. */
    ObjectNode normalize(ObjectNode input);

    /** 판정 입력을 그 node 의 prompt 로 그린다 — 답 자리 직전까지 갈 user 끝맺음을 포함한다. */
    Prompt render(StandardStep step, ObjectNode input);

    /** 그 node 의 prompt 지문 — Decision Head 가 이 값과 같을 때만 쓰인다. */
    String promptHash(StandardStep step);

    /**
     * Training Example 의 참고 판정을 답을 고르기 전에도 보여 주는가. 판정이 어려운 node 는 사람이 참고에 끌려가므로 false 로 둔다 —
     * 답을 고른 뒤에만 보인다.
     */
    default boolean showsReferenceBeforeAnswer() {
        return true;
    }

    /**
     * Trace 의 turn 에서 판정 입력을 가져올 수 있는가. 판정 입력을 turn 에 남기지 않는 node 는 false — 예제는 직접 넣거나 다른 길로
     * 가져온다.
     */
    default boolean importsFromTrace() {
        return true;
    }

    /**
     * Eval Case 의 Gold SQL 이 정답을 정해 주는 node 인가 — 그런 node 는 Eval Case 에서 정답이 든 예제를 가져올 수 있다.
     */
    default boolean importsFromEvalCases() {
        return false;
    }

    /**
     * 후보 여럿을 한 prompt 에 나열하고 후보마다 읽는 위치의 hidden state 로 판정하는 node 인가. 그런 node 의 Training Example 은
     * 후보 하나의 행이고, 같은 {@code sourceWorkflowId} 의 행들이 한 prompt 의 후보 전체다. {@link #render} 는 후보 하나로는 그릴 수
     * 없어 던진다.
     */
    default boolean packed() {
        return false;
    }

    /**
     * 판정의 종류 — Training Run 의 평가가 이것을 따른다. CLASSIFICATION 은 선택지 하나를 맞히는 것이 목표라 정확도로 잰다. LINKING 은
     * 후보 여럿 가운데 필요한 것을 모두 고르는 것이 목표라(놓친 후보는 뒤 단계가 쓸 수 없다) 질문 Coverage 와 결과 크기로 잰다.
     * 계약: LINKING 의 첫 선택지가 "필요함" 이다.
     */
    enum Kind {
        CLASSIFICATION,
        LINKING
    }

    default Kind kind() {
        return Kind.CLASSIFICATION;
    }

    record Prompt(String system, String user) {
    }

    default String labelOf(String meaning) {
        int i = meanings().indexOf(meaning);
        return i < 0 ? null : labels().get(i);
    }

    default String meaningOf(String label) {
        int i = labels().indexOf(label);
        return i < 0 ? null : meanings().get(i);
    }
}
