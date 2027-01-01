package com.daquv.quviagent.adapter.event;

import java.util.List;

import com.daquv.quviagent.words.Words;

/**
 * 오케스트레이터가 내는 정규화 이벤트. 오케스트레이터의 말은 어댑터가 이 모양으로 옮긴다 — 모르는 오케스트레이터 이벤트는 버리지 않고
 * {@link Notice}(debug)로 올린다. 쓰기 확인({@code confirmation})은 오케스트레이터 이벤트가 아니라 릴레이가 만든다.
 */
public sealed interface OrchestratorEvent {

    String workflowId();

    record WorkflowStarted(String workflowId) implements OrchestratorEvent {
    }

    /**
     * @param failureReason 어댑터가 아는 실패의 갈래({@code out_of_memory | provider}), 말이 없어 멈춘 턴이면 {@code silence}. 모르면 null
     * @param quiet 소식이 연 턴이 전할 말 없이 끝났다 — 어댑터가 아니라 대화 저장소가 단다
     */
    record WorkflowCompleted(String workflowId, WorkflowStatus status, String error, String failureReason, boolean quiet)
            implements OrchestratorEvent {

        public static final String OUT_OF_MEMORY = "out_of_memory";
        public static final String PROVIDER = "provider";
        public static final String SILENCE = "silence";

        public WorkflowCompleted(String workflowId, WorkflowStatus status, String error) {
            this(workflowId, status, error, null, false);
        }

        public WorkflowCompleted(String workflowId, WorkflowStatus status, String error, String failureReason) {
            this(workflowId, status, error, failureReason, false);
        }

        public WorkflowCompleted endedQuietly() {
            return new WorkflowCompleted(workflowId, status, error, failureReason, true);
        }
    }

    /** 말·Node 가 시작됐다 — 본문은 아직 비었을 수 있다. */
    record EntryStarted(String workflowId, Entry entry) implements OrchestratorEvent {
    }

    /** 에이전트의 답에 덧붙는 조각. 모아 쓰는 것은 받는 쪽이다. */
    record MessageDelta(String workflowId, String messageId, String delta) implements OrchestratorEvent {
    }

    /** 말·Node 가 끝났다 — {@code entry} 가 완결된 모양이다. */
    record EntryCompleted(String workflowId, Entry entry) implements OrchestratorEvent {
    }

    /**
     * 질문 고치기로 말들이 물러났다 — 어댑터가 아니라 대화 저장소가 낸다.
     *
     * @param workflowId  고친 말이 속한 Workflow
     * @param entryId     고친 말 — 그 Workflow 는 이 말부터 물러났다
     * @param workflowIds 통째로 물러난 에이전트 Workflow. 에이전트를 부르지 않은 말의 Workflow 는 싣지 않는다
     */
    record MessagesRetracted(String workflowId, String entryId, List<String> workflowIds) implements OrchestratorEvent {
    }

    /** @param models 모델별로 쓴 토큰 — 모르면 null */
    record Usage(String workflowId, int inputTokens, int outputTokens, int totalTokens, ModelTokens models)
            implements OrchestratorEvent {

        public Usage(String workflowId, int inputTokens, int outputTokens, int totalTokens) {
            this(workflowId, inputTokens, outputTokens, totalTokens, null);
        }
    }

    /**
     * 모델별로 쓴 토큰.
     *
     * @param orchestrator 쓴 쪽의 계약 이름({@code claude|codex|native})
     * @param count        값을 세는 법
     */
    record ModelTokens(String orchestrator, Count count, List<Model> models) {

        /**
         * {@code CALL} 은 이번에 쓴 만큼이다. {@code RUNNING} 은 그 대화가 지금까지 쓴 합계라 앞의 합계에서 늘어난 만큼이 이번 것이고,
         * {@code RUNNING_FROM_ZERO} 는 0 에서 시작한 세션의 첫 합계다.
         */
        public enum Count {
            CALL, RUNNING, RUNNING_FROM_ZERO
        }

        /** @param inputTokens 캐시에서 읽은 {@code cachedInputTokens} 를 포함한 총 입력 */
        public record Model(String name, long inputTokens, long cachedInputTokens, long outputTokens) {
        }

        /** 모델 하나를 한 번 부른 것. 이름을 모르면 null 을 준다. */
        public static ModelTokens call(String orchestrator, String model, long input, long cached, long output) {
            return new ModelTokens(orchestrator, Count.CALL, List.of(new Model(model, input, cached, output)));
        }
    }

    record Limit(String workflowId, LimitKind kind, java.time.Instant resetAt, boolean retryable)
            implements OrchestratorEvent {
    }

    /**
     * @param message  사람에게 보일 글. {@code sentence} 가 있으면 그 문장의 영문이다
     * @param sentence 이 agent 가 하는 말 — 턴을 일으킨 사람의 언어는 턴의 기록이 알므로 거기서 글이 된다. 남이 한 말이면 null
     */
    record Notice(String workflowId, String level, String message, Sentence sentence) implements OrchestratorEvent {

        /** 언어별 문장 파일의 문장 하나와 거기에 넣을 값. */
        public record Sentence(String key, List<Object> values) {
        }

        public Notice(String workflowId, String level, String message) {
            this(workflowId, level, message, null);
        }

        /** @param values {@link Words#say} 와 같다 */
        public static Notice warn(String workflowId, String key, Object... values) {
            return new Notice(workflowId, "warn", Words.english(key, values), new Sentence(key, List.of(values)));
        }

        /** @param language 모르면 null */
        public Notice in(String language) {
            return sentence == null ? this
                    : new Notice(workflowId, level, Words.in(language, sentence.key(), sentence.values().toArray()));
        }
    }

    /** 오케스트레이터가 아직 가져가지 않은 말이 바뀌었다 — 무엇이 남았는지는 {@code untakenWords()} 가 답한다. */
    record UntakenChanged(String workflowId) implements OrchestratorEvent {
    }

    /**
     * 도구 호출이 아직 돌고 있다는 신호 — 도는 동안 일정 간격으로 나온다. 도구 서버가 보낸 신호가 아니라 이 agent 가 그 호출을
     * 아직 기다리고 있다는 뜻이다(도구가 일하는지는 알 수 없다).
     *
     * @param nodeId         돌고 있는 {@link Entry.ToolCall} 의 id
     * @param elapsedMillis 도구 호출 시작 후 경과
     * @param at            이 신호를 낸 시각
     */
    /** @param steps 도구가 도는 동안 낸 단계(맡긴 질문의 데이터 에이전트 단계). 없으면 null */
    record ToolProgress(String workflowId, String nodeId, long elapsedMillis, java.time.Instant at,
                        com.fasterxml.jackson.databind.JsonNode steps)
            implements OrchestratorEvent {

        public ToolProgress(String workflowId, String nodeId, long elapsedMillis, java.time.Instant at) {
            this(workflowId, nodeId, elapsedMillis, at, null);
        }
    }
}
