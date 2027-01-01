package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;

/**
 * 할 말이 없다는 에이전트의 표시({@link NoReplyMark})를 모든 턴에서 걷어낸다 — 쓰지도 내보내지도 않는다. 조각으로 오는 동안은 표시가 될 수
 * 있는 줄만 붙들고, 달라지는 순간 낸다.
 *
 * <p>계약: 표시만 있는 줄 말고는 아무것도 잃지 않는다. 답이 표시뿐인 턴은, 소식이 열었고({@code opening} 이 첫 말이다) 사람의 말이 합류하지
 * 않았으면 말없이 끝나고, 아니면 {@code instead} 가 그 자리에 설 글을 정한다 — 사람이 전할 것을 놓치지 않게.
 * {@link DbWorkflowLog} 의 락 안에서만 부른다.
 */
final class QuietEnding {

    /** 오는 중인 말 하나. */
    private static final class Coming {
        private OrchestratorEvent start;
        private final StringBuilder ready = new StringBuilder();
        private final StringBuilder line = new StringBuilder();
        private boolean lineShown;

        void add(String piece) {
            for (int i = 0; i < piece.length(); i++) {
                char c = piece.charAt(i);
                if (c == '\n') {
                    if (lineShown || !NoReplyMark.is(line.toString())) {
                        ready.append(line).append(c);
                    }
                    line.setLength(0);
                    lineShown = false;
                    continue;
                }
                line.append(c);
                if (lineShown || !NoReplyMark.mayBecome(line.toString())) {
                    ready.append(line);
                    line.setLength(0);
                    lineShown = true;
                }
            }
        }

        void finish() {
            if (!NoReplyMark.is(line.toString())) {
                ready.append(line);
            }
            line.setLength(0);
        }

        /** 낼 수 있게 된 것 — 빈칸뿐인 동안은 말이 시작한 것도 내지 않는다. */
        List<OrchestratorEvent> take(String workflowId, String id) {
            if (ready.isEmpty() || start != null && ready.toString().isBlank()) {
                return List.of();
            }
            List<OrchestratorEvent> out = new ArrayList<>();
            if (start != null) {
                out.add(start);
                start = null;
            }
            out.add(new OrchestratorEvent.MessageDelta(workflowId, id, ready.toString()));
            ready.setLength(0);
            return out;
        }
    }

    private final String opening;
    private final Function<List<String>, String> instead;
    // 이 턴에 온 말들 — 사람의 말도, 앱이 실은 것도 든다.
    private final List<String> words = new ArrayList<>();
    private final Map<String, Coming> coming = new LinkedHashMap<>();
    private final Set<String> begunShown = new HashSet<>();
    // 시작은 내보냈는데 표시뿐이던 말 — 턴이 끝날 때 빈 채로 닫는다.
    private final Set<String> empty = new LinkedHashSet<>();
    private boolean opened;
    private boolean off;
    // 표시뿐이던 마지막 말의 id — 그 뒤에 한 말이 없을 때만 뜻이 있다.
    private String marked;
    private boolean spoke;

    /**
     * @param opening 이 말로 열린 턴이면 말없이 끝날 수 있다. 그럴 수 없으면 null
     * @param instead 말없이 끝날 수 없는 턴의 답이 표시뿐일 때, 그 턴에 온 말들로 그 자리에 설 글을 정한다. 세울 것이 없으면 null
     */
    QuietEnding(String opening, Function<List<String>, String> instead) {
        this.opening = opening == null ? null : opening.strip();
        this.instead = instead;
        this.off = opening == null;
    }

