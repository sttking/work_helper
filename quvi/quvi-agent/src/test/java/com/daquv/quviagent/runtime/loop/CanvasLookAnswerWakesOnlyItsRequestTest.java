package com.daquv.quviagent.runtime.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.event.Entry;

/**
 * invariant — 화면이 보낸 답은 같은 요청 id 를 기다리는 그 턴의 호출만 깨운다. 다른 요청의 답, 이미 답을 받은 요청의 답, 더 기다리지
 * 않는 요청의 답은 아무것도 깨우지 않고, 끝난 요청은 자리에 남지 않는다. 입력창에 친 말은 질문을 열어 둔 채 풀 뿐 화면 요청은 건드리지 않는다.
 * 다른 턴과 다른 사람의 답은 세션이 거른다 — 지금 도는 턴의 제어에만, 그 턴을 일으킨 사람의 답만 닿는다.
 *
 * Rule: CW-C20
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class CanvasLookAnswerWakesOnlyItsRequestTest {

    private static Entry.CanvasLook look(String id) {
        return new Entry.CanvasLook(id, Entry.CanvasLook.LOOK, null, List.of(), 1_000L);
    }

    private static CompletableFuture<String> waitFor(WorkflowControl control, String id, long waitMs) throws Exception {
        CompletableFuture<String> result = CompletableFuture.supplyAsync(() -> control.awaitScreen(look(id), waitMs));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!control.isWaitingFor(id) && !result.isDone() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        return result;
    }

    @Test
    void anAnswerForAnotherRequestWakesNothing() throws Exception {
        WorkflowControl control = new WorkflowControl("wf-1", e -> { });
        CompletableFuture<String> waiting = waitFor(control, "look-a", 300);

        assertThat(control.answer("look-b", Answer.ofText("{}"))).isFalse();

        assertThat(waiting.get()).as("nothing woke it, so the wait ran out").isNull();
        assertThat(control.isWaitingFor("look-a")).isFalse();
        assertThat(control.answer("look-a", Answer.ofText("{}"))).as("no longer waited for").isFalse();
    }

    @Test
    void itsOwnAnswerWakesItOnce() throws Exception {
        WorkflowControl control = new WorkflowControl("wf-1", e -> { });
        CompletableFuture<String> waiting = waitFor(control, "look-a", 10_000);

        assertThat(control.answer("look-a", Answer.ofText("{\"ok\":true}"))).isTrue();
        assertThat(waiting.get()).isEqualTo("{\"ok\":true}");
        assertThat(control.answer("look-a", Answer.ofText("{}"))).as("already answered").isFalse();
        assertThat(control.isWaitingFor("look-a")).isFalse();
    }

    @Test
    void typedTextReleasesNoScreenRequestOnlyItsIdDoes() throws Exception {
        WorkflowControl control = new WorkflowControl("wf-1", e -> { });
        CompletableFuture<String> waiting = waitFor(control, "look-a", 10_000);

        control.leaveOpen();
        assertThat(control.isWaitingFor("look-a")).isTrue();

        assertThat(control.answer("look-a", Answer.ofCard("{\"ok\":true}", List.of()))).isTrue();
        assertThat(waiting.get()).isEqualTo("{\"ok\":true}");
    }

    @Test
    void anotherTurnsControlDoesNotHoldTheRequest() throws Exception {
        WorkflowControl turn = new WorkflowControl("wf-1", e -> { });
        WorkflowControl other = new WorkflowControl("wf-2", e -> { });
        CompletableFuture<String> waiting = waitFor(turn, "look-a", 300);

        assertThat(other.answer("look-a", Answer.ofText("{}"))).isFalse();
        assertThat(waiting.get()).isNull();
    }
}
