package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;

/**
 * 기본 채팅과 그것이 연 서브 세션의 기록 — 사람마다의 기본 채팅, 서브 세션이 쥔 맡긴 일, 기본 채팅에 전할 것의 줄.
 *
 * <p>계약: 자격을 재지 않는다. 어느 대화가 그 사람에게 보이는가는 {@link SessionStore} 의 일이고, 여기에는 이미 가린 대화의 id 만 준다.
 */
public final class SubSessionStore {

    public static final int TASK_MAX = 200;
    /** 기본 채팅이 다른 대화에서 연 턴. */
    public static final String STARTED_BY_DEFAULT_CHAT = "default_chat";
    /** 서브 세션의 결과나 질문이 기본 채팅에서, 또는 기다리던 일의 소식이 그것을 기다린 대화에서 연 턴. */
    public static final String STARTED_BY_REPORT = "report";
    /** 서버가 다시 떠 끊긴 턴을 앱이 이어 연 턴. */
    public static final String STARTED_BY_RESTART = "restart";

    private static final Set<String> CUT_OFF = Set.of("owner_lost", "restarted");

    static final String BRIEF = "session-brief";
    private static final String TELL = "tell";
    private static final int IN_CHUNK = 200;

    private final QuringSessionRepository sessions;
    private final QuringWorkflowRepository workflows;
    private final QuringDefaultChatRepository defaultChats;
    private final QuringSessionReportRepository reports;
    private final QuringEventRepository events;
    private final QuringTextStoreRepository textRepository;
    private final QuringTexts texts;
    private final TransactionTemplate tx;
    private final Clock clock;

