package com.daquv.quviagent.runtime.loop;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.PersonWait;
import com.daquv.quviagent.support.ThreadContextSnapshot;

/**
 * 도구 호출 하나를 별도 스레드에서 돌리고 루프 스레드가 기다리며 지킨다 — 도는 동안 일정 간격으로 {@link OrchestratorEvent.ToolProgress}
 * 를 내고, 사람이 끊거나 제한 시간에 닿으면 기다림을 끝내 모델에게 그 사실을 도구 결과로 준다.
 *
 * <p>계약: 끊는다는 것은 이 agent 가 기다림을 끝내고 도구 스레드를 interrupt 해 요청을 놓는다는 뜻이다. 도구 서버가 하던 일을
 * 멈추는지는 서버의 몫이다. 결과는 먼저 정해진 쪽이 이긴다 — 끊는 것과 자연스러운 끝이 겹치면 하나만 쓰인다.
 */
public final class ToolSupervisor {

    public enum Stop {
        PERSON("person"), TIMEOUT("timeout");

        private final String reason;

        Stop(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /** @param stop 끊겨서 끝났으면 그 까닭, 아니면 null. 취소로 풀린 것은 끊김이 아니라 중지이므로 null 이다 */
    public record Outcome(String result, Stop stop) {
    }

    /**
     * @param timeout          호출 하나의 제한 시간 — 사람의 답을 기다린 시간은 세지 않는다. 0 이하면 제한이 없다
     * @param progressInterval 도는 동안 신호를 내는 간격
     */
    public record Limits(Duration timeout, Duration progressInterval) {

        public static final Limits DEFAULT = new Limits(Duration.ofMinutes(10), Duration.ofSeconds(5));

        public Limits {
            if (timeout == null || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout 은 0 이상이다: " + timeout);
            }
            if (progressInterval == null || progressInterval.isZero() || progressInterval.isNegative()) {
                throw new IllegalArgumentException("progressInterval 은 양수다: " + progressInterval);
            }
        }
    }

    private final Limits limits;

    public ToolSupervisor(Limits limits) {
        this.limits = limits;
    }

    /** {@code dispatch} 를 도구 스레드에서 돌리고 끝날 때까지 기다린다. 던지지 않는다. */
    public Outcome run(WorkflowControl control, EventSink sink, ToolCall call, Supplier<String> dispatch) {
        return run(control, sink, call, Duration.ZERO, dispatch);
    }

    /** @param waits 도구가 스스로 정한 기한 — 제한 시간이 이보다 짧으면 이것이 선다({@code ToolHandler#waits}) */
    public Outcome run(WorkflowControl control, EventSink sink, ToolCall call, Duration waits, Supplier<String> dispatch) {
        CompletableFuture<Outcome> done = new CompletableFuture<>();
        ThreadContextSnapshot context = ThreadContextSnapshot.capture();
        PersonWait person = PersonWait.inCurrent();
        Thread worker = new Thread(() -> {
            try (ThreadContextSnapshot.Binding bound = context.bind(); ThreadContextSnapshot.Binding own = person.bind()) {
                done.complete(new Outcome(dispatch.get(), null));
            } catch (RuntimeException | Error e) {
                done.complete(new Outcome(ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                        "The tool failed: " + e.getMessage()), null));
            }
        }, "nativeloop-tool");
        worker.setDaemon(true);
        control.trackTool(call.getId(), () -> done.complete(stopped(Stop.PERSON, call, 0, person.waiting())));
        long startNanos = System.nanoTime();
        long timeoutNanos = limits.timeout().isZero() ? 0 : Math.max(limits.timeout().toNanos(), waits.toNanos());
        try {
            worker.start();
            while (true) {
                long counted = System.nanoTime() - startNanos - person.nanos();
                long waitNanos = limits.progressInterval().toNanos();
                if (timeoutNanos > 0) {
                    waitNanos = Math.min(waitNanos, Math.max(timeoutNanos - counted, 0));
                }
                try {
                    return done.get(waitNanos, TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    long elapsed = System.nanoTime() - startNanos;
                    if (timeoutNanos > 0 && elapsed - person.nanos() >= timeoutNanos) {
                        done.complete(stopped(Stop.TIMEOUT, call, TimeUnit.NANOSECONDS.toSeconds(timeoutNanos), false));
                        continue;
                    }
                    sink.emit(new OrchestratorEvent.ToolProgress(control.workflowId(), call.getId(),
                            TimeUnit.NANOSECONDS.toMillis(elapsed), Instant.now()));
                } catch (InterruptedException e) {
                    // 턴 취소가 루프 스레드를 깨웠다 — 도구 호출도 같이 놓는다. interrupt 표시는 루프가 취소를 알아볼 때까지 남긴다.
                    done.complete(new Outcome(ToolResponse.error(ToolResponse.INTERRUPTED,
                            control.stopCause().interrupted() + unanswered(person.waiting())), null));
                    Thread.currentThread().interrupt();
                    return done.getNow(null);
                } catch (ExecutionException e) {
                    return new Outcome(ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The tool failed."), null);
                }
            }
        } finally {
            control.untrackTool(call.getId());
            if (worker.isAlive()) {
                // 도구 스레드가 돌리는 일(서브에이전트 루프)은 스레드 interrupt 만으로 서지 않는다 — 놓인다고 알려 따라 서게 한다.
                control.abandonTool(call.getId());
                worker.interrupt();
            }
        }
    }

    // 멈춘 것을 거절로 전하지 않게 한다 — 카드나 질문이 선 채였으면 사람은 아무것도 정하지 않았다.
    private static String unanswered(boolean waiting) {
        return waiting ? " It was waiting for the person, who had neither approved nor rejected it nor given an answer."
                + " If its card led to a page, read the setting again before saying whether it was written." : "";
    }

    private static Outcome stopped(Stop stop, ToolCall call, long seconds, boolean waiting) {
        if (stop == Stop.PERSON) {
            return new Outcome(ToolResponse.error(ToolResponse.STOPPED_BY_PERSON,
                    "A person stopped this tool call (" + call.getName() + ") before it finished, so it has no result. "
                            + "Do not call it again with the same arguments unless asked — continue without it or ask the person."
                            + unanswered(waiting)),
                    Stop.PERSON);
        }
        return new Outcome(ToolResponse.error(ToolResponse.TOOL_TIMEOUT,
                "This tool call (" + call.getName() + ") was stopped after " + seconds
                        + " seconds because it reached the per-call time limit, so it has no result. "
                        + "Try narrower arguments or another approach."), Stop.TIMEOUT);
    }
}
