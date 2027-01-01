package com.daquv.quviagent.trigger;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/**
 * {@code ReadTurns} 가 턴 하나에서 내놓는 것 — 그 턴의 사람에게 보이던 질문·되물음과 답·같은 대화의 앞선 질문·답의 끝·그 턴이 돌린 SQL
 * 과 성공 여부·행 수.
 *
 * <p>불변식: 결과 행은 싣지 않는다 — 행은 그 턴의 사람의 Access Rule·Masking 으로 나온 것이라, 읽는 사람에게 옮기면 그 규칙을 넘는다.
 * 도구 결과의 글도 싣지 않고 행 수만 읽는다.
 */
final class TurnReading {

    static final int ANSWER_TAIL_CHARS = 1_500;
    static final int EARLIER_QUESTIONS = 3;
    private static final Pattern ROW_COUNT = Pattern.compile("\"rowCount\"\\s*:\\s*(\\d{1,9})");

    private TurnReading() {
    }

    /** @param entries 그 턴의 사람에게 보이는 그 대화의 말·Node, 오래된 것부터 */
    static Map<String, Object> read(PersonTurn turn, List<StoredEntry> entries, ZoneId zone) {
        List<String> earlier = new ArrayList<>();
        List<StoredEntry> mine = new ArrayList<>();
        Set<String> seenTurns = new LinkedHashSet<>();
        for (StoredEntry e : entries) {
            if (turn.workflowId().equals(e.workflowId())) {
                if (!e.retracted()) {
                    mine.add(e);
                }
                continue;
            }
            // 앞선 턴의 질문 — 이 턴보다 앞에 나온, 물러나지 않은 턴을 연 말.
            if (mine.isEmpty() && !e.retracted() && e.workflowId() != null && e.entry() instanceof Entry.UserMessage m
                    && !m.joined() && seenTurns.add(e.workflowId())) {
                earlier.add(m.text());
            }
        }
        String question = null;
        List<Map<String, Object>> clarifications = new ArrayList<>();
        Entry.Question open = null;
        String answer = null;
        Map<String, Map<String, Object>> statements = new LinkedHashMap<>();
        for (StoredEntry stored : mine) {
            Entry e = stored.entry();
            if (e instanceof Entry.UserMessage m) {
                if (question == null && !m.joined()) {
                    question = m.text();
                } else if (open != null) {
                    // 카드 대신 입력창에 친 말로 답한 되물음 — 그 말이 답이다.
                    clarifications.add(clarification(open.prompt(), m.text()));
                    open = null;
                }
            } else if (e instanceof Entry.Question q) {
                if (q.answer() != null && !q.answer().isBlank()) {
                    clarifications.add(clarification(q.prompt(), q.answer().strip()));
                } else {
                    open = q;
                }
            } else if (e instanceof Entry.AgentMessage m) {
                answer = AnswerBubbles.joined(m.text());
            } else if (e instanceof Entry.ToolCall call) {
                sqlOf(call, statements);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workflowId", turn.workflowId());
        out.put("sessionId", turn.sessionId());
        out.put("person", turn.userId());
        out.put("universeId", turn.universeId());
        out.put("status", turn.status());
        out.put("endedAt", turn.endedAt().atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime()
                .toString());
        out.put("question", question);
        out.put("clarifications", clarifications);
        out.put("earlierQuestions", earlier.subList(Math.max(0, earlier.size() - EARLIER_QUESTIONS), earlier.size()));
        if (answer != null && answer.length() > ANSWER_TAIL_CHARS) {
            out.put("answer", answer.substring(answer.length() - ANSWER_TAIL_CHARS));
            out.put("answerTruncated", true);
        } else {
            out.put("answer", answer);
        }
        out.put("sql", new ArrayList<>(statements.values()));
        out.put("analysisIntent", turn.analysisIntent());
        out.put("starterRating", turn.starterRating());
        return out;
    }

    // 결과 표의 SQL(맡긴 질문이 쓴 것)과 SQL 을 받는 도구를 직접 부른 시도. 같은 표가 두 번 나온다 — 맡긴 질문을 거둔 호출과 한 쪽을 더 읽은 호출이
    // 앞의 표를 다시 싣는다.
    private static void sqlOf(Entry.ToolCall call, Map<String, Map<String, Object>> statements) {
        for (Entry.ResultTable t : call.tables()) {
            if (t.sql() != null && !t.sql().isBlank()) {
                statements.putIfAbsent("table:" + t.workflowId() + "#" + t.index(),
                        statement(t.sql(), !t.failed(), t.failed() ? null : t.rowCount()));
            }
        }
        // 문장은 도구가 SQL 로 밝힌 인자의 값이다 — 어느 서버의 어느 도구든 같다.
        String sql = call.sql();
        if (sql == null || sql.isBlank()) {
            return;
        }
        boolean succeeded = "completed".equals(call.state()) && call.errorCode() == null && call.stopReason() == null;
        statements.putIfAbsent("call:" + call.id(), statement(sql, succeeded, succeeded ? rowCountOf(call.result())
                : null));
    }

    private static Map<String, Object> statement(String sql, boolean succeeded, Integer rowCount) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("sql", sql);
        s.put("succeeded", succeeded);
        s.put("rowCount", rowCount);
        return s;
    }

    // 결과 글의 행 수 — 릴레이가 상한에서 자른 글도 앞머리의 rowCount 는 남는다. 못 찾으면 null(모른다).
    private static Integer rowCountOf(String result) {
        if (result == null) {
            return null;
        }
        Matcher m = ROW_COUNT.matcher(result);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static Map<String, Object> clarification(String question, String answer) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("question", question);
        c.put("answer", answer);
        return c;
    }
}
