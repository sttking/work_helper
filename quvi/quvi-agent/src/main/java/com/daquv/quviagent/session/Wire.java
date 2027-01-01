package com.daquv.quviagent.session;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.Events;
import com.daquv.quviagent.contract.Entries;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.store.FeedEvent;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 어댑터의 정규화 사건·말·Node 를 계약의 wire JSON 으로 옮긴다.
 *
 * <p>계약: 도구 호출의 결과 본문은 싣지 않는다 — 이름·상태·길이, 자른 인자, 결과 표의 머리(열·행 수·조회 기준), 그리고 SQL 문장을
 * 받는다고 밝힌 인자로 직접 돌린 문장뿐이다. 표의 행은 펼칠 때 보는 사람의 신원으로 다시 읽는다. SQL 과 실패한 항목은 {@link SqlFloor}
 * 가 들이는 사람에게만 싣는다.
 * 질문의 보기는 {@code fields} 에 {@code {name}} 으로 싣는다.
 */
final class Wire {

    static final ObjectMapper MAPPER = JsonMappers.DEFAULT.copy()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private static final int INPUT_CHARS = 2_000;
    private static final Pattern SQL_LIKE = Pattern.compile(
            "(?is)^\\s*(with|select|insert|update|delete)\\b.*\\b(from|into|set|as)\\b.*");

    // 끊긴 턴의 이유 — 청소·재기동이 적은 값만 이 코드가 된다. 어댑터가 interrupted 와 함께 싣는 다른 글은 지금처럼 실패 글이다.
    private static final Set<String> CUT_OFF_REASONS = Set.of("owner_lost", "restarted");

    private Wire() {
    }

    private static boolean isCutOff(OrchestratorEvent.WorkflowCompleted done) {
        return done.status() == WorkflowStatus.INTERRUPTED
                && CUT_OFF_REASONS.contains(done.error());
    }

    /** 스트림 사건 하나. 계약에 옮길 것이 없으면 null. */
    static JsonNode event(FeedEvent fed) {
        return event(fed, null, false);
    }

    /**
     * @param authors  말·Node 에 작성자를 싣는 곳. null 이면 싣지 않는다
     * @param showsSql 받는 사람이 {@link SqlFloor} 를 넘는다
     */
    static JsonNode event(FeedEvent fed, Authors authors, boolean showsSql) {
        long seq = fed.seq();
        if (fed.state() != null) {
            return node(new Events.SessionUpdated(seq, "session.updated", fed.state(), null, null));
        }
        OrchestratorEvent e = fed.event();
        if (e instanceof OrchestratorEvent.WorkflowStarted started) {
            return node(new Events.WorkflowStarted(seq, "workflow.started", started.workflowId(), "person", null));
        } else if (e instanceof OrchestratorEvent.WorkflowCompleted done) {
            ErrorEnvelope error = done.error() == null ? null : isCutOff(done)
                    ? new ErrorEnvelope("workflow." + done.error(), "The turn was cut off: " + done.error(), true, null)
                    : new ErrorEnvelope("workflow.failed", done.error(), null, null);
            return node(new Events.WorkflowCompleted(seq, "workflow.completed", done.workflowId(),
                    done.status().wireName(), error, null, done.quiet() ? true : null));
        } else if (e instanceof OrchestratorEvent.EntryStarted started) {
            JsonNode entry = entry(started.entry(), false, workflowStatus(fed), authorOf(authors, started.entry()),
                    visibilityOf(fed), showsSql, fed.retracted(), fed.at());
            return entry == null ? null : isMessage(started.entry())
                    ? node(new Events.MessageStarted(seq, "message.started", started.workflowId(), entry))
                    : node(new Events.NodeStarted(seq, "node.started", started.workflowId(), entry));
        } else if (e instanceof OrchestratorEvent.EntryCompleted done) {
            JsonNode entry = entry(done.entry(), true, workflowStatus(fed), authorOf(authors, done.entry()),
                    visibilityOf(fed), showsSql, fed.retracted(), fed.at());
            return entry == null ? null : isMessage(done.entry())
                    ? node(new Events.MessageCompleted(seq, "message.completed", done.workflowId(), entry))
                    : node(new Events.NodeCompleted(seq, "node.completed", done.workflowId(), entry));
        } else if (e instanceof OrchestratorEvent.MessageDelta delta) {
            return node(new Events.MessageDelta(seq, "message.delta", delta.messageId(), delta.delta()));
        } else if (e instanceof OrchestratorEvent.MessagesRetracted cut) {
            return node(new Events.MessagesRetracted(seq, "messages.retracted", cut.entryId(), cut.workflowIds()));
        } else if (e instanceof OrchestratorEvent.Usage usage) {
            return node(new Events.Usage(seq, "usage", new Events.UsageContext((long) usage.inputTokens(), null)));
        } else if (e instanceof OrchestratorEvent.ToolProgress progress) {
            return node(new Events.ToolProgress(seq, "tool.progress", progress.workflowId(), progress.nodeId(),
                    progress.elapsedMillis(), progress.at().toEpochMilli(), progress.steps()));
        } else if (e instanceof OrchestratorEvent.Notice notice) {
            if ("debug".equals(notice.level())) {
                return null;
            }
            return node(new Events.NodeCompleted(seq, "node.completed", notice.workflowId(),
                    node(new Entries.Notice("notice", "notice-" + seq, notice.level(), "agent.notice",
                            notice.message(), visibilityOf(fed), null, null, null))));
        } else if (e instanceof OrchestratorEvent.Limit limit) {
            return node(new Events.NodeCompleted(seq, "node.completed", limit.workflowId(),
                    node(new Entries.Notice("notice", "limit-" + seq, "warn", "limit." + limit.kind().name().toLowerCase(),
                            limit.retryable() ? "The model provider is limiting requests; try again later."
                                    : "The model provider refused the request.", visibilityOf(fed), null, null, null))));
        }
        return null;
    }

