package com.daquv.quviagent.runtime.loop;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * 한 loop 진입이 부른 도구와 마지막 답 강제 — {@link RepeatedCallLimit} 가 세는 장부다. 진입마다 새로 만든다: 새 진입은 앞 진입의
 * 강제를 물려받지 않는다.
 *
 * <p>계약: 장부에는 호출 순서대로 적는다 — 같은 응답의 호출을 함께 돌렸어도 결과를 대화에 붙인 순서로. thread 안전하지 않다.
 */
public final class LoopEntry {

    /** 실행된 호출 — {@code toolCall} 은 {@code {"tool":…,"arguments":…}}. */
    public record ToolHistoryEntry(String toolCall, String toolResponse) {
    }

    /**
     * 실행되지 않은 호출.
     *
     * @param afterToolHistorySize 이 호출이 생긴 때의 실행된 호출 수 — 같은 자리의 실행된 호출보다 앞선다
     * @param refusedKey           같은 호출 반복 상한이 거절한 열쇠. 다른 까닭이면 null
     * @param toolCall             handler 가 그 인자로 돌고 정책이 거절한 호출. 인자가 결과를 정하지 않는 호출이면 null
     */
    public record UnexecutedToolCall(int afterToolHistorySize, String tool, String response, String refusedKey,
                                     String toolCall) {
    }

    private final List<LlmMessage> conversation;
    private final List<ToolHistoryEntry> toolHistory = new ArrayList<>();
    private final List<UnexecutedToolCall> unexecuted = new ArrayList<>();
    private String finalAnswerNote;
    private boolean finalAnswerAsked;
    private boolean finalAnswerSent;

    /** @param conversation 모델이 읽는 대화 — 경고는 그 안의 마지막 회차 tool 결과에 잇는다 */
    public LoopEntry(List<LlmMessage> conversation) {
        this.conversation = conversation;
    }

    public List<LlmMessage> conversation() {
        return conversation;
    }

    public List<ToolHistoryEntry> toolHistory() {
        return toolHistory;
    }

    public List<UnexecutedToolCall> unexecutedToolCalls() {
        return unexecuted;
    }

    public void addToolHistory(String toolCall, String response) {
        toolHistory.add(new ToolHistoryEntry(toolCall, response));
    }

    /** 인자가 결과를 정하지 않아 실행하지 않은 호출(모르는 도구·읽지 못한 인자). */
    public void addUnexecutedToolCall(String tool, String response) {
        unexecuted.add(new UnexecutedToolCall(toolHistory.size(), tool, response, null, null));
    }

    /** 같은 호출 반복 상한이 거절한 호출. */
    public void addUnexecutedToolCall(String tool, String response, String refusedKey) {
        unexecuted.add(new UnexecutedToolCall(toolHistory.size(), tool, response, refusedKey, null));
    }

    /** handler 가 받은 인자로 돌고 정책이 결과를 거절한 호출 — 같은 호출 반복 상한이 (tool, 인자) 로 센다. */
    public void addPolicyRefusedToolCall(String tool, String toolCall, String response) {
        unexecuted.add(new UnexecutedToolCall(toolHistory.size(), tool, response, null, toolCall));
    }

    /**
     * 다음 LLM 호출을 tool 없이 하게 한다 — {@code note} 는 그 호출의 요청에만 user 메시지로 실린다.
     *
     * @return 이번에 새로 걸었나. 이 진입에서 이미 한 번 걸었으면 false(두 번째 강제는 없다)
     */
    public boolean requestFinalAnswer(String note) {
        if (finalAnswerAsked) {
            return false;
        }
        finalAnswerAsked = true;
        finalAnswerNote = note;
        return true;
    }

    /** 이 진입에서 마지막 답을 이미 강제했나 — 걸린 뒤 호출까지 포함한다. */
    public boolean finalAnswerAsked() {
        return finalAnswerAsked;
    }

    /** 걸린 요청의 말. 걸린 게 없으면 null. 대화에 싣지 않고 요청에만 싣는 말이라 걸려 있는 동안 남는다. */
    public String finalAnswerNote() {
        return finalAnswerNote;
    }

    /** 걸어 둔 강제가 아직 LLM 에 나가지 않았나 — 마지막 회차가 건 강제는 반복 상한에서 한 번 나간다. */
    public boolean finalAnswerPending() {
        return finalAnswerAsked && !finalAnswerSent;
    }

    /** 강제한 호출이 이미 나갔나 — {@link #finalAnswerPending()} 의 반대 쪽이다. */
    boolean finalAnswerSent() {
        return finalAnswerSent;
    }

    void markFinalAnswerSent() {
        finalAnswerSent = true;
    }
}
