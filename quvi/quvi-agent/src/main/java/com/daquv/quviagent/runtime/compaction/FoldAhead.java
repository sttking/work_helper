package com.daquv.quviagent.runtime.compaction;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.support.ThreadContextSnapshot;
import com.daquv.quviagent.workspace.WorkspaceImages;

/**
 * 압축 임계에 닿기 전에 대화의 앞부분을 뒤에서 미리 접어 두는 자리 — 대화 하나에 하나이고 한 번에 하나만 접는다. 접는 동안 턴은 계속
 * 돌고, 임계에 닿으면 {@link #take} 가 접은 만큼만 바꾼다. 그 뒤에 쌓인 메시지는 그대로 남는다.
 */
public final class FoldAhead {

    /** 압축 임계의 이 비율에 닿으면 미리 접기 시작한다. */
    public static final double START_RATIO = 0.8;

    private record Pending(List<LlmMessage> from, CompletableFuture<List<LlmMessage>> folded, LlmAbortScope scope) {
    }

    private Pending pending;
    private boolean closed;

    /** 이미 접는 중이거나 접어 둔 것이 있으면 아무 일도 하지 않는다. 실패한 것도 {@link #take} 까지 자리를 지켜 거듭 부르지 않는다. */
    public synchronized void start(List<LlmMessage> conversation, UnaryOperator<List<LlmMessage>> fold) {
        if (closed || pending != null) {
            return;
        }
        List<LlmMessage> from = List.copyOf(WorkspaceImages.strip(conversation));
        LlmAbortScope scope = new LlmAbortScope();
        CompletableFuture<List<LlmMessage>> folded = new CompletableFuture<>();
        ThreadContextSnapshot context;
        try (LlmAbortScope.Binding bound = LlmAbortScope.bind(scope)) {
            context = ThreadContextSnapshot.capture();
        }
        Thread worker = new Thread(() -> {
            try (ThreadContextSnapshot.Binding bound = context.bind()) {
                List<LlmMessage> result = fold.apply(from);
                folded.complete(result == from ? null : result);
            } finally {
                // 무엇으로 죽었든 기다리는 턴을 놓아 준다 — 이미 끝났으면 아무 일도 아니다.
                folded.complete(null);
            }
        }, "fold-ahead");
        worker.setDaemon(true);
        worker.start();
        pending = new Pending(from, folded, scope);
    }

    /**
     * 접어 둔 것으로 앞부분을 바꾼 대화. 아직 접는 중이면 남은 만큼만 기다린다. 접어 둔 것이 없거나, 실패했거나, 그사이 앞부분이
     * 달라졌으면(되돌린 턴, 다른 사람에게 보이는 기록) null 이고 호출자가 그 자리에서 접는다.
     *
     * @param turn 기다리는 턴의 취소 — 취소되면 기다림만 그치고 접는 일은 다음 턴에 남는다
     */
    public List<LlmMessage> take(List<LlmMessage> conversation, LlmAbortScope turn) {
        Pending p;
        synchronized (this) {
            p = pending;
        }
        if (p == null) {
            return null;
        }
        int size = p.from().size();
        if (conversation.size() < size || !WorkspaceImages.strip(conversation.subList(0, size)).equals(p.from())) {
            p.scope().abort();
            clear(p);
            return null;
        }
        CompletableFuture<List<LlmMessage>> wait = p.folded().copy();
        List<LlmMessage> folded;
        try (LlmAbortScope.Binding bound = turn.onAbort(() -> wait.cancel(false))) {
            folded = wait.join();
        } catch (CancellationException | CompletionException e) {
            return null;
        }
        clear(p);
        if (folded == null) {
            return null;
        }
        // 그림은 빼고 접었다 — 남긴 메시지는 지금 대화의 것을 쓰고, 접힌 구간의 그림은 요약 head 로 옮긴다. 턴이 바뀌었으면 지금 대화에
        // 앞 턴의 그림이 없어 되살아나지 않는다.
        int kept = keptTail(p.from(), folded);
        List<LlmMessage> out = new ArrayList<>(folded.subList(0, folded.size() - kept));
        if (!out.isEmpty()) {
            out.set(0, ContextCompactor.withImagesOf(out.get(0), conversation.subList(0, size - kept)));
        }
        out.addAll(conversation.subList(size - kept, conversation.size()));
        return out;
    }

    // 접은 결과의 끝에 원문 그대로 남은 메시지 수.
    private static int keptTail(List<LlmMessage> from, List<LlmMessage> folded) {
        int kept = 0;
        while (kept < from.size() && kept < folded.size()
                && from.get(from.size() - 1 - kept) == folded.get(folded.size() - 1 - kept)) {
            kept++;
        }
        return kept;
    }

    private synchronized void clear(Pending p) {
        if (pending == p) {
            pending = null;
        }
    }

    public synchronized void close() {
        closed = true;
        if (pending != null) {
            pending.scope().abort();
            pending = null;
        }
    }
}