    /** @return 지금 쓰고 내보낼 사건, 차례대로. 붙들었거나 버렸으면 비어 있다 */
    List<OrchestratorEvent> pass(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.UserMessage said) {
            return said(event, said);
        }
        if (event instanceof OrchestratorEvent.WorkflowCompleted end) {
            return ended(end);
        }
        if (event instanceof OrchestratorEvent.EntryStarted begun && begun.entry() instanceof Entry.AgentMessage m) {
            Coming of = coming.computeIfAbsent(m.id(), id -> new Coming());
            of.start = new OrchestratorEvent.EntryStarted(begun.workflowId(), new Entry.AgentMessage(m.id(), ""));
            of.add(m.text() == null ? "" : m.text());
            if (off) {
                // 말없이 끝날 수 없는 턴이다 — 답이 시작한 것은 늦추지 않는다.
                OrchestratorEvent start = of.start;
                of.start = null;
                begunShown.add(m.id());
                List<OrchestratorEvent> out = new ArrayList<>(List.of(start));
                out.addAll(shown(of.take(begun.workflowId(), m.id())));
                return out;
            }
            return shown(of.take(begun.workflowId(), m.id()));
        }
        if (event instanceof OrchestratorEvent.MessageDelta delta) {
            Coming of = coming.computeIfAbsent(delta.messageId(), id -> new Coming());
            of.add(delta.delta() == null ? "" : delta.delta());
            return shown(of.take(delta.workflowId(), delta.messageId()));
        }
        if (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.AgentMessage m) {
            return completed(event, done.workflowId(), m);
        }
        if (marked != null && !spoke && event instanceof OrchestratorEvent.EntryCompleted done
                && done.entry() instanceof Entry.FollowUps) {
            return List.of();
        }
        return List.of(event);
    }

    /** 받았는데 아직 내지 않은 것이 있는가 — 붙든 글이나, 턴의 끝을 바꿀 표시. 있으면 기록이 받은 데까지 왔다고 말할 수 없다. */
    boolean holds() {
        return marked != null && !spoke
                || coming.values().stream().anyMatch(of -> of.start != null || !of.ready.isEmpty() || !of.line.isEmpty() && !of.lineShown);
    }

    /** 턴이 표시만 남기고 온전히 끝났다. */
    private boolean quiet(OrchestratorEvent.WorkflowCompleted end) {
        return !off && marked != null && !spoke && end.status() == WorkflowStatus.COMPLETED;
    }

    private List<OrchestratorEvent> said(OrchestratorEvent event, Entry.UserMessage said) {
        words.add(said.text() == null ? "" : said.text());
        if (!off && !opened && !said.joined() && opening.equals(said.text() == null ? "" : said.text().strip())) {
            opened = true;
            return List.of(event);
        }
        off = true;
        // 앞에 한 말은 지금 합류한 말의 답이 아니다.
        spoke = false;
        return List.of(event);
    }

    private List<OrchestratorEvent> completed(OrchestratorEvent event, String workflowId, Entry.AgentMessage m) {
        Coming of = coming.remove(m.id());
        String text = NoReplyMark.without(m.text());
        boolean cut = text != null && !text.equals(m.text());
        if (cut && text.isEmpty()) {
            marked = m.id();
            if (begunShown.contains(m.id())) {
                empty.add(m.id());
            }
            return List.of();
        }
        spoke |= text != null && !text.isBlank();
        List<OrchestratorEvent> out = new ArrayList<>(of == null ? List.of() : rest(of, workflowId, m.id()));
        if (of != null && of.start != null) {
            out.add(of.start);
        }
        out.add(cut ? new OrchestratorEvent.EntryCompleted(workflowId, new Entry.AgentMessage(m.id(), text)) : event);
        return out;
    }

    private List<OrchestratorEvent> ended(OrchestratorEvent.WorkflowCompleted end) {
        List<OrchestratorEvent> out = new ArrayList<>();
        coming.forEach((id, of) -> out.addAll(rest(of, end.workflowId(), id)));
        coming.clear();
        spoke |= !out.isEmpty();
        String answer = off && marked != null && !spoke && end.status() == WorkflowStatus.COMPLETED
                ? instead.apply(List.copyOf(words)) : null;
        if (answer != null) {
            empty.remove(marked);
        }
        for (String id : empty) {
            out.add(new OrchestratorEvent.EntryCompleted(end.workflowId(), new Entry.AgentMessage(id, "")));
        }
        if (answer != null) {
            out.add(new OrchestratorEvent.EntryCompleted(end.workflowId(), new Entry.AgentMessage(marked, answer)));
        }
        out.add(quiet(end) ? end.endedQuietly() : end);
        return out;
    }

    private List<OrchestratorEvent> shown(List<OrchestratorEvent> out) {
        spoke |= !out.isEmpty();
        return out;
    }

    private static List<OrchestratorEvent> rest(Coming of, String workflowId, String id) {
        of.finish();
        return of.take(workflowId, id);
    }
}
