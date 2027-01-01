package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.Toolbox;

/**
 * Purpose: invariant — 한 턴이 창 초과를 접어 다시 받는 횟수는 운영자가 고르는 값이다. 0 이면 접지 않고 실패로 끝나고, 1 이상이면 접어서
 * 이어 간다. 기본(5)은 quvi 의 운영 기본값이다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: AGH-I36
 */
class ToolLoopOverflowRecoveryTest {

    private final ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1_000));
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final AtomicInteger summaries = new AtomicInteger();
    private final ContextCompactor compactor = new ContextCompactor(older -> {
        summaries.incrementAndGet();
        return "folded";
    });

    // 지시 하나와 도구 교환 셋 — 최근 두 교환을 남기고 앞을 접을 수 있다.
    private static List<LlmMessage> longTurn() {
        List<LlmMessage> messages = new ArrayList<>(List.of(LlmMessage.user("question")));
        for (int i = 1; i <= 3; i++) {
            messages.add(LlmMessage.assistantWithToolCalls(List.of(
                    ToolCall.builder().id("c" + i).name("LookUp").arguments(Map.of("q", i)).build())));
            messages.add(LlmMessage.toolResult("c" + i, "result " + i));
        }
        return messages;
    }

    private ToolLoop.Result run(int maxOverflowRecoveries) {
        llm.then(req -> {
            throw new ContextOverflowException("window exceeded");
        }).thenText("answer after folding");
        ToolLoop loop = new ToolLoop(() -> llm, compactor, 1_000, 24, null, ToolSupervisor.Limits.DEFAULT, null,
                RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT, maxOverflowRecoveries);
        WorkflowControl control = new WorkflowControl("wf-overflow", events::add);
        control.attach();
        try {
            return loop.run(new ToolLoop.Run("system", longTurn(), new Toolbox(List.of(), List.of()),
                    new SteerMailbox(), control, events::add, null, null, "en", null));
        } finally {
            control.detach();
        }
    }

    @Test
    @DisplayName("창 초과 복구 횟수가 0 이면 접지 않고 실패로 끝난다")
    void zeroRecoveriesEndTheTurnOnTheFirstOverflow() {
        ToolLoop.Result result = run(0);

        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(summaries.get()).isZero();
    }

    @Test
    @DisplayName("1 번 이상 허용하면 앞을 접어 다시 받고 이어 간다")
    void anAllowedRecoveryFoldsAndGoesOn() {
        ToolLoop.Result result = run(1);

        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(summaries.get()).isEqualTo(1);
    }
}