    static Entries.VoiceTalk voiceTalk(Entry.VoiceTalk talk, Entries.Author author) {
        return new Entries.VoiceTalk("voiceTalk", talk.id(), talk.lines().stream()
                .map(l -> new Entries.VoiceLine(l.by(), l.text(), l.at())).toList(), author);
    }

    // 계약의 message.* 는 사람과 에이전트의 말이다 — 시스템의 말(notice)과 보이스와 나눈 말(voiceTalk)은 node.* 로 간다.
    private static boolean isMessage(Entry entry) {
        return entry instanceof Entry.AgentMessage || entry instanceof Entry.UserMessage;
    }

    /**
     * 말·Node 하나의 wire 모양. 계약에 없는 종류는 null.
     *
     * @param completed      끝났다 — 질문이면 {@code answered}
     * @param workflowStatus 속한 Workflow 의 상태 — 끝난 Workflow 의 답 없는 질문은 {@code stale}
     */
    static JsonNode entry(Entry entry, boolean completed, String workflowStatus) {
        return entry(entry, completed, workflowStatus, null);
    }

    static JsonNode entry(Entry entry, boolean completed, String workflowStatus, Entries.Author author) {
        return entry(entry, completed, workflowStatus, author, null, false);
    }

    /**
     * @param author     작성자. null 이면 싣지 않는다
     * @param visibility {@code requester} 면 싣는다. 아니면 null — 없으면 Session 전체에 보인다
     * @param showsSql   받는 사람이 {@link SqlFloor} 를 넘는다
     */
    static JsonNode entry(Entry entry, boolean completed, String workflowStatus, Entries.Author author,
                          String visibility, boolean showsSql) {
        return entry(entry, completed, workflowStatus, author, visibility, showsSql, false, null);
    }

