package com.daquv.quviagent.runtime.loop;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.common.LlmCancelledException;
import com.daquv.quviagent.llm.common.LlmRetryOverride;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.runtime.compaction.CompactTrigger;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.compaction.ConversationTurns;
import com.daquv.quviagent.runtime.compaction.FoldAhead;
import com.daquv.quviagent.runtime.llm.LlmCallRetry;
import com.daquv.quviagent.runtime.streaming.StreamingLlmCall;
import com.daquv.quviagent.runtime.tool.AnswerShaper;
import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.runtime.tool.ResultTables;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.WorkspaceImages;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;

/**
 * 도구 호출 루프 한 턴 — LLM 호출 → 도구 실행 → 반복, 도구 호출이 없는 응답으로 끝난다.
 *
 * <p>턴 도중 사람이 더 보낸 말은 {@link SteerMailbox} 에 쌓이고, 도구 결과가 다 붙은 뒤 다음 LLM 호출 전에 대화에 실린다
 * (합류). 질문은 {@link AskUserQuestionTool} 이 {@link WorkflowControl#ask} 로 이 스레드를 멈춰 받는다 — 같은 턴이 답으로 이어진다.
 * 취소는 {@link WorkflowControl#cancel()} 이 세 곳에 건다: 진행 중 LLM HTTP, 대기 중 질문, 막힌 도구 호출.
 *
 * <p>상한은 quvi Orchestrator 와 같다: 반복 상한에 닿으면 도구 없는 답을 한 번 받고({@link LoopGuard#finalOnLimit()}), 같은
 * 호출의 되풀이는 {@link RepeatedCallLimit} 가 거절하고 멈춘다. 도구 호출 상한({@link LoopBudget})이 호출을 막은 회차도 같은
 * 길로 끝난다. 상한으로 끝난 턴의 답 자리에는 일반 실패 문장과 오류 ID 가 가고 진단은 로그에만 남는다.
 *
 * <p>계약: {@link #run} 은 호출 스레드에서 턴이 끝날 때까지 돈다. {@code conversation} 을 직접 고친다 — 끝난 뒤에도 그
 * 상태(중지·실패 포함)가 다음 턴의 이력이다. 중지 때는 결과가 없는 도구 호출에 중지 응답을 채워 이력의 짝을 맞춘다.
 */
@Slf4j
public final class ToolLoop {

