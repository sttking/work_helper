package com.daquv.quviagent.runtime.loop;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * 루프가 모델에게 가는 대화에 더하고 바꾼 것을 남기는 곳 — 세션을 다시 열 때 같은 대화를 되살리는 근거다. 던지지 않아야 한다.
 */
public interface WorkflowRecorder {

    WorkflowRecorder NONE = new WorkflowRecorder() {
        @Override
        public void message(LlmMessage message) {
        }

        @Override
        public void compaction(LlmMessage head, int keptTail) {
        }

        @Override
        public void generation(Generation generation) {
        }
    };

    /** 턴의 조립 기록 노드가 서는 칸 이름 — 한 Workflow 에 하나이고 끝에서 덧쓴다. */
    String ASSEMBLY_NODE = "assembly";
    /** 턴이 어떻게 끝났는지의 진단 노드 — 상한·빈 응답·실패의 사유와 도구별 호출 수. 화면에 나가지 않는다. */
    String TURN_END_NODE = "turnEnd";

    /** 압축 요약을 쓴 LLM 호출의 노드 이름. */
    String COMPACTION_CALL_NODE = "compactionCall";
    /** 이어 물을 질문을 지은 LLM 호출의 노드 이름 — 턴이 끝난 뒤의 호출이라 이름으로 턴의 회차(llmCall)와 가른다. */
    String FOLLOW_UPS_CALL_NODE = "followUpsCall";

    /** 대화 끝에 붙은 메시지 하나. 붙은 순서대로 불린다. */
    void message(LlmMessage message);

    /** 압축이 대화를 {@code [head] + 직전 대화의 끝 keptTail 개} 로 바꿨다. */
    void compaction(LlmMessage head, int keptTail);

    /**
     * 턴 경계의 압축이 대화를 {@code [head, ack] + 직전 대화의 끝 keptTail 개} 로 바꿨다 — 요약(user) 뒤에 이어질 앞 턴이 user 로
     * 시작하므로 그 사이에 ack(assistant)가 선다.
     */
    default void compaction(LlmMessage head, LlmMessage ack, int keptTail) {
        compaction(head, keptTail);
    }

    void generation(Generation generation);

    /**
     * 턴의 회차가 아닌 LLM 호출 한 번 — 턴이 끝난 뒤에도 온다. 부르는 쪽은 쓰기를 기다리지 않고, 쓰지 못해도 턴은 실패가 되지 않는다.
     *
     * @param nodeName 이 호출이 서는 노드의 이름
     */
    default void supportCall(String nodeName, Generation generation) {
    }

    /**
     * 턴의 조립 기록(TR-I5) — 실행 전에 한 번, 끝나면 {@code done} 으로 같은 칸을 통째로 덧쓴다. 던지지 않는다 — 관측이 턴을 막지
     * 않는다.
     *
     * @param body {@code _schema} 를 포함한 본문
     */
    default void assembly(Map<String, Object> body) {
    }

    /** 턴의 끝을 진단으로 남긴다 — 화면에 나가는 글이 아니라 운영자가 읽는 사유다. 같은 칸을 덧쓴다. */
    default void turnEnd(Map<String, Object> diagnosis) {
    }

    /**
     * LLM 호출 한 번. 실패한 호출은 {@code failureClass} 만 있다.
     *
     * @param output    응답 글. 없으면 null
     * @param round     이 턴의 몇 번째 회차인가(1 부터). 모르면 0
     * @param input     모델에게 보낸 입력. 남기지 않으면 null
     * @param toolCalls 응답이 부른 도구 이름들
     */
    record Generation(String id, String model, Integer inputTokens, Integer outputTokens, Integer totalTokens,
                      String output, String failureClass, int round, GenerationInput input, List<String> toolCalls) {

        public Generation(String id, String model, Integer inputTokens, Integer outputTokens, Integer totalTokens,
                          String output, String failureClass) {
            this(id, model, inputTokens, outputTokens, totalTokens, output, failureClass, 0, null, List.of());
        }
    }
}