    /**
     * @param retracted 질문 고치기로 물러난 말 — 말에만 싣는다(물러난 Node 는 읽기에 오지 않는다)
     * @param at        이 항목이 마지막으로 적힌 때(epoch millis) — 말과 정해진 쓰기 확인에만 싣는다. 모르면 null
     */
    static JsonNode entry(Entry entry, boolean completed, String workflowStatus, Entries.Author author,
                          String visibility, boolean showsSql, boolean retracted, Long at) {
        Boolean withdrawn = retracted ? Boolean.TRUE : null;
        if (entry instanceof Entry.AgentMessage m) {
            return node(new Entries.AgentMessage("agentMessage", m.id(), m.text(), null, author, visibility,
                    withdrawn, at));
        } else if (entry instanceof Entry.UserMessage m) {
            String origin = SubSessionMessages.originOf(m.text());
            return node(new Entries.UserMessage("userMessage", m.id(), m.text(), m.joined() ? Boolean.TRUE : null,
                    author, visibility, withdrawn, m.attachments().isEmpty() ? null : m.attachments().stream()
                            .map(a -> new Entries.Attachment(a.name(), a.sizeBytes())).toList(), at,
                    origin, SubSessionMessages.reportsIn(m.text()),
                    // 앱이 지은 소식의 표시는 에이전트에게만 하는 말이다 — 사람이 말한 것이 아니다.
                    m.spoken() == null || origin != null ? null : Boolean.TRUE));
        } else if (entry instanceof Entry.ToolCall c) {
            return node(new Entries.ToolCall("toolCall", c.id(), c.name(), null, null, toolState(c.state()),
                    c.startedAt() == null ? null : c.startedAt().toEpochMilli(), c.stopReason(), input(c, showsSql), null,
                    c.result() == null ? null : (long) c.result().length(), c.parentId(),
                    c.endedAt() == null ? null : c.endedAt().toEpochMilli(), c.errorCode(), author, visibility,
                    tables(c.tables(), visibility, showsSql), showsSql ? executedSql(c) : null,
                    c.screen() == null ? null : new Entries.Screen(c.screen(), c.arguments()), c.resultKept()));
        } else if (entry instanceof Entry.Question q) {
            String state = q.async() ? q.answer() == null ? "open" : "answered"
                    : completed ? "answered" : "running".equals(workflowStatus) ? "open" : "stale";
            List<JsonNode> fields = q.options().stream().map(o -> (JsonNode) MAPPER.createObjectNode().put("name", o))
                    .toList();
            List<Entries.AskedQuestion> questions = q.questions().isEmpty() ? null : q.questions().stream()
                    .map(x -> new Entries.AskedQuestion(x.header(), x.question(), x.options().isEmpty() ? null
                            : x.options().stream()
                                    .map(o -> new Entries.AskedOption(o.label(), o.description(), o.preview())).toList(),
                            x.multiSelect() ? Boolean.TRUE : null))
                    .toList();
            return node(new Entries.Question("question", q.id(), "ask", q.prompt(), fields, state, null, author, visibility,
                    // 기다리지 않은 질문의 카드로 한 답은 사람의 말로 대화에 따로 선다. 에이전트가 대신 적은 것은 카드에만 있다.
                    questions, completed && (!q.async() || SubSessionMessages.answeredByDefaultChat(q.answer()))
                            ? SubSessionMessages.answerShown(q.answer()) : null,
                    q.async() ? Boolean.TRUE : null, q.no()));
        } else if (entry instanceof Entry.Compaction c) {
            return node(new Entries.Compaction("compaction", c.id(), author, visibility));
        } else if (entry instanceof Entry.DataResponse d) {
            return node(new Entries.DataResponse("dataResponse", d.id(), d.text(), d.parts(), d.tables(), author,
                    visibility));
        } else if (entry instanceof Entry.File f) {
            return node(new Entries.File("file", f.id(), f.name(), f.sizeBytes(), author, visibility));
        } else if (entry instanceof Entry.Task t) {
            return node(new Entries.Task("task", t.id(), t.title(), t.state(), t.parentId(), t.lastTool(), t.kind(), author,
                    visibility));
        } else if (entry instanceof Entry.Failure f) {
            // 턴을 끝낸 실패는 error, 넘어간 실패(MCP Server 의 도구 없이 계속)는 warn.
            return node(new Entries.Notice("notice", f.id(), f.continued() ? "warn" : "error", TurnFailures.code(f),
                    TurnFailures.line(f), visibility, f.source(), f.detail(), null));
        } else if (entry instanceof Entry.VoiceTalk v) {
            return node(voiceTalk(v, author));
        } else if (entry instanceof Entry.SystemMessage m && Entry.SystemMessage.AGENT_SAID.equals(m.code())) {
            return node(new Entries.Notice("notice", m.id(), "info", m.code(), m.detail(), visibility, m.source(),
                    m.detail(), at, m.sessionId()));
        } else if (entry instanceof Entry.SystemMessage m && Entry.SystemMessage.ASKED.equals(m.code())) {
            return node(new Entries.Notice("notice", m.id(), "info", m.code(), "The agent of " + m.source() + " asks: "
                    + m.detail(), visibility, m.source(), m.detail(), at, null));
        } else if (entry instanceof Entry.SystemMessage m && Entry.SystemMessage.ACCOUNT_FULL.equals(m.code())) {
            return node(new Entries.Notice("notice", m.id(), "warn", m.code(), m.detail(), visibility, null, null, at, null));
        } else if (entry instanceof Entry.SystemMessage m) {
            boolean off = Entry.SystemMessage.TRIGGER_OFF.equals(m.code());
            return node(new Entries.Notice("notice", m.id(), off ? "error" : "warn", m.code(),
                    "\"" + m.source() + "\" " + (off ? "was switched off after it failed several times in a row"
                            : "failed") + (m.detail() == null ? "" : ": " + m.detail()), visibility, m.source(),
                    m.detail(), at, m.sessionId()));
        } else if (entry instanceof Entry.Plan p) {
            return node(new Entries.Plan("plan", p.id(), p.todos().stream()
                    .map(t -> new Entries.Todo(t.content(), t.status())).toList(), author, visibility));
        } else if (entry instanceof Entry.Canvas c) {
            return node(new Entries.Canvas("canvas", c.id(), c.name(), c.answer(), c.of(), author, visibility));
        } else if (entry instanceof Entry.CanvasLook l) {
            String state = completed ? "answered" : "running".equals(workflowStatus) ? "open" : "stale";
            List<JsonNode> actions = l.actions().stream().map(a -> (JsonNode) MAPPER.valueToTree(a)).toList();
            return node(new Entries.CanvasLook("canvasLook", l.id(), l.mode(), l.name(), actions, l.waitMs(), state, author,
                    visibility));
        } else if (entry instanceof Entry.FollowUps f) {
            return node(new Entries.FollowUps("followUps", f.id(), f.questions(), author, visibility));
        } else if (entry instanceof Entry.Confirmation c) {
            return node(new Entries.Confirmation("confirmation", c.id(), c.tool(), c.summary(),
                    c.rowCap() == null ? null : c.rowCap().longValue(), c.expiresAt(), c.state(), c.origin(), author, visibility,
                    c.changes().isEmpty() ? null : c.changes().stream()
                            .map(ch -> new Entries.Change(ch.target(), ch.from(), ch.to(),
                                    "waiting".equals(c.state()) ? changePicture(ch.picture()) : null,
                                    "waiting".equals(c.state()) ? ch.edit() : null,
                                    changeShown(ch.shown()), ch.kept() ? true : null)).toList(),
                    c.warning(), c.secretFields().isEmpty() ? null : c.secretFields(), c.form(),
                    "waiting".equals(c.state()) ? null : at, confirmMessage(c.message()),
                    "waiting".equals(c.state()) ? c.page() : null, "waiting".equals(c.state()) ? confirmPreview(c.preview()) : null,
                    c.arguments().isEmpty() ? null : c.arguments(), c.no(),
                    c.sections().isEmpty() ? null : c.sections().stream()
                            .map(s -> new Entries.ConfirmSection(s.name(), s.items().isEmpty() ? null : s.items(), s.text()))
                            .toList(),
                    c.source(), c.secretNames().isEmpty() ? null : c.secretNames()));
        }
        return null;
    }