    private static final String NODE_NAME = "nativeloop";
    private static final int MAX_EMPTY_RESPONSES = 2;
    // 상한·빈 응답으로 끝난 턴의 오류 한 줄 — 화면에 나가는 자리라 진단을 싣지 않는다.
    private static final String LIMIT_ERROR = "The turn ended without an answer.";
    // 이벤트로 나가는 도구 결과의 상한 — 모델에게 가는 결과는 자르지 않는다(그 크기 상한은 릴레이의 몫).
    private static final int EVENT_RESULT_MAX_CHARS = 8_000;
    // 같은 응답의 parallel 도구 호출(서브에이전트)을 돌리는 스레드. 호출 수는 서브에이전트 상한이 막는다.
    private static final ExecutorService PARALLEL_TOOLS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "nativeloop-tool");
        t.setDaemon(true);
        return t;
    });

    private final Supplier<LlmClient> llm;
    private final ContextCompactor compactor;
    private final int budgetTokens;
    private final int maxIterations;
    private final LlmRetryOverride retryOverride;
    private final ToolSupervisor tools;
    private final String cacheKey;
    private final int maxRepeatedFailures;
    private final LoopGuard guard;
    // 한 턴에 창 초과를 접어 다시 받는 횟수.
    private final int maxOverflowRecoveries;

    public ToolLoop(LlmClient llm, ContextCompactor compactor, int budgetTokens, int maxIterations,
                    LlmRetryOverride retryOverride) {
        this(llm, compactor, budgetTokens, maxIterations, retryOverride, ToolSupervisor.Limits.DEFAULT);
    }

    /**
     * @param compactor    null 이면 압축하지 않는다
     * @param budgetTokens 압축 임계(입력 토큰). 0 이하면 압축하지 않는다
     * @param toolLimits   도구 호출 하나의 제한 시간과 생존 신호 간격
     */
    public ToolLoop(LlmClient llm, ContextCompactor compactor, int budgetTokens, int maxIterations,
                    LlmRetryOverride retryOverride, ToolSupervisor.Limits toolLimits) {
        this(() -> llm, compactor, budgetTokens, maxIterations, retryOverride, toolLimits, null);
    }

    /**
     * @param llm      호출마다 부른다 — 자격 파일이 바뀌었으면 새 키의 client 를 준다
     * @param cacheKey 대화의 cache 라우팅 키. null 이면 싣지 않는다
     */
    public ToolLoop(Supplier<LlmClient> llm, ContextCompactor compactor, int budgetTokens, int maxIterations,
                    LlmRetryOverride retryOverride, ToolSupervisor.Limits toolLimits, String cacheKey) {
        this(llm, compactor, budgetTokens, maxIterations, retryOverride, toolLimits, cacheKey,
                RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT);
    }

    /** @param maxRepeatedFailures 같은 호출 반복 상한 N — 같은 결과가 N−1 번이면 다음 호출을 거절하고, 거절된 호출을 또 부르면 멈춘다 */
    public ToolLoop(Supplier<LlmClient> llm, ContextCompactor compactor, int budgetTokens, int maxIterations,
                    LlmRetryOverride retryOverride, ToolSupervisor.Limits toolLimits, String cacheKey,
                    int maxRepeatedFailures, LoopGuard guard) {
        this(llm, compactor, budgetTokens, maxIterations, retryOverride, toolLimits, cacheKey, maxRepeatedFailures,
                guard, LoopTuning.DEFAULT_MAX_OVERFLOW_RECOVERIES);
    }

    /** @param maxOverflowRecoveries 한 턴에 창 초과를 접어 다시 받는 횟수 — 0 이면 복구하지 않고 실패로 끝낸다 */
    public ToolLoop(Supplier<LlmClient> llm, ContextCompactor compactor, int budgetTokens, int maxIterations,
                    LlmRetryOverride retryOverride, ToolSupervisor.Limits toolLimits, String cacheKey,
                    int maxRepeatedFailures, LoopGuard guard, int maxOverflowRecoveries) {
        this.maxOverflowRecoveries = Math.max(0, maxOverflowRecoveries);
        this.maxRepeatedFailures = maxRepeatedFailures;
        this.guard = guard == null ? LoopGuard.DEFAULT : guard;
        RepeatedCallLimit.warnIfUnreachable(NODE_NAME, maxRepeatedFailures, maxIterations);
        this.llm = llm;
        this.cacheKey = cacheKey;
        this.compactor = compactor;
        this.budgetTokens = budgetTokens;
        this.maxIterations = maxIterations;
        this.retryOverride = retryOverride == null ? LlmRetryOverride.NONE : retryOverride;
        this.tools = new ToolSupervisor(toolLimits == null ? ToolSupervisor.Limits.DEFAULT : toolLimits);
    }

    /**
     * 턴 하나의 입력. {@code conversation} 은 가변이고 루프가 고친다.
     *
     * @param budget             도구 호출·시간 한도. null 이면 한도 없이 돈다
     * @param recorder           대화에 더하고 바꾼 것을 남기는 곳. null 이면 남기지 않는다(서브에이전트의 대화는 부모 대화가 아니다)
     * @param language           사람에게 쓰는 문장의 언어({@code ko}·{@code en}). null 이면 한국어
     * @param carriedInputTokens 이어받은 대화의 마지막 LLM 호출이 실측한 입력 토큰. 모르면 null — 대화의 글자 수를 토큰으로 본다.
     *                           이어받은 대화가 압축 임계를 넘으면 첫 LLM 호출 전에 접는다
     * @param framing            호출마다 대화의 사본을 모델이 받을 모양으로 바꾼다 — 대화 자체와 기록에는 닿지 않는다. null 이면 그대로
     * @param xargs              호출마다 요청에 싣는 {@code vllm_xargs}(Decoding Rule). null 이면 싣지 않는다
     * @param carry              압축이 요약 head 에 요약과 따로 적을 것. null 이면 펼친 도구만 적는다
     * @param ahead              임계 전에 뒤에서 미리 접어 두는 자리 — 턴을 넘어 산다. null 이면 임계에서 멈추고 접는다
     */
    public record Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                      WorkflowControl control, EventSink sink, LoopBudget budget, WorkflowRecorder recorder,
                      String language, Integer carriedInputTokens, UnaryOperator<List<LlmMessage>> framing,
                      RequestXargs xargs, ContextCompactor.Carry carry, FoldAhead ahead) {

        public Run {
            recorder = recorder == null ? WorkflowRecorder.NONE : recorder;
            framing = framing == null ? UnaryOperator.identity() : framing;
            carry = carry == null ? ContextCompactor.Carry.NONE : carry;
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink, LoopBudget budget, WorkflowRecorder recorder,
                   String language, Integer carriedInputTokens, UnaryOperator<List<LlmMessage>> framing,
                   RequestXargs xargs) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, budget, recorder, language,
                    carriedInputTokens, framing, xargs, null, null);
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink, LoopBudget budget, WorkflowRecorder recorder,
                   String language, Integer carriedInputTokens, UnaryOperator<List<LlmMessage>> framing) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, budget, recorder, language,
                    carriedInputTokens, framing, null);
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink, LoopBudget budget, WorkflowRecorder recorder,
                   String language, Integer carriedInputTokens) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, budget, recorder, language,
                    carriedInputTokens, null, null);
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink, LoopBudget budget, WorkflowRecorder recorder) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, budget, recorder, null, null, null, null);
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink, LoopBudget budget) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, budget, null);
        }

        public Run(String systemPrompt, List<LlmMessage> conversation, Toolbox toolbox, SteerMailbox inbox,
                   WorkflowControl control, EventSink sink) {
            this(systemPrompt, conversation, toolbox, inbox, control, sink, null, null);
        }
    }

    /**
     * @param lastInputTokens 이 턴의 마지막 LLM 호출이 실측한 입력 토큰 — 다음 턴이 이어받는다. 모르면 null
     * @param llmFailure      턴을 끝낸 LLM 호출의 예외 — 로그에만 쓴다(message 에 provider 의 응답 본문이 있을 수 있다). 상한·빈 응답으로
     *                        끝났거나 실패가 아니면 null
     */
    public record Result(WorkflowStatus status, String error, Integer lastInputTokens, Throwable llmFailure) {

        public Result(WorkflowStatus status, String error) {
            this(status, error, null, null);
        }

        static Result completed() {
            return new Result(WorkflowStatus.COMPLETED, null);
        }

        static Result interrupted() {
            return new Result(WorkflowStatus.INTERRUPTED, null);
        }

        static Result failed(String error) {
            return new Result(WorkflowStatus.FAILED, error);
        }

        static Result llmFailed(String error, Throwable cause) {
            return new Result(WorkflowStatus.FAILED, error, null, cause);
        }

        Result withLastInputTokens(int tokens) {
            return tokens > 0 ? new Result(status, error, tokens, llmFailure) : this;
        }
    }

    // 턴 하나 동안 도구 스레드들이 함께 쓰는 것.
    private static final class Turn {
        final LoopEntry entry;
        final RepeatedCallLimit repeatedCalls;
        final Map<String, Integer> toolCounts = new ConcurrentHashMap<>();
        // 이 턴에 받은 답의 결과 표 — 마지막 응답이 끝내 비어도 그 표가 답이다.
        volatile boolean heldAnswerTables;
        // 사람이 해야 할 일을 기다리는 도구가 낸 안내 — 턴을 끝내는 답이다.
        volatile String userAction;
        // 이번 회차에 도구 호출·시간 한도가 막은 호출이 있었나.
        volatile boolean budgetRefused;
        int lastInputTokens;
        // LLM 호출 수 — 회차 번호다. 빈 응답을 다시 받는 호출과 마지막 답을 강제한 호출도 한 회차로 센다.
        int rounds;
        // 결과에 읽을 것이 없는 도구(계획 닫기·Canvas 열기·알림)와 같은 응답에 쓴 글 — 모델은 답을 다 쓰고 그런 도구를 부른 뒤 "끝났습니다"
        // 같은 한마디로 서거나 빈 응답으로 선다. 그때 이 글이 답이다. 다른 도구가 낀 응답이 오면 비운다(읽기 전의 말이다).
        String answerWritten;
        // 상한·실패로 끝난 까닭 — 로그와 turnEnd 기록에만 가고 답 자리에는 가지 않는다. 정상으로 끝나면 null.
        String diagnosis;

        Turn(LoopEntry entry, RepeatedCallLimit repeatedCalls) {
            this.entry = entry;
            this.repeatedCalls = repeatedCalls;
        }
    }

    public Result run(Run run) {
        LoopEntry entry = new LoopEntry(run.conversation());
        Turn turn = new Turn(entry, new RepeatedCallLimit(maxRepeatedFailures, guard, entry));
        Result result = loop(run, turn);
        if (result.status() == WorkflowStatus.COMPLETED) {
            // 끝난 턴은 턴 경계로 접는다 — 사람이 다음 말을 쓰는 동안 접히고, 최근 턴은 원문으로 남는다.
            foldAhead(run, turn.lastInputTokens, messages -> compactor.compact(messages, budgetTokens, carry(run)));
        }
        recordTurnEnd(run, turn, result);
        return result.withLastInputTokens(turn.lastInputTokens);
    }

    private Result loop(Run run, Turn turn) {
        WorkflowControl control = run.control();
        String workflowId = control.workflowId();
        LoopEntry entry = turn.entry;
        compactAtTurnStart(run);
        int lastInputTokens = 0;
        int lastBudgetCompactIteration = -100;
        int overflowRecoveries = 0;
        int emptyResponses = 0;
        int iteration = 0;
        while (true) {
            if (control.isCancelled()) {
                return Result.interrupted();
            }
            // 상한에 닿아도 한 번은 도구 없이 답하게 한다 — 이미 한 번 강제했으면(여기든 반복 감지든) 그대로 끝낸다. 마지막 회차가
            // 걸어 두고 아직 못 한 강제는 여기서 한다. 상한 너머의 호출은 그 한 번뿐이다.
            if (maxIterations > 0) {
                boolean answerAtLimit = iteration == maxIterations && (entry.finalAnswerPending()
                        || guard.finalOnLimit() && entry.requestFinalAnswer(RepeatedCallLimit.LIMIT_NOTE));
                if (iteration >= maxIterations && !answerAtLimit) {
                    return endAtLimit(run, turn, "max iterations reached: " + maxIterations);
                }
                if (answerAtLimit) {
                    note(turn, "max iterations reached: " + maxIterations + "; the tools were taken away for one final answer");
                }
            }
            if (lastInputTokens >= budgetTokens && (iteration - lastBudgetCompactIteration) >= 2
                    && compact(run, lastInputTokens, CompactTrigger.Cause.INPUT_OVER_BUDGET)) {
                lastInputTokens = 0;
                lastBudgetCompactIteration = iteration;
            }
            if (lastInputTokens < budgetTokens) {
                foldAhead(run, lastInputTokens,
                        messages -> compactor.compactMidTurn(messages, budgetTokens, true, carry(run)));
            }

            Called called;
            String generationId = UUID.randomUUID().toString();
            boolean toolsOff = entry.finalAnswerAsked();
            int sentChars = ConversationTurns.estimateChars(run.conversation());
            int round = ++turn.rounds;
            AtomicReference<GenerationInput> sentInput = new AtomicReference<>();
            try {
                called = callLlm(run, generationId, entry, sentInput);
            } catch (RuntimeException e) {
                Throwable cause = unwrap(e);
                if (control.isCancelled() || cause instanceof LlmCancelledException) {
                    return Result.interrupted();
                }
                run.recorder().generation(new WorkflowRecorder.Generation(generationId, modelName(), null, null,
                        null, null, cause.getClass().getSimpleName(), round, sentInput.get(), List.of()));
                note(turn, "the model call failed: " + cause.getClass().getSimpleName());
                if (ContextOverflowException.isCausedBy(cause) && overflowRecoveries < maxOverflowRecoveries
                        && compact(run, lastInputTokens, CompactTrigger.Cause.OVERFLOW_RECOVERY)) {
                    overflowRecoveries++;
                    lastInputTokens = 0;
                    continue;
                }
                return fail(run, cause);
            }
            if (control.isCancelled()) {
                return Result.interrupted();
            }
            LlmResponse response = called.response();
            recordGeneration(run, generationId, response, round, sentInput.get());
            if (response.getUsage() != null) {
                lastInputTokens = response.getUsage().getInputTokens();
                turn.lastInputTokens = lastInputTokens;
                run.sink().emit(new OrchestratorEvent.Usage(workflowId, response.getUsage().getInputTokens(),
                        response.getUsage().getOutputTokens(), response.getUsage().getTotalTokens(),
                        OrchestratorEvent.ModelTokens.call("native", modelName(), response.getUsage().getInputTokens(),
                                Objects.requireNonNullElse(response.getUsage().getCachedInputTokens(), 0),
                                response.getUsage().getOutputTokens())));
            } else {
                // usage 를 주지 않는 provider 는 그 호출이 보낸 대화의 글자 수를 토큰으로 본다(1:1) — 없으면 이런 provider 에서
                // 압축은 꺼진 채 창 초과 복구만 남는다.
                lastInputTokens = sentChars;
            }

            boolean hasText = response.getContent() != null && !response.getContent().isBlank();
            if (!hasText && !response.hasToolCalls() && turn.answerWritten != null) {
                // 답은 앞 응답에 도구 호출과 함께 썼다 — 빈 응답은 싣지 않는다(대화는 그 도구 결과로 끝나므로 쓴 글을 답으로 잇는다).
                log.info("workflow {}: empty STOP — taking the text written with the earlier tool calls as the answer",
                        workflowId);
                append(run, LlmMessage.assistant(turn.answerWritten));
                return Result.completed();
            }
            if (!hasText && !response.hasToolCalls()) {
                // 빈 STOP 응답은 같은 요청으로 다시 받는다 — 이력에 붙이지 않아 모델은 아무것도 못 본 것이 된다.
                if (++emptyResponses > MAX_EMPTY_RESPONSES) {
                    return endEmpty(run, turn);
                }
                continue;
            }
            emptyResponses = 0;
            if (toolsOff && response.hasToolCalls()) {
                // 도구를 못 쓰게 했는데 부르는 모델 — 실행하지 않고, 말이 있으면 그것을 답으로 삼는다. 호출을 대화에 싣지 않아 짝
                // 없는 tool_call 이 남지 않는다.
                log.warn("workflow {}: tools were taken away but the model called them — not run (text: {})", workflowId,
                        hasText);
                if (!hasText) {
                    note(turn, "the forced final answer came back with only tool calls");
                    return endWithFailure(run, turn.diagnosis);
                }
                finishAnswer(run, called, LlmMessage.assistant(response.getContent()));
                return Result.completed();
            }
            if (!response.hasToolCalls()) {
                finishAnswer(run, called, response.toAssistantMessage());
            } else {
                append(run, response.toAssistantMessage());
                if (hasText) {
                    emitAnswer(run, called, response.getContent());
                }
            }

            if (!response.hasToolCalls()) {
                // 마지막 답을 쓰는 사이 도착한 말은 새 턴이 아니라 이 턴에 합류한다.
                if (joinWaiting(run)) {
                    iteration++;
                    continue;
                }
                return Result.completed();
            }

            noteAnswerWritten(run, turn, response);
            turn.budgetRefused = false;
            runToolCalls(run, turn, response.getToolCalls(), response.getContent());
            if (control.isCancelled()) {
                return Result.interrupted();
            }
            // 도구가 연 그림은 그 iteration 의 결과가 다 붙은 뒤에 user 메시지로 — 결과 사이에 끼면 tool_call 짝이 깨진다.
            List<LlmMessage> followUps = control.drainFollowUps();
            if (!followUps.isEmpty()) {
                followUps.forEach(m -> append(run, m));
                WorkspaceImages.keepRecent(run.conversation());
            }
            if (turn.userAction != null) {
                return endForUserAction(run, turn.userAction);
            }
            Optional<RepeatedCallLimit.Trip> trip = turn.repeatedCalls.observe(entry);
            if (trip.isPresent()) {
                return endAtLimit(run, turn, trip.get().reason());
            }
            if (RepeatedCallLimit.LIMIT_NOTE.equals(entry.finalAnswerNote()) && !entry.finalAnswerSent()) {
                note(turn, "the repeated-call limit was reached; the tools were taken away for one final answer");
            }
            // 함께 돈 서브에이전트가 몫을 쥔 동안만 막힌 호출은 상한이 아니다 — 돌려받은 뒤에도 남은 것이 없을 때만 끝낸다.
            if (turn.budgetRefused && run.budget().exhausted()) {
                String reached = run.budget().timedOut() ? "the time limit of the turn was reached"
                        : "the tool call limit was reached";
                if (!entry.finalAnswerPending()
                        && !(guard.finalOnLimit() && entry.requestFinalAnswer(RepeatedCallLimit.LIMIT_NOTE))) {
                    return endAtLimit(run, turn, reached);
                }
                note(turn, reached + "; the tools were taken away for one final answer");
            }
            joinWaiting(run);
            iteration++;
        }
    }

    /**
     * 도구 없이 끝난 답 — 도구가 턴에 남긴 카드를 답에 잇는다. 화면은 다듬은 글과 카드를, 기록은 사람이 본 글(카드 문장을 제자리에
     * 끼운 것)을 받는다.
     */
    private void finishAnswer(Run run, Called called, LlmMessage message) {
        AnswerShaper.Shaped shaped = run.toolbox().shapeAnswer(message.getContent());
        if (shaped == null) {
            append(run, message);
            emitAnswer(run, called, message.getContent());
            return;
        }
        if (!shaped.historyText().equals(message.getContent())) {
            message.setContent(shaped.historyText());
            // provider 의 원본 블록은 바꾸기 전의 글을 들고 있다 — 남기면 다음 요청이 그것을 보낸다.
            message.setRawProviderContent(null);
        }
        append(run, message);
        for (Entry.DataResponse card : shaped.cards()) {
            run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(), card));
        }
        emitAnswer(run, called, shaped.screenText());
    }

    private static void noteAnswerWritten(Run run, Turn turn, LlmResponse response) {
        boolean nothingToRead = response.getToolCalls().stream().allMatch(run.toolbox()::leavesNothingToRead);
        if (!nothingToRead) {
            turn.answerWritten = null;
            return;
        }
        String content = response.getContent();
        if (content == null || content.isBlank()) {
            return;
        }
        turn.answerWritten = turn.answerWritten == null ? content.strip() : turn.answerWritten + "\n\n" + content.strip();
    }

    // 까닭은 쌓인다 — 상한에 닿아 마지막 답을 강제했는데 그것도 도구만 불렀다면 두 문장이 다 남아야 어디서 막혔는지 읽힌다.
    private static void note(Turn turn, String reason) {
        if (turn.diagnosis == null) {
            turn.diagnosis = reason;
        } else if (!turn.diagnosis.contains(reason)) {
            turn.diagnosis = turn.diagnosis + "; " + reason;
        }
    }

    private void emitAnswer(Run run, Called called, String text) {
        run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(),
                new Entry.AgentMessage(called.openMessageId() != null ? called.openMessageId() : newId("msg"), text)));
    }

    // ===== 상한·실패의 끝 =====

    // 진단(사유·도구별 횟수)은 로그에만 — 답 자리에는 일반 문장과 오류 ID 가 간다. 진단은 화면 언어로 옮길 수 없고 내부를 드러낸다.
    private Result endAtLimit(Run run, Turn turn, String diagnosis) {
        log.warn("workflow {} ended at a limit — {}; calls per tool: {}", run.control().workflowId(), diagnosis,
                new TreeMap<>(turn.toolCounts));
        note(turn, diagnosis);
        return endWithFailure(run, null);
    }

    private Result endWithFailure(Run run, String diagnosis) {
        String workflowId = run.control().workflowId();
        if (diagnosis != null) {
            log.warn("workflow {} failed — {}", workflowId, diagnosis);
        }
        run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId,
                new Entry.AgentMessage(newId("msg"), PersonSentence.unexpectedFailure(workflowId, run.language()))));
        return Result.failed(LIMIT_ERROR);
    }

    // 답의 표는 이미 턴에 있고 빠진 것은 마지막 설명뿐이다 — 일반 오류 문장으로 끝내면 사람이 표를 믿지 못하고 같은 질문을 다시
    // 보낸다.
    private Result endEmpty(Run run, Turn turn) {
        String workflowId = run.control().workflowId();
        note(turn, "the model kept returning an empty response");
        if (!turn.heldAnswerTables) {
            log.warn("workflow {}: the model kept returning an empty response", workflowId);
            run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId,
                    new Entry.AgentMessage(newId("msg"), PersonSentence.unexpectedFailure(workflowId, run.language()))));
            return Result.failed("The model returned an empty response.");
        }
        log.warn("workflow {}: the last response stayed empty after retries — ending with the answer tables it holds",
                workflowId);
        String text = PersonSentence.TABLES_WITHOUT_EXPLANATION.in(run.language());
        append(run, LlmMessage.assistant(text));
        run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.AgentMessage(newId("msg"), text)));
        return Result.completed();
    }

    // 도구 결과로 접어 다음 회차를 돌리면 모델이 안내를 버리고 답을 지어낸다 — 안내를 답으로 턴을 끝낸다.
    private Result endForUserAction(Run run, String notice) {
        String workflowId = run.control().workflowId();
        log.info("workflow {} ended: a tool needs the person to act first", workflowId);
        append(run, LlmMessage.assistant(notice));
        run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.AgentMessage(newId("msg"), notice)));
        return Result.completed();
    }

    // ===== LLM 호출 =====

    /** @param openMessageId 스트리밍이 이미 시작한 agentMessage 항목의 id. 스트리밍하지 않았으면 null */
    private record Called(LlmResponse response, String openMessageId) {
    }

    private Called callLlm(Run run, String generationId, LoopEntry entry, AtomicReference<GenerationInput> sentInput) {
        WorkflowControl control = run.control();
        LlmClient client = llm.get();
        List<LlmMessage> messages = run.framing().apply(new ArrayList<>(run.conversation()));
        // 마지막 답을 강제한 진입은 끝날 때까지 도구를 못 쓴다. 말은 요청에만 싣는다 — 대화에 남기면 저장되는 기록에 모델에게 한
        // 지시가 사람의 말처럼 섞인다.
        boolean finalAnswerOnly = entry.finalAnswerAsked();
        if (finalAnswerOnly) {
            if (entry.finalAnswerNote() != null) {
                appendToRequest(messages, entry.finalAnswerNote());
            }
            entry.markFinalAnswerSent();
        }
        LlmRequest request = LlmRequest.builder()
                .systemPrompt(run.systemPrompt())
                .messages(messages)
                .tools(run.toolbox().definitions().isEmpty() ? null : run.toolbox().definitions())
                .toolChoice(finalAnswerOnly && !run.toolbox().definitions().isEmpty() ? ToolChoice.NONE : null)
                .cacheKey(cacheKey)
                .vllmXargs(run.xargs() == null ? null : run.xargs().forCall(control.workflowId(), run.conversation()))
                .build();
        sentInput.set(GenerationInput.of(request));
        AtomicBoolean streamed = new AtomicBoolean(false);
        AtomicReference<String> openMessage = new AtomicReference<>();
        // 스트리밍 도중 끊긴 호출은 이미 조각이 나갔을 수 있어 다시 내면 겹쳐 보인다 — 시도마다 새로 센다.
        var call = LlmCallRetry.run(
                () -> {
                    streamed.set(false);
                    openMessage.set(null);
                    try (LlmAbortScope.Binding bound = LlmAbortScope.bind(control.abortScope())) {
                        return StreamingLlmCall.invoke(client, NODE_NAME, request, generationId, control.workflowId(),
                                () -> chunkSink(run, streamed, openMessage));
                    }
                },
                LlmCallRetry.policyFor(client, retryOverride), () -> !streamed.get(), control.abortScope(),
                NODE_NAME + ", workflow=" + control.workflowId());
        return new Called(call.join(), openMessage.get());
    }

    private Consumer<StreamChunk> chunkSink(Run run, AtomicBoolean streamed, AtomicReference<String> openMessage) {
        String workflowId = run.control().workflowId();
        return chunk -> {
            StreamChunk.ChunkType type = chunk.getType();
            if (type == StreamChunk.ChunkType.TEXT) {
                if (chunk.getContent() == null || chunk.getContent().isEmpty()) {
                    return;
                }
                String id = openMessage.get();
                if (id == null) {
                    id = newId("msg");
                    openMessage.set(id);
                    run.sink().emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.AgentMessage(id, "")));
                }
                streamed.set(true);
                run.sink().emit(new OrchestratorEvent.MessageDelta(workflowId, id, chunk.getContent()));
            } else if (type == null) {
                // 모르는 조각은 버리지 않고 debug 알림으로 올린다.
                run.sink().emit(new OrchestratorEvent.Notice(workflowId, "debug", "unknown stream chunk"));
            }
            // REASONING·TOOL_USE_PARTIAL·USAGE·DONE 은 아는 조각이지만 이 단계에서는 항목으로 내지 않는다.
        };
    }

    private static void appendToRequest(List<LlmMessage> messages, String note) {
        LlmMessage last = messages.isEmpty() ? null : messages.get(messages.size() - 1);
        if (last != null && "user".equals(last.getRole()) && (last.getParts() == null || last.getParts().isEmpty())) {
            String content = last.getContent() != null && !last.getContent().isEmpty()
                    ? last.getContent() + "\n\n" + note : note;
            messages.set(messages.size() - 1, LlmMessage.user(content));
            return;
        }
        messages.add(LlmMessage.user(note));
    }

    // ===== 도구 실행 =====

    private void runToolCalls(Run run, Turn turn, List<ToolCall> calls, String modelText) {
        WorkflowControl control = run.control();
        for (ToolCall call : calls) {
            if (call.getId() == null || call.getId().isBlank()) {
                call.setId(newId("call"));
            }
            control.noteModelText(call.getId(), modelText);
        }
        int i = 0;
        while (i < calls.size()) {
            if (control.isCancelled()) {
                // 이력의 tool_call ↔ 결과 짝을 맞춘다 — 짝 없는 호출이 남으면 다음 턴의 provider 요청이 깨진다.
                for (int j = i; j < calls.size(); j++) {
                    ToolCall rest = calls.get(j);
                    append(run, LlmMessage.toolResult(rest.getId(),
                            ToolResponse.error(ToolResponse.INTERRUPTED, control.stopCause().interrupted())));
                }
                return;
            }
            if (run.toolbox().isParallel(calls.get(i).getName())) {
                int end = i;
                while (end < calls.size() && run.toolbox().isParallel(calls.get(end).getName())) {
                    end++;
                }
                runParallel(run, turn, calls.subList(i, end));
                i = end;
            } else {
                ToolCall call = calls.get(i);
                String refused = refusal(run, turn, call);
                String result = runOne(run, turn, call, refused);
                append(run, LlmMessage.toolResult(call.getId(), result));
                count(run, turn, call, result, refused);
                i++;
            }
            if (turn.userAction != null) {
                // 남은 호출은 돌리지 않는다 — 이력의 짝만 맞춘다.
                for (int j = i; j < calls.size(); j++) {
                    append(run, LlmMessage.toolResult(calls.get(j).getId(), ToolResponse.error(
                            ToolResponse.INTERRUPTED, "Not run: the turn ended waiting for the person to act.")));
                }
                return;
            }
        }
    }

    /** 같은 호출 반복 상한이 막은 호출이면 실행 대신 돌려줄 거절, 아니면 null. */
    private String refusal(Run run, Turn turn, ToolCall call) {
        if (AskUserQuestionTool.NAME.equals(call.getName())) {
            return null;
        }
        String unexecuted = unexecutedResponse(run, call);
        String key = unexecuted != null ? RepeatedCallLimit.keyOfUnexecuted(call.getName(), unexecuted)
                : RepeatedCallLimit.keyOfCall(callJson(call));
        return turn.repeatedCalls.refusal(call.getName(), key);
    }

    // 인자가 결과를 정하지 않는 호출의 응답 — 반복 집계는 이 응답(인자의 메아리 없이)으로 센다. 실행할 호출이면 null.
    private static String unexecutedResponse(Run run, ToolCall call) {
        Map<String, Object> args = call.getArguments();
        if ((args != null && args.containsKey(ToolCall.PARSE_ERROR_KEY)) || !run.toolbox().offers(call.getName())) {
            return run.toolbox().dispatch(null, call);
        }
        return null;
    }

    // 장부에는 결과를 대화에 붙인 순서로 적는다. 질문·중지된 호출·한도가 막은 호출은 세지 않는다 — 같은 결과의 되풀이가 아니다.
    private void count(Run run, Turn turn, ToolCall call, String result, String refused) {
        String name = call.getName();
        if (AskUserQuestionTool.NAME.equals(name)) {
            return;
        }
        LoopEntry entry = turn.entry;
        if (refused != null) {
            String unexecuted = unexecutedResponse(run, call);
            entry.addUnexecutedToolCall(name, refused, unexecuted != null
                    ? RepeatedCallLimit.keyOfUnexecuted(name, unexecuted) : RepeatedCallLimit.keyOfCall(callJson(call)));
            return;
        }
        String code = ToolResponse.errorCode(result);
        if (ToolResponse.INTERRUPTED.equals(code) || ToolResponse.BUDGET_EXHAUSTED.equals(code)
                || ToolResponse.USER_ACTION_REQUIRED.equals(code)) {
            return;
        }
        turn.toolCounts.merge(name, 1, Integer::sum);
        String unexecuted = unexecutedResponse(run, call);
        if (unexecuted != null) {
            entry.addUnexecutedToolCall(name, unexecuted);
        } else {
            entry.addToolHistory(callJson(call), result);
        }
    }

    private static String callJson(ToolCall call) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tool", call.getName());
        body.put("arguments", call.getArguments() == null ? Map.of() : call.getArguments());
        try {
            return JsonMappers.DEFAULT.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** 연속한 parallel 도구 호출을 한꺼번에 돌리고, 결과는 호출 순서대로 이력에 붙인다. */
    private void runParallel(Run run, Turn turn, List<ToolCall> batch) {
        List<String> refusals = new ArrayList<>();
        List<CompletableFuture<String>> running = new ArrayList<>();
        Supplier<Words.Scope> spoken = Words.capture();
        for (ToolCall call : batch) {
            String refused = refusal(run, turn, call);
            refusals.add(refused);
            running.add(CompletableFuture.supplyAsync(() -> {
                try (Words.Scope scope = spoken.get()) {
                    return runOne(run, turn, call, refused);
                }
            }, PARALLEL_TOOLS));
        }
        for (int k = 0; k < batch.size(); k++) {
            String result = running.get(k).join();
            append(run, LlmMessage.toolResult(batch.get(k).getId(), result));
            count(run, turn, batch.get(k), result, refusals.get(k));
        }
    }

    /** @param refused 같은 호출 반복 상한의 거절 — 있으면 실행하지 않고 이것이 결과다 */
    private String runOne(Run run, Turn turn, ToolCall call, String refused) {
        WorkflowControl control = run.control();
        if (AskUserQuestionTool.NAME.equals(call.getName())) {
            // 질문은 사람의 답을 기다리는 호출이라 제한 시간·중지의 대상이 아니다 — 턴 중지가 풀어 준다.
            // 질문은 한도도 쓰지 않는다 — 한도가 바닥나도 사람에게 묻는 길은 남는다.
            log.info("workflow {}: tool {} waits for the person's answer", control.workflowId(), call.getName());
            String answered = run.toolbox().dispatch(control, call);
            log.info("workflow {}: tool {} got the person's answer", control.workflowId(), call.getName());
            return answered;
        }
        String workflowId = control.workflowId();
        Instant startedAt = Instant.now();
        log.info("workflow {}: tool {} started (call {})", workflowId, call.getName(), call.getId());
        run.sink().emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.ToolCall(call.getId(), call.getName(),
                call.getArguments(), "running", null, startedAt, null, null, null).withSql(run.toolbox().sqlOf(call))));
        boolean overBudget = refused == null && run.budget() != null && !run.budget().tryToolCall();
        if (overBudget) {
            turn.budgetRefused = true;
        }
        ToolSupervisor.Outcome outcome = refused != null ? new ToolSupervisor.Outcome(refused, null)
                : !overBudget
                ? tools.run(control, run.sink(), call, run.toolbox().waits(call), () -> run.toolbox().dispatch(control, call))
                : new ToolSupervisor.Outcome(ToolResponse.error(ToolResponse.BUDGET_EXHAUSTED, run.budget().timedOut()
                        ? "The time limit of this turn has passed. Stop calling tools and answer with what you have."
                        : "The tool-call budget of this turn is used up. Stop calling tools and answer with what you have."),
                        null);
        String result = outcome.result();
        boolean failed = ToolResponse.isError(result);
        List<Entry.ResultTable> tables = failed ? List.of() : ResultTables.of(result);
        if (!tables.isEmpty()) {
            turn.heldAnswerTables = true;
        }
        log.info("workflow {}: tool {} {} in {}ms{}{}", workflowId, call.getName(), failed ? "failed" : "completed",
                Duration.between(startedAt, Instant.now()).toMillis(),
                failed ? " (" + ToolResponse.errorCode(result) + ")" : "",
                outcome.stop() == null ? "" : ", stopped: " + outcome.stop().reason());
        if (ToolResponse.USER_ACTION_REQUIRED.equals(ToolResponse.errorCode(result))) {
            String notice = ToolResponse.errorMessage(result);
            turn.userAction = notice == null || notice.isBlank() ? result : notice;
        }
        run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.ToolCall(call.getId(), call.getName(),
                call.getArguments(), failed ? "failed" : "completed", capForEvent(result), startedAt,
                Instant.now(), failed ? ToolResponse.errorCode(result) : null,
                outcome.stop() == null ? null : outcome.stop().reason())
                .withTables(tables).withSql(run.toolbox().sqlOf(call)).withScreen(failed ? null : run.toolbox().screenOf(call))
                .withResultKept(!failed && run.toolbox().keptResult(call))));
        if (outcome.stop() == ToolSupervisor.Stop.TIMEOUT) {
            // 한도에 닿은 것은 조용히 넘기지 않고 사람에게 보인다.
            run.sink().emit(OrchestratorEvent.Notice.warn(workflowId, "notice.toolTimeout", "tool", call.getName()));
        }
        return result;
    }

    private static String capForEvent(String result) {
        if (result == null || result.length() <= EVENT_RESULT_MAX_CHARS) {
            return result;
        }
        return result.substring(0, EVENT_RESULT_MAX_CHARS) + "\n... [" + (result.length() - EVENT_RESULT_MAX_CHARS)
                + " chars omitted]";
    }

    // ===== 대화 =====

    private static void append(Run run, LlmMessage message) {
        run.conversation().add(message);
        run.recorder().message(message);
    }

    private void recordGeneration(Run run, String generationId, LlmResponse response, int round,
                                  GenerationInput input) {
        var usage = response.getUsage();
        List<String> called = response.hasToolCalls() ? response.getToolCalls().stream().map(ToolCall::getName).toList()
                : List.of();
        run.recorder().generation(new WorkflowRecorder.Generation(generationId, modelName(),
                usage == null ? null : usage.getInputTokens(), usage == null ? null : usage.getOutputTokens(),
                usage == null ? null : usage.getTotalTokens(), response.getContent(), null, round, input, called));
    }

    // 턴이 어떻게 끝났는지 — 사람에게 간 문장은 일반 문장이라 까닭을 읽을 자리가 이것뿐이다. 던지지 않는 recorder 에 한 번 쓴다.
    private void recordTurnEnd(Run run, Turn turn, Result result) {
        Map<String, Object> diagnosis = new LinkedHashMap<>();
        diagnosis.put("status", result.status().name());
        diagnosis.put("rounds", turn.rounds);
        diagnosis.put("maxIterations", maxIterations);
        diagnosis.put("toolCalls", new TreeMap<>(turn.toolCounts));
        if (turn.diagnosis != null) {
            diagnosis.put("reason", turn.diagnosis);
        }
        if (result.lastInputTokens() != null || turn.lastInputTokens > 0) {
            diagnosis.put("lastInputTokens", turn.lastInputTokens);
        }
        run.recorder().turnEnd(diagnosis);
    }

    private String modelName() {
        LlmClient client = clientOrNull();
        return client == null || client.getLlmConfig() == null ? null : client.getLlmConfig().getModelName();
    }

    private String providerName() {
        LlmClient client = clientOrNull();
        return client == null || client.getLlmConfig() == null ? null : client.getLlmConfig().getModelType();
    }

    // 실패를 적는 자리에서 부른다 — client 를 얻는 일 자체가 실패의 원인일 수 있다(자격 없음).
    private LlmClient clientOrNull() {
        try {
            return llm.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ===== 합류 =====

    /** 우편함의 말을 대화에 user 메시지로 싣는다. 실은 말이 있으면 true. */
    private boolean joinWaiting(Run run) {
        List<UserInbox.Word> taken = run.inbox().drain();
        for (UserInbox.Word word : taken) {
            append(run, LlmMessage.user(word.toModel()));
            run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(),
                    new Entry.UserMessage(newId("user"), word.text(), true, null, word.attachments())));
        }
        return !taken.isEmpty();
    }

    // ===== 압축 =====

    /**
     * 첫 LLM 호출 전 — 이어받은 대화(이번 턴의 말 앞까지)가 압축 임계를 넘으면 앞 턴들을 턴 경계로 접는다. 이번 턴의 말은 접지 않고
     * 그 뒤에 그대로 둔다.
     */
    private void compactAtTurnStart(Run run) {
        if (compactor == null || budgetTokens <= 0) {
            return;
        }
        List<LlmMessage> messages = run.conversation();
        int question = 0;
        while (question < messages.size() && "user".equals(messages.get(messages.size() - 1 - question).getRole())) {
            question++;
        }
        List<LlmMessage> carried = new ArrayList<>(messages.subList(0, messages.size() - question));
        if (carried.isEmpty()) {
            return;
        }
        Integer measured = run.carriedInputTokens();
        int inputTokens = measured != null ? measured : Math.max(1, ConversationTurns.estimateChars(carried) / 3);
        if (inputTokens < budgetTokens) {
            return;
        }
        try (LlmAbortScope.Binding bound = LlmAbortScope.bind(run.control().abortScope())) {
            // 턴 경계로 접는다 — [요약, ack] + 최근 턴들. 도는 턴 안의 교환을 접는 mid-turn 꼴은 앞 턴의 답에서 tail 이 끊겨 최근
            // 턴까지 모두 접는다.
            if (takeFoldedAhead(run, inputTokens)) {
                return;
            }
            List<LlmMessage> compacted = compactor.compact(carried, budgetTokens, carry(run));
            if (compacted == carried || compacted == null || compacted.size() < 2) {
                return;
            }
            List<LlmMessage> asked = new ArrayList<>(messages.subList(carried.size(), messages.size()));
            int before = messages.size();
            messages.clear();
            messages.addAll(compacted);
            messages.addAll(asked);
            run.recorder().compaction(compacted.get(0), compacted.get(1), compacted.size() - 2 + asked.size());
            run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(),
                    new Entry.Compaction(newId("compact"), before, messages.size(),
                            ContextCompactor.summaryOf(compacted))));
            log.info("turn-start compact — {}msg → {}msg (inputTokens={} ({}), budget={})", before, messages.size(),
                    inputTokens, measured != null ? "measured" : "estimated from chars", budgetTokens);
        } catch (RuntimeException e) {
            // 압축은 보조다 — 실패가 턴을 깨지 않는다.
            log.warn("turn-start compact 실패 (무시): {}", e.toString());
        }
    }

    private static ContextCompactor.Carry carry(Run run) {
        return (folded, kept) -> run.toolbox().carriedLine(folded, kept) + "\n" + run.carry().text(folded, kept);
    }

    private void foldAhead(Run run, int inputTokens, UnaryOperator<List<LlmMessage>> fold) {
        if (run.ahead() != null && compactor != null && budgetTokens > 0
                && inputTokens >= budgetTokens * FoldAhead.START_RATIO) {
            run.ahead().start(run.conversation(), fold);
        }
    }

    private boolean takeFoldedAhead(Run run, int inputTokens) {
        List<LlmMessage> messages = run.conversation();
        List<LlmMessage> compacted = run.ahead() == null ? null
                : run.ahead().take(messages, run.control().abortScope());
        if (compacted == null) {
            return false;
        }
        int before = messages.size();
        messages.clear();
        messages.addAll(compacted);
        // 턴이 끝날 때 접은 것은 요약 뒤에 ack 가 서고, 턴 도중에 접은 것은 서지 않는다.
        if (compacted.size() > 1 && ContextCompactor.SUMMARY_ACK.equals(compacted.get(1).getContent())) {
            run.recorder().compaction(compacted.get(0), compacted.get(1), compacted.size() - 2);
        } else {
            run.recorder().compaction(compacted.get(0), compacted.size() - 1);
        }
        run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(),
                new Entry.Compaction(newId("compact"), before, compacted.size(), ContextCompactor.summaryOf(compacted))));
        log.info("compact folded ahead — {}msg → {}msg (inputTokens={}, budget={})", before, compacted.size(),
                inputTokens, budgetTokens);
        return true;
    }

    /** 압축이 반영되면 true. 접을 이전 컨텍스트가 없거나 요약이 실패하면 false 이고 대화는 그대로다. */
    private boolean compact(Run run, int lastInputTokens, CompactTrigger.Cause cause) {
        if (compactor == null || budgetTokens <= 0) {
            return false;
        }
        List<LlmMessage> messages = run.conversation();
        try (LlmAbortScope.Binding bound = LlmAbortScope.bind(run.control().abortScope())) {
            if (takeFoldedAhead(run, lastInputTokens)) {
                return true;
            }
            List<LlmMessage> compacted = compactor.compactMidTurn(messages, budgetTokens,
                    cause == CompactTrigger.Cause.INPUT_OVER_BUDGET, carry(run));
            if (compacted == messages || compacted == null || compacted.isEmpty()) {
                return false;
            }
            List<LlmMessage> before = List.copyOf(messages);
            messages.clear();
            messages.addAll(compacted);
            run.recorder().compaction(compacted.get(0), compacted.size() - 1);
            run.sink().emit(new OrchestratorEvent.EntryCompleted(run.control().workflowId(),
                    new Entry.Compaction(newId("compact"), before.size(), compacted.size(),
                            ContextCompactor.summaryOf(compacted))));
            log.info("mid-turn compact — {}msg → {}msg ({}, lastInputTokens={}, budget={})", before.size(),
                    compacted.size(), cause, lastInputTokens, budgetTokens);
            return true;
        } catch (RuntimeException e) {
            // 압축은 보조다 — 실패가 턴을 깨지 않는다.
            log.warn("mid-turn compact 실패 (무시): {}", e.toString());
            return false;
        }
    }

    // ===== 실패 =====

    // 실패는 한 줄로 남긴다 — 어느 provider 가 왜. 예외의 message(provider 의 응답 본문)는 로그에만 간다.
    private Result fail(Run run, Throwable cause) {
        String workflowId = run.control().workflowId();
        Entry.Failure failure = TurnFailures.llm(providerName(), cause);
        run.sink().emit(new OrchestratorEvent.EntryCompleted(workflowId, failure));
        log.warn("workflow {} failed: {}", workflowId, cause.toString());
        return Result.llmFailed(TurnFailures.line(failure), cause);
    }

    private static Throwable unwrap(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException || t instanceof java.util.concurrent.ExecutionException)
                && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    private static String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
