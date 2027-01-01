package com.daquv.quviagent.adapter.claude;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/** 세션의 이벤트를 모으는 구독자 — 모은 것을 한 줄씩 글로 읽는다. 턴의 id 는 매번 다르므로 처음 나온 차례대로 t1, t2 로 읽는다. */
final class Events implements Flow.Subscriber<OrchestratorEvent> {

    final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(OrchestratorEvent entry) {
        events.add(entry);
    }

    @Override
    public void onError(Throwable throwable) {
    }

    @Override
    public void onComplete() {
    }

    List<String> described() {
        List<String> turns = events.stream().map(OrchestratorEvent::workflowId).filter(id -> !id.isEmpty()).distinct().toList();
        return events.stream().map(Events::describe).map(line -> {
            String read = line;
            for (int i = 0; i < turns.size(); i++) {
                read = read.replace(turns.get(i) + ".", "").replace(turns.get(i), "t" + (i + 1));
            }
            return read;
        }).toList();
    }

    static String describe(OrchestratorEvent e) {
        if (e instanceof OrchestratorEvent.WorkflowStarted s) {
            return "turn.started " + s.workflowId();
        } else if (e instanceof OrchestratorEvent.WorkflowCompleted c) {
            return "turn.completed " + c.workflowId() + " " + c.status() + (c.error() == null ? "" : " error=" + c.error());
        } else if (e instanceof OrchestratorEvent.EntryStarted s) {
            return "item.started " + s.workflowId() + " " + entry(s.entry());
        } else if (e instanceof OrchestratorEvent.EntryCompleted c) {
            return "item.completed " + c.workflowId() + " " + entry(c.entry());
        } else if (e instanceof OrchestratorEvent.MessageDelta d) {
            return "item.delta " + d.workflowId() + " " + d.messageId() + " '" + d.delta() + "'";
        } else if (e instanceof OrchestratorEvent.Usage u) {
            return "usage " + u.workflowId() + " " + u.inputTokens() + "/" + u.outputTokens() + "/" + u.totalTokens();
        } else if (e instanceof OrchestratorEvent.Limit l) {
            return "limit " + l.workflowId() + " " + l.kind() + " retryable=" + l.retryable() + " resetAt=" + l.resetAt();
        } else if (e instanceof OrchestratorEvent.Notice n) {
            return "notice " + n.workflowId() + " " + n.level() + " '" + n.message() + "'";
        } else if (e instanceof OrchestratorEvent.UntakenChanged u) {
            return "untaken.changed " + u.workflowId();
        }
        return e.toString();
    }

    private static String entry(Entry entry) {
        if (entry instanceof Entry.AgentMessage m) {
            return "agentMessage " + m.id() + " '" + m.text() + "'";
        } else if (entry instanceof Entry.ToolCall c) {
            return "toolCall " + c.id() + " " + c.name() + " " + c.state() + (c.result() == null ? "" : " '" + c.result() + "'")
                    + (c.parentId() == null ? "" : " parent=" + c.parentId());
        } else if (entry instanceof Entry.Question q) {
            return "question " + q.id() + " '" + q.prompt() + "' " + q.options() + (q.async() ? " async" : "");
        } else if (entry instanceof Entry.UserMessage u) {
            return "userMessage " + u.id() + " joined=" + u.joined() + " '" + u.text() + "'";
        } else if (entry instanceof Entry.Compaction c) {
            return "compaction " + c.id() + " '" + c.summary() + "'";
        } else if (entry instanceof Entry.Plan p) {
            return "plan " + p.id() + " " + p.todos().stream().map(t -> t.content() + "=" + t.status()).toList();
        } else if (entry instanceof Entry.Task t) {
            return "task " + t.id() + " '" + t.title() + "' " + t.state() + " parent=" + t.parentId()
                    + (t.kind() == null ? "" : " " + t.kind());
        }
        return entry.toString();
    }
}