    private static Entries.ChangePicture changePicture(Entry.Confirmation.Picture p) {
        return p == null ? null : new Entries.ChangePicture(p.field(), p.now(), p.then(), p.pick());
    }

    private static Entries.ChangeShown changeShown(Entry.Confirmation.Shown s) {
        return s == null ? null : new Entries.ChangeShown(s.name(), s.from(), s.to(), s.rawFrom(), s.rawTo());
    }

    private static Entries.ConfirmPreview confirmPreview(Entry.Confirmation.Preview p) {
        return p == null ? null : new Entries.ConfirmPreview(p.sessionId(), p.workflowId(), p.callId(), p.summary());
    }

    private static Entries.ConfirmMessage confirmMessage(Entry.Confirmation.Message m) {
        return m == null ? null : new Entries.ConfirmMessage(m.to(), m.kind(), m.personId(), m.text(),
                m.files().isEmpty() ? null : m.files().stream().map(f -> new Entries.ConfirmFile(f.name(), f.size()))
                        .toList(), m.result(), m.replyTo() == null ? null
                        : new Entries.ConfirmOriginal(m.replyTo().author(), m.replyTo().text(), m.replyTo().files()));
    }

    // 표는 머리만 — 좌표(quvi-data 의 Workflow·index)는 서버에 남고 화면은 목록의 자리로 펼친다. 적용된 Access Rule 은 만든
    // 사람의 것이라 그 사람만 보는 자리에만 싣는다 — 공유된 표를 펼친 다른 사람은 자기 규칙으로 읽힌다. 파일 링크는 공유된
    // 자리에도, 하한선 아래 사람에게도 싣는다 — 다른 사람이 열면 QUVI 가 그 사람의 Access Rule·Masking 으로 행을 낸다(링크가 만든
    // 사람의 행을 들고 있지 않다).
    private static List<Entries.Table> tables(List<Entry.ResultTable> found, String visibility, boolean showsSql) {
        List<Entry.ResultTable> shown = shownTables(found, showsSql);
        return shown.isEmpty() ? null
                : shown.stream().map(t -> table(t, REQUESTER.equals(visibility), showsSql)).toList();
    }