    SubSessionStore(QuringSessionRepository sessions, QuringWorkflowRepository workflows,
                    QuringDefaultChatRepository defaultChats, QuringSessionReportRepository reports,
                    QuringEventRepository events, QuringTextStoreRepository textRepository,
                    PlatformTransactionManager transactionManager, Clock clock) {
        this.sessions = sessions;
        this.workflows = workflows;
        this.defaultChats = defaultChats;
        this.reports = reports;
        this.events = events;
        this.textRepository = textRepository;
        this.texts = new QuringTexts(textRepository);
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ===== 기본 채팅 =====

    /** 그 사람의 기본 채팅으로 적힌 대화 — 그 대화가 지워졌을 수 있다. */
    public Optional<String> defaultChatOf(String person) {
        return tx.execute(status -> defaultChats.findById(person).map(QuringDefaultChat::getSessionId));
    }

    /** 그 대화가 기본 채팅이면 그 사람. */
    public Optional<String> ownerOfDefaultChat(String sessionId) {
        return tx.execute(status -> defaultChats.ofSession(sessionId).map(QuringDefaultChat::getUserId));
    }

    /**
     * 그 사람의 기본 채팅을 {@code sessionId} 로 정한다.
     *
     * @param replacing 지금 적힌 대화 — 아직 없으면 null. 그사이 다른 쪽이 정했으면 이 호출이 진다
     * @return 이 호출이 정했으면 true
     */
    public boolean claimDefaultChat(String person, String replacing, String sessionId) {
        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                if (replacing != null) {
                    return defaultChats.move(person, replacing, sessionId, now()) == 1;
                }
                if (defaultChats.findById(person).isPresent()) {
                    return false;
                }
                defaultChats.save(new QuringDefaultChat(person, sessionId, now()));
                return true;
            }));
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    public void forgetDefaultChat(String person) {
        tx.executeWithoutResult(status -> defaultChats.deleteOf(person));
    }

    // ===== 맡긴 일 =====

    /**
     * 기본 채팅이 맡기는 글 — 여섯 칸과 요청에 딸린 파일의 이름. 비운 칸은 null 이다.
     *
     * @param request 사람이 친 말 그대로
     * @param tell    생기면 알려 달라고 사람이 친 말 그대로 — 맡긴 뒤에도 바뀐다
     */
    public record Brief(String request, List<String> requestFiles, String goal, String constraints, String context,
                        String scope, String tell) {

        public Brief {
            requestFiles = requestFiles == null ? List.of() : List.copyOf(requestFiles);
        }
    }

    /**
     * 서브 세션이 쥔 것.
     *
     * @param openedByWorkflowId 그것을 연 기본 채팅의 턴
     * @param finished           기본 채팅이 끝내 목록에서 빠져 있다
     */
    public record Link(String sessionId, String parentSessionId, String openedByWorkflowId, String task,
                       boolean finished) {
    }

    /** @param tools 이 대화가 쓸 도구의 이름. null 이면 좁히지 않는다 */
    public void assign(String sessionId, String parentSessionId, String openedByWorkflowId, String task, Brief brief,
                       Set<String> tools) {
        tx.executeWithoutResult(status -> {
            QuringSession session = sessions.findById(sessionId).orElseThrow();
            session.setParentSessionId(parentSessionId);
            session.setOpenedByWorkflowId(openedByWorkflowId);
            session.setTask(task);
            sessions.save(session);
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("request", brief.request());
            fields.put("requestFiles", String.join("\n", brief.requestFiles()));
            fields.put("goal", brief.goal());
            fields.put("constraints", brief.constraints());
            fields.put("context", brief.context());
            fields.put("scope", brief.scope());
            fields.put(TELL, brief.tell());
            fields.put("tools", tools == null ? null : String.join("\n", tools));
            fields.forEach((field, text) -> {
                if (text != null && !text.isBlank()) {
                    texts.write(BRIEF, sessionId, field, text);
                }
            });
        });
    }

    /** 서브 세션인 것만 — 사람이 연 대화의 id 는 키가 없다. */
    public Map<String, Link> links(Collection<String> sessionIds) {
        Map<String, Link> out = new HashMap<>();
        tx.executeWithoutResult(status -> chunks(sessionIds).forEach(chunk -> sessions.subSessionsIn(chunk)
                .forEach(s -> out.put(s.getSessionId(), linkOf(s)))));
        return out;
    }

    public Optional<Link> link(String sessionId) {
        return Optional.ofNullable(links(List.of(sessionId)).get(sessionId));
    }

    /** 그 기본 채팅이 연 지워지지 않은 대화 모두, 최근 것부터. */
    public List<Link> childrenOf(String parentSessionId) {
        return tx.execute(status -> sessions.subSessionsOf(parentSessionId, Pageable.unpaged()).stream()
                .map(SubSessionStore::linkOf).toList());
    }

    /** {@link #childrenOf(String)} 의 앞에서 {@code limit} 개. */
    public List<Link> childrenOf(String parentSessionId, int limit) {
        return tx.execute(status -> sessions.subSessionsOf(parentSessionId, PageRequest.of(0, limit)).stream()
                .map(SubSessionStore::linkOf).toList());
    }

    public Optional<Brief> brief(String sessionId) {
        Map<String, String> f = briefTexts(sessionId);
        return f.isEmpty() ? Optional.empty() : Optional.of(new Brief(f.get("request"), lines(f.get("requestFiles")),
                f.get("goal"), f.get("constraints"), f.get("context"), f.get("scope"), f.get(TELL)));
    }

    /** 생기면 알려 달라고 사람이 한 말. 없으면 null. */
    public String tell(String sessionId) {
        return tx.execute(status -> texts.read(BRIEF, sessionId, TELL));
    }

    /** @param tell null 이면 없앤다. 사람이 연 대화에도 적을 수 있다 */
    public void setTell(String sessionId, String tell) {
        tx.executeWithoutResult(status -> texts.write(BRIEF, sessionId, TELL, tell == null ? "" : tell));
    }

    /** 이 대화를 연 바깥 MCP client 의 id. 이 quring 안에서 연 대화는 null. */
    public String client(String sessionId) {
        return tx.execute(status -> sessions.openedByClient(sessionId)).orElse(null);
    }

    /** @throws IllegalStateException 대화의 줄이 아직 없다 — 표시 없이 열린 대화가 되게 두지 않는다 */
    public void setClient(String sessionId, String client) {
        if (tx.execute(status -> sessions.setOpenedByClient(sessionId, client)) != 1) {
            throw new IllegalStateException("no session " + sessionId + " to mark");
        }
    }

    /** 서브 세션이 쓸 도구로 좁힌 이름. 좁히지 않았으면 null. */
    public Set<String> toolsOnly(String sessionId) {
        String kept = tx.execute(status -> texts.read(BRIEF, sessionId, "tools"));
        return kept == null || kept.isBlank() ? null : new LinkedHashSet<>(lines(kept));
    }

    private Map<String, String> briefTexts(String sessionId) {
        return tx.execute(status -> texts.readFields(BRIEF, List.of(sessionId)).getOrDefault(sessionId, Map.of()));
    }

    private static List<String> lines(String text) {
        return text == null || text.isBlank() ? List.of() : Arrays.stream(text.split("\n")).filter(l -> !l.isBlank())
                .toList();
    }

    private static Link linkOf(QuringSession s) {
        return new Link(s.getSessionId(), s.getParentSessionId(), s.getOpenedByWorkflowId(), s.getTask(),
                s.getFinishedAt() != null);
    }

    // ===== 대화를 찾고 읽기 =====

    /** 대화마다 첫 질문 — {@code person} 에게 보이는 첫 말이 사람의 말일 때만. 없으면 키가 없다. */
    public Map<String, String> firstQuestions(Collection<String> sessionIds, String person) {
        Map<String, String> out = new HashMap<>();
        tx.executeWithoutResult(status -> {
            for (List<String> chunk : chunks(sessionIds)) {
                Map<String, String> sessionOf = new HashMap<>();
                Set<String> workflowIds = new LinkedHashSet<>();
                Set<String> fields = new LinkedHashSet<>();
                for (Object[] row : events.firstMessages(chunk, person == null ? "" : person)) {
                    sessionOf.put(row[1] + "\n" + row[2], (String) row[0]);
                    workflowIds.add((String) row[1]);
                    fields.add((String) row[2]);
                }
                if (workflowIds.isEmpty()) {
                    continue;
                }
                Map<String, StringBuilder> bodies = new LinkedHashMap<>();
                for (QuringTextStore piece : textRepository.findFields(QuringTexts.WORKFLOW, workflowIds, fields)) {
                    bodies.computeIfAbsent(piece.getEntityId() + "\n" + piece.getFieldName(), k -> new StringBuilder())
                            .append(piece.getContent());
                }
                bodies.forEach((key, body) -> {
                    String sessionId = sessionOf.get(key);
                    if (sessionId != null && MessageJson.read(body.toString(), MessageJson.SaidBody.class).toMessage()
                            instanceof Entry.UserMessage said) {
                        out.put(sessionId, said.text());
                    }
                });
            }
        });
        return out;
    }

    /**
     * 대화의 턴 하나 — 에이전트를 부르지 않은 말도 하나로 센다.
     *
     * @param no        대화 안의 차례
     * @param status    {@code running | completed | interrupted | failed | error}
     * @param startedBy {@link #STARTED_BY_DEFAULT_CHAT}·{@link #STARTED_BY_REPORT}·{@link #STARTED_BY_RESTART}. 사람이나 트리거가 열었으면 null
     * @param endedAt   도는 중이면 null
     */
    public record Turn(String workflowId, int no, String status, String startedBy, LocalDateTime startedAt,
                       LocalDateTime endedAt) {
    }

    /** 물러나지 않은 턴을 나중 것부터. @param before 이 차례 앞의 것만. null 이면 끝에서부터 */
    public List<Turn> turns(String sessionId, Integer before, int limit) {
        return tx.execute(status -> workflows.turnsBefore(sessionId, before == null ? Integer.MAX_VALUE : before,
                PageRequest.of(0, limit)).stream().map(SubSessionStore::turnOf).toList());
    }

    /** {@code at} 까지 선 에이전트 턴을 나중 것부터. */
    public List<Turn> turnsUpTo(String sessionId, LocalDateTime at, int limit) {
        return tx.execute(status -> workflows.turnsStartedBy(sessionId, at, PageRequest.of(0, limit)).stream()
                .map(SubSessionStore::turnOf).toList());
    }

    private static Turn turnOf(QuringWorkflow w) {
        return new Turn(w.getWorkflowId(), w.getWorkflowSeq(), w.getWorkflowStatus(), w.getStartedBy(),
                w.getWorkflowStart(), w.getWorkflowEnd());
    }

    /**
     * 기본 채팅이 그 턴의 일을 맡긴 때 — 소식이나 재기동이 이은 턴이면 처음 맡긴 턴의 것이다. 이어진 턴이 너무 많거나 맡긴 턴이 없으면 빈
     * 값.
     */
    public Optional<LocalDateTime> handedAt(String workflowId) {
        return tx.execute(status -> workflows.findById(workflowId).flatMap(w -> workflows.turnsBefore(w.getSessionId(),
                        w.getWorkflowSeq() + 1, PageRequest.of(0, IN_CHUNK)).stream()
                .filter(t -> !STARTED_BY_REPORT.equals(t.getStartedBy()) && !STARTED_BY_RESTART.equals(t.getStartedBy()))
                .flatMap(t -> reports.findById(t.getWorkflowId()).stream()).findFirst()
                .map(QuringSessionReport::getCreatedAt)));
    }

    /** 대화마다 {@code person} 에게 보이는 가장 나중 에이전트 턴. 턴이 없는 대화는 키가 없다. */
    public Map<String, Turn> lastTurns(Collection<String> sessionIds, String person) {
        Map<String, Turn> out = new HashMap<>();
        tx.executeWithoutResult(status -> chunks(sessionIds).forEach(c -> workflows.lastTurns(c, person)
                .forEach(w -> out.put(w.getSessionId(), new Turn(w.getWorkflowId(), w.getWorkflowSeq(), shownStatus(w),
                        w.getStartedBy(), w.getWorkflowStart(), w.getWorkflowEnd())))));
        return out;
    }

    // 서버가 죽거나 다시 떠서 끊긴 턴은 사람이 멈춘 것이 아니다.
    private static String shownStatus(QuringWorkflow w) {
        return cutOff(w) ? "failed" : w.getWorkflowStatus();
    }

    static boolean cutOff(QuringWorkflow w) {
        return "interrupted".equals(w.getWorkflowStatus()) && w.getInterruptedReason() != null
                && CUT_OFF.contains(w.getInterruptedReason());
    }

    public Optional<Turn> turn(String workflowId) {
        return tx.execute(status -> workflows.findById(workflowId).map(SubSessionStore::turnOf));
    }

    /** 사람의 말이 연 턴인가 — 트리거도 앱도 열지 않았다. 없는 턴이면 false. */
    public boolean openedByPerson(String workflowId) {
        return Boolean.TRUE.equals(tx.execute(status -> workflows.findById(workflowId)
                .map(w -> w.getTriggerId() == null && w.getStartedBy() == null).orElse(false)));
    }

    /** 그 가운데 Conversation Trigger 가 연 대화. */
    public Set<String> openedByTrigger(Collection<String> sessionIds) {
        Set<String> out = new LinkedHashSet<>();
        tx.executeWithoutResult(status -> chunks(sessionIds).forEach(c -> out.addAll(workflows.openedByTrigger(c))));
        return out;
    }

    // ===== 기본 채팅에 전할 것 =====

    /** @param questionId 사람에게 물은 질문의 스트림 id. {@link #idle}·{@link #held}·{@link #ownAnswer} 면 앱이 정한 글이고, 맡긴 턴의 결과면 null */
    public record Report(String id, String parentSessionId, String sessionId, String workflowId, String questionId) {

        /** 그 턴 뒤로 아무것도 기다리지 않고 멈춰 있다는 앱의 말인가. */
        public boolean idle() {
            return QuringSessionReport.IDLE.equals(questionId);
        }

        /** 기다리던 일의 소식이 사람 없이 이어진 턴의 한도에 막혀 있다는 앱의 말인가. */
        public boolean held() {
            return QuringSessionReport.HELD.equals(questionId);
        }

        /** 맡기지 않은 턴의 답인가 — {@link #tellAnswer} 가 세운 것이다. */
        public boolean unread() {
            return questionId != null && questionId.startsWith("$") && !idle() && !held() && !ownAnswer();
        }

        public boolean ownAnswer() {
            return QuringSessionReport.ANSWER.equals(questionId);
        }
    }

    /** 맡긴 턴의 결과를 {@code before} 전에 전한 뒤로 멈춰 있고 아무것도 기다리지 않는 대화의 그 결과. 아직 그렇다고 말하지 않은 것만. */
    public List<Report> idleSince(LocalDateTime before) {
        return tx.execute(status -> reports.idleSince(before).stream().map(SubSessionStore::reportOf).toList());
    }

    /** 그 결과를 낸 대화가 멈춰 있다고 줄에 세운다 — 턴 하나에 한 번이다. @return 이 호출이 세웠으면 true */
    public boolean noticeIdle(Report result) {
        return notice(result.parentSessionId(), result.sessionId(), result.workflowId(), QuringSessionReport.IDLE);
    }

    /** 그 대화의 소식이 한도에 막혔다고 줄에 세운다 — 마지막 턴 하나에 한 번이다. @return 이 호출이 세웠으면 true */
    public boolean noticeHeld(String parentSessionId, String sessionId, String lastWorkflowId) {
        return notice(parentSessionId, sessionId, lastWorkflowId, QuringSessionReport.HELD);
    }

    private boolean notice(String parentSessionId, String sessionId, String workflowId, String kind) {
        return insertOnce(QuringSessionReport.builder().parentSessionId(parentSessionId).sessionId(sessionId)
                .workflowId(workflowId).questionId(kind).reportStatus(QuringSessionReport.READY).createdAt(now())
                .readyAt(now()).build());
    }

    /** {@code at} 에 그 대화에서 돌던 턴의 결과를 받을 기본 채팅. 전하지 않는 턴이면 빈 값. */
    public Optional<String> reportsToAt(String sessionId, LocalDateTime at) {
        return tx.execute(status -> workflows.turnsStartedBy(sessionId, at, PageRequest.of(0, 1)).stream().findFirst()
                .flatMap(w -> reports.findById(w.getWorkflowId())).map(QuringSessionReport::getParentSessionId));
    }

    /** 그 대화의 턴 가운데 {@code at} 이후에 끝난 것의 결과를 이미 전했는가 — 그때 서 있던 기다림은 그 소식에 실려 갔다. */
    public boolean toldAfter(String sessionId, String parentSessionId, LocalDateTime at) {
        return tx.execute(status -> reports.countToldAfter(sessionId, parentSessionId, at)) > 0;
    }

    private static Report reportOf(QuringSessionReport r) {
        return new Report(r.getReportId(), r.getParentSessionId(), r.getSessionId(), r.getWorkflowId(), r.getQuestionId());
    }

    /** 기본 채팅의 말이 이미 도는 턴에 합류했다 — 그 턴이 끝나면 전한다. 이미 전하기로 한 턴이면 아무것도 하지 않는다. */
    public void reportJoined(String parentSessionId, String sessionId, String workflowId) {
        insertOnce(QuringSessionReport.builder().parentSessionId(parentSessionId).sessionId(sessionId)
                .workflowId(workflowId).reportStatus(QuringSessionReport.RUNNING).createdAt(now()).build());
    }

    /** 기본 채팅이 시킨 턴이 사람에게 물었다 — 그런 턴이 아니면 아무것도 하지 않는다. @return 줄에 세웠으면 true */
    public boolean reportQuestion(String workflowId, String questionId) {
        QuringSessionReport asked = tx.execute(status -> reports.findById(workflowId).orElse(null));
        if (asked == null || questionId == null || questionId.length() > 64) {
            return false;
        }
        return insertOnce(QuringSessionReport.builder().parentSessionId(asked.getParentSessionId())
                .sessionId(asked.getSessionId()).workflowId(workflowId).questionId(questionId)
                .reportStatus(QuringSessionReport.READY).createdAt(now()).readyAt(now()).build());
    }

    private boolean insertOnce(QuringSessionReport row) {
        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                if (reports.findById(row.getReportId()).isPresent()) {
                    return false;
                }
                reports.save(row);
                return true;
            }));
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    /** 끝난 턴의 결과를 줄에 세우고, 전할 것이 있는 기본 채팅을 돌려준다. */
    public List<String> parentsWaiting() {
        return tx.execute(status -> {
            reports.readyEnded(now());
            return reports.parentsWaiting();
        });
    }

    /** 그 기본 채팅에 전할 것, 줄 선 차례대로. */
    public List<Report> waitingFor(String parentSessionId) {
        return tx.execute(status -> reports.waitingFor(parentSessionId).stream().map(SubSessionStore::reportOf)
                .toList());
    }

    /** 그 대화에 기본 채팅으로 아직 전하지 않은 결과나 질문이 있는가 — 줄에 서기 전의 것도 센다. 맡기지 않은 턴의 답은 {@link #tellAnswer} 가 본다. */
    public boolean untold(String sessionId, String parentSessionId) {
        return tx.execute(status -> reports.countUntold(sessionId, parentSessionId)) > 0;
    }

    /**
     * 그 대화의 읽지 않은 답을 먼저 끝난 것부터 보아, 그 기본 채팅에 전하지 않은 것을 만나기 앞까지에서 마지막 답이 끝난 때(epoch ms).
     *
     * @param readAt 그 사람의 읽음 표시(epoch ms). 읽은 적이 없으면 null
     * @return 읽지 않은 첫 답부터 전하지 않았거나 읽지 않은 답이 없으면 빈 값
     */
    public Optional<Long> toldUpTo(String parentSessionId, String sessionId, String person, Long readAt) {
        return tx.execute(status -> {
            Set<String> told = new LinkedHashSet<>(reports.toldTurns(sessionId, parentSessionId));
            LocalDateTime after = LocalDateTime.ofInstant(Instant.ofEpochMilli(readAt == null ? 0 : readAt), ZoneOffset.UTC);
            Long upTo = null;
            for (QuringWorkflow w : workflows.unreadSince(sessionId, person, after)) {
                // 물러난 답은 볼 것이 남지 않았다.
                if (!told.contains(w.getWorkflowId()) && w.getRetractedAt() == null) {
                    break;
                }
                upTo = SessionListFeed.millis(w.getWorkflowEnd());
            }
            return Optional.ofNullable(upTo);
        });
    }

    /**
     * 끝난 턴의 답을 줄에 세운다 — 이미 전했거나 전하기로 한 턴이면 세우지 않는다.
     *
     * @return 그 답이 아직 전해지지 않았으면 true
     */
    public boolean tellAnswer(String parentSessionId, String sessionId, String workflowId) {
        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                String handed = reports.findById(workflowId).map(QuringSessionReport::getReportStatus).orElse(null);
                if (QuringSessionReport.DELIVERED.equals(handed)) {
                    return false;
                }
                if (QuringSessionReport.RUNNING.equals(handed) || QuringSessionReport.READY.equals(handed)) {
                    return true;
                }
                QuringSessionReport row = reports.findById(QuringSessionReport.idOf(workflowId, QuringSessionReport.ANSWER))
                        .orElseGet(() -> QuringSessionReport.builder().parentSessionId(parentSessionId)
                                .sessionId(sessionId).workflowId(workflowId).questionId(QuringSessionReport.ANSWER)
                                .createdAt(now()).build());
                if (QuringSessionReport.DELIVERED.equals(row.getReportStatus())) {
                    return false;
                }
                // 기본 채팅을 꺼 둔 사이 버린 것도 다시 세운다.
                if (!QuringSessionReport.READY.equals(row.getReportStatus())) {
                    row.setReportStatus(QuringSessionReport.READY);
                    row.setReadyAt(now());
                    reports.save(row);
                }
                return true;
            }));
        } catch (DataIntegrityViolationException raced) {
            return true;
        }
    }

    public void delivered(Collection<String> reportIds, String workflowId) {
        tx.executeWithoutResult(status -> chunks(reportIds).forEach(c -> reports.delivered(c, workflowId, now())));
    }

    public void dropped(Collection<String> reportIds) {
        tx.executeWithoutResult(status -> chunks(reportIds).forEach(reports::dropped));
    }

    /** 그 기본 채팅이 시킨 턴이 지금 도는 대화. */
    public Set<String> runningFor(String parentSessionId) {
        return new LinkedHashSet<>(tx.execute(status -> reports.runningFor(parentSessionId)));
    }

    /** 서브 세션마다 그 결과나 질문을 전한 기본 채팅의 턴, 전한 차례대로. */
    public Map<String, List<String>> deliveredIn(String parentSessionId) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        tx.executeWithoutResult(status -> reports.deliveredFor(parentSessionId).forEach(r -> {
            List<String> turns = out.computeIfAbsent(r.getSessionId(), k -> new ArrayList<>());
            if (r.getDeliveredWorkflowId() != null && !turns.contains(r.getDeliveredWorkflowId())) {
                turns.add(r.getDeliveredWorkflowId());
            }
        }));
        return out;
    }

    /** 그 턴이 끝나면 결과를 받을 기본 채팅. 전하지 않는 턴이면 빈 값. */
    public Optional<String> reportsTo(String workflowId) {
        return tx.execute(status -> reports.findById(workflowId).map(QuringSessionReport::getParentSessionId));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static List<List<String>> chunks(Collection<String> ids) {
        List<String> all = new ArrayList<>(ids);
        List<List<String>> out = new ArrayList<>();
        for (int from = 0; from < all.size(); from += IN_CHUNK) {
            out.add(all.subList(from, Math.min(from + IN_CHUNK, all.size())));
        }
        return out;
    }

    /** 기본 채팅의 한 턴이 소식을 전한 작업창 sessionId 목록. */
    public List<String> deliveredSessions(String parentSessionId, String workflowId) {
        if (parentSessionId == null || workflowId == null) {
            return List.of();
        }
        return tx.execute(status -> reports.deliveredSessions(parentSessionId, workflowId));
    }
}
