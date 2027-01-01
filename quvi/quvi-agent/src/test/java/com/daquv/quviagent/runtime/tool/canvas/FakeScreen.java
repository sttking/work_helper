package com.daquv.quviagent.runtime.tool.canvas;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.runtime.loop.WorkflowControl;

/** 턴의 이벤트를 받는 사람의 화면 — {@code canvasLook} 요청을 적고, {@code reply} 가 있으면 그 글로 곧장 답한다. */
final class FakeScreen {

    final List<Entry.CanvasLook> asked = new CopyOnWriteArrayList<>();
    final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    final WorkflowControl control = new WorkflowControl("wf-1", this::receive);
    /** 요청에 줄 답. null 을 돌려주거나 이것이 null 이면 답하지 않는다. */
    volatile Function<Entry.CanvasLook, String> reply;

    private void receive(OrchestratorEvent event) {
        events.add(event);
        if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.CanvasLook look) {
            asked.add(look);
            Function<Entry.CanvasLook, String> r = reply;
            String text = r == null ? null : r.apply(look);
            if (text != null) {
                control.answer(look.id(), Answer.ofText(text));
            }
        }
    }

    /** Canvas 에 열라고 온 것 — 화면이 탭을 부르는 이름으로. */
    List<String> opened() {
        return events.stream().filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Canvas)
                .map(e -> (Entry.Canvas) ((OrchestratorEvent.EntryCompleted) e).entry())
                .map(c -> c.answer() == null ? c.name() : CanvasScreen.ANSWER + c.name()).toList();
    }

    /** 끝난 것으로 다시 낸 요청 — 늦게 온 화면이 그 요청을 실행하지 않는다. */
    List<Entry.CanvasLook> closed() {
        return events.stream().filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.CanvasLook)
                .map(e -> (Entry.CanvasLook) ((OrchestratorEvent.EntryCompleted) e).entry()).toList();
    }
}