    // 작업 기록이 보일 인자 — SQL 을 못 보는 사람에게는 문장이 든 칸을 뺀다.
    private static String input(Entry.ToolCall c, boolean showsSql) {
        if (c.arguments() == null || c.arguments().isEmpty()) {
            return null;
        }
        Map<String, Object> shown = new LinkedHashMap<>(c.arguments());
        if (!showsSql) {
            shown.values().removeIf(v -> v != null && holdsSql(MAPPER.valueToTree(v), c.sql()));
        }
        return shown.isEmpty() ? null : TurnTexts.clip(MAPPER.valueToTree(shown).toString(), INPUT_CHARS);
    }

    private static boolean holdsSql(JsonNode value, String declared) {
        if (value.isTextual()) {
            return value.asText().equals(declared) || SQL_LIKE.matcher(value.asText()).matches();
        }
        for (JsonNode child : value) {
            if (holdsSql(child, declared)) {
                return true;
            }
        }
        return false;
    }

    // 오케스트레이터가 SQL 을 받는 도구(contentMediaType application/sql)로 스스로 돌린 문장 — 답 항목이 없어 작업 공간이 그 자리를
    // 이것으로 그린다. 도구 호출의 다른 입력은 싣지 않는다.
    private static String executedSql(Entry.ToolCall c) {
        return c.sql() != null && !c.sql().isBlank() ? c.sql() : null;
    }

    /**
     * 이 사람에게 서는 표 목록 — 화면이 표를 펼칠 때 쓰는 자리 {@code n} 은 이 목록의 자리다. 하한선 아래 사람에게는 실패한 항목이
     * 서지 않는다(quvi-data 에서 sqlSteps 가 꺼진 사람처럼 성공한 항목만 본다).
     */
    static List<Entry.ResultTable> shownTables(List<Entry.ResultTable> found, boolean showsSql) {
        return showsSql ? found : found.stream().filter(t -> !t.failed()).toList();
    }

    private static Entries.Table table(Entry.ResultTable t, boolean requesterView, boolean showsSql) {
        List<Entries.TableColumn> columns = new ArrayList<>();
        for (int i = 0; i < t.columns().size(); i++) {
            columns.add(new Entries.TableColumn(t.columns().get(i), at(t.labels(), i), at(t.types(), i)));
        }
        List<JsonNode> rules = requesterView && !t.accessRules().isEmpty()
                ? t.accessRules().stream().map(r -> (JsonNode) MAPPER.valueToTree(r)).toList() : null;
        return new Entries.Table(columns, t.rowCount() == null ? null : t.rowCount().longValue(),
                t.more() ? Boolean.TRUE : null, t.largeResult() ? Boolean.TRUE : null, t.name(),
                showsSql ? t.sql() : null, showsSql ? t.notRerunnable() : null, t.error(),
                t.queryBreakdown() == null ? null : MAPPER.valueToTree(t.queryBreakdown()), rules,
                t.downloads() == null ? null : MAPPER.valueToTree(t.downloads()));
    }

    private static String at(List<String> list, int i) {
        return i < list.size() ? list.get(i) : null;
    }

    // 요청자만 보는 사건에서 온 말·Node 면 그렇게 적는다. 없으면 Session 전체다.
    private static String visibilityOf(FeedEvent fed) {
        return fed.owner() == null ? null : REQUESTER;
    }

    static final String REQUESTER = "requester";

    private static Entries.Author authorOf(Authors authors, Entry entry) {
        return authors == null ? null : authors.of(entry);
    }

    private static String workflowStatus(FeedEvent fed) {
        return fed.workflowStatus() == null ? "running" : fed.workflowStatus();
    }

    static ObjectNode node(Object record) {
        return MAPPER.valueToTree(record);
    }

    private static String toolState(String adapterState) {
        return switch (adapterState) {
            case "completed" -> "ok";
            case "failed" -> "fail";
            default -> "run";
        };
    }
}
