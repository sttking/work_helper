package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueCloseReason;
import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueLink;
import com.daquv.quvi.entity.IssueLinkType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.issue.IssueService.Actor;
import com.daquv.quvi.service.issue.IssueService.IssueOpened;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static com.daquv.quvi.service.issue.IssueService.BODY;
import static com.daquv.quvi.service.issue.IssueService.BODY_MAX;
import static com.daquv.quvi.service.issue.IssueService.DETAIL_MAX;
import static com.daquv.quvi.service.issue.IssueService.TITLE_MAX;
import static com.daquv.quvi.service.issue.IssueService.cut;
import static com.daquv.quvi.service.issue.IssueService.cutColumn;
import static com.daquv.quvi.service.issue.IssueService.invalid;
import static com.daquv.quvi.service.issue.IssueService.requireTitle;
import static com.daquv.quvi.service.issue.IssueService.requireUniverse;
import static com.daquv.quvi.service.issue.IssueService.trim;

/**
 * 알림 응답과 보낸 알림이 쌓이는 QuFeed Issue — 받는 곳(과 보낸 Trigger)마다 하나로 묶은 대화의 단일 쓰기 경로.
 *
 * <p>invariant: 모든 연산은 호출자가 넘긴 Universe 안에서만 Issue 를 찾는다. 신원 판정은 부르는 쪽이 했다.
 */
@Slf4j
@Service
@Transactional
public class QuFeedThreadService {

    // 보낸 알림 한 줄이 든 보낸 그대로(SentText JSON) — 그 댓글 줄의 text store 칸이다.
    static final String SENT = "sent";
    /** 보낸 알림 줄(COMMENTED)의 detail 머리 — 뒤에 배달 key 가 붙는다. 그 배달의 응답이 이 줄로 그 Issue 를 찾는다. */
    public static final String SENT_MARK = "sent:";
    /** [응답하기] 로 단 댓글 줄의 detail 머리 — 뒤에 배달 key 가 붙는다. 운영자·agent 의 댓글과 가르고 배달마다 첫 응답을 센다. */
    public static final String RESPONSE_MARK = "response:";
    /** 받는 곳(과 보낸 Trigger)마다 묶은 QuFeed Issue 의 CREATED 줄 detail 머리 — 뒤에 Trigger id(없으면 '-')와 받는 곳 이름이 붙는다. */
    public static final String QUFEED_THREAD_MARK = "qufeed-thread:";
    /** 배달 하나마다 연 앞 판 QuFeed Issue 의 CREATED 줄 detail 머리 — 뒤에 배달 key 가 붙고, 그 배달의 다음 응답이 이 줄로 그 Issue 를 찾는다. */
    public static final String QUFEED_MARK = "qufeed:";
    private static final String NO_TRIGGER = "-";

    private final IssueRepository issueRepository;
    private final IssueEventRepository eventRepository;
    private final IssueLinkRepository linkRepository;
    private final TextStoreService textStore;
    private final UniverseRepository universeRepository;
    private final ApplicationEventPublisher events;
    private final IssueRecorder recorder;

    public QuFeedThreadService(IssueRepository issueRepository, IssueEventRepository eventRepository,
                               IssueLinkRepository linkRepository, TextStoreService textStore,
                               UniverseRepository universeRepository, ApplicationEventPublisher events,
                               WorkflowRepository workflowRepository, TurnAccess turnAccess) {
        this.issueRepository = issueRepository;
        this.eventRepository = eventRepository;
        this.linkRepository = linkRepository;
        this.textStore = textStore;
        this.universeRepository = universeRepository;
        this.events = events;
        this.recorder = new IssueRecorder(eventRepository, linkRepository, workflowRepository, turnAccess);
    }

    /**
     * 알림 응답과 보낸 알림이 QuFeed Issue 를 찾고 여는 일을 그 Universe 안에서 줄 세운다 — {@link #respondToNotification} 과
     * {@link #recordSentNotification} 이 부르고, 그 앞에 다른 일을 하는 트랜잭션은 그보다 먼저 부른다.
     *
     * <p>계약: 트랜잭션 안에서, 그 트랜잭션의 첫 조회로 부른다 — 앞선 읽기가 있으면 MySQL 의 REPEATABLE READ 에서 잠금 뒤의 판정이
     * 잠금 전의 스냅숏을 읽어 먼저 연 Issue 를 못 본다.
     */
    public void lockNotificationResponses(Long universeId) {
        universeRepository.lockForNotificationResponse(universeId);
    }

    /**
     * 받는 곳 하나에 나간 알림 하나 — 보낼 때 남긴 줄과 그 배달의 응답이 같은 {@code key} 로 서로를 찾는다.
     *
     * @param key       그 배달의 key ({@code NotificationResponseLink.Claims#notificationKey})
     * @param recipient 받는 곳 이름
     * @param triggerId 그 알림을 보낸 Trigger — null 이면 Trigger 의 turn 이 보낸 알림이 아니다
     */
    public record QuFeedDelivery(String key, String recipient, String triggerId) {
    }

    /**
     * agent 의 Notification 이 한 받는 곳에 나갔다 — 그 받는 곳과 보낸 Trigger 의 열린 QuFeed Issue 에 보낸 그대로를 댓글 한 줄로
     * 남긴다. 열린 것이 없으면 연다. 상태는 바꾸지 않고 열린 Issue 알림도 내지 않는다 — 응답이 오기 전의 배달은 일거리가 아니다.
     *
     * <p>계약: 그 배달의 줄이 이미 있으면 아무것도 쓰지 않는다. {@code sent.sentAt()} 은 null 이 아니다.
     *
     * @param triggerName null 허용 — Issue 를 새로 열 때 제목에만 쓴다
     * @return 그 줄을 단 Issue 의 id
     */
    public Long recordSentNotification(Long universeId, String callerId, QuFeedDelivery delivery, String triggerName,
                                       String body, QuFeedSent sent) {
        requireUniverse(universeId);
        Objects.requireNonNull(sent.sentAt(), "sentAt");
        // 같은 받는 곳의 첫 발송 둘(이나 발송과 첫 응답)이 겹치면 둘 다 열린 Issue 를 못 찾고 둘을 연다 — 응답처럼 Universe 행으로 줄 세운다.
        lockNotificationResponses(universeId);
        String sentMark = cut(SENT_MARK + delivery.key(), DETAIL_MAX);
        Issue already = quFeedOf(universeId, IssueEventType.COMMENTED, sentMark);
        if (already != null) {
            return already.getIssueId();
        }
        Actor caller = new Actor(callerId, universeId, false);
        Issue thread = currentThread(universeId, delivery.recipient(), delivery.triggerId());
        if (thread == null) {
            thread = openThread(universeId, caller, delivery.recipient(), delivery.triggerId(), triggerName);
        }
        // 줄의 시각은 보낸 시각(제품 존)이다 — 날짜로 거르는 쪽이 보낸 그대로를 읽지 않고 이 시각으로 고른다.
        IssueEvent line = recorder.record(thread, caller, IssueEventType.COMMENTED, sentMark, sent.sentAt());
        String id = String.valueOf(line.getIssueEventId());
        textStore.write(TextStoreEntityType.ISSUE_EVENT, id, BODY,
                cut(trim(body) == null ? delivery.recipient() : trim(body), BODY_MAX));
        try {
            textStore.write(TextStoreEntityType.ISSUE_EVENT, id, SENT,
                    JsonMappers.DEFAULT.writeValueAsString(SentText.of(sent)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        // 갱신 시각은 건드리지 않는다 — 매일 나가는 알림이 사람의 손길처럼 목록 위로 올라온다.
        return thread.getIssueId();
    }

    /**
     * 알림 메일의 [응답하기] 로 남긴 응답 하나를 그 배달의 QuFeed Issue 에 댓글로 단다. 배달(이나 그 배달의 앞 응답)을 든 Issue 가 그
     * 자리이고, 없으면 그 받는 곳과 Trigger 의 열린 Issue, 그것도 없으면 새로 연다. 닫힌 Issue 면 다시 연다. 열린 Issue 알림은 그 배달의 첫 응답에만 낸다.
     *
     * <p>계약: 신원 판정은 부르는 쪽이 했다(서명된 링크와 그 알림의 Universe 사람인지). {@code vocId} 가 있으면 그 신고를 연결한다.
     *
     * @param deliveryBody 그 배달의 받는 곳·보낸 시각·근거 표·SQL — Issue 가 그 배달을 들지 않을 때만 응답 댓글에 덧붙인다
     * @return 댓글을 단 Issue 의 id
     */
    public Long respondToNotification(Long universeId, String respondentId, QuFeedDelivery delivery,
                                      String deliveryBody, String workflowId, String comment, Long vocId) {
        requireUniverse(universeId);
        // 응답은 고른 행과 사람이 쓴 말 그대로다 — 상한을 넘었다고 거절하면 그 응답이 사라지고, 자르면 고른 행 뒤에 선 말부터
        // 표시 없이 사라진다(신고 본문과 같다).
        String text = trim(comment);
        if (text == null) {
            throw invalid("응답이 비었습니다.");
        }
        Actor respondent = new Actor(respondentId, universeId, false);
        // 찾기와 열기가 따로 돌면 같은 배달의 첫 응답 둘이 둘 다 못 찾고 Issue 를 둘 연다. 배달 key 는 줄의 detail 이라 유일 제약을
        // 걸 수 없으니 Universe 행으로 줄 세운다.
        lockNotificationResponses(universeId);
        String responseMark = cut(RESPONSE_MARK + delivery.key(), DETAIL_MAX);
        // 받는 곳마다 한 Issue 로 바꾸기 전에 첫 응답이 배달 하나마다 연 Issue — 그 배달의 응답은 계속 거기에 붙는다.
        Issue issue = quFeedOf(universeId, IssueEventType.CREATED, cut(QUFEED_MARK + delivery.key(), DETAIL_MAX));
        boolean legacy = issue != null;
        boolean holdsDelivery = legacy;
        if (issue == null) {
            issue = quFeedOf(universeId, IssueEventType.COMMENTED, cut(SENT_MARK + delivery.key(), DETAIL_MAX));
            holdsDelivery = issue != null;
        }
        // 보낼 때 줄을 남기지 못한 배달 — 그 배달의 앞 응답이 단 Issue 로 간다. 그 응답 댓글이 이미 근거를 들었다.
        if (issue == null) {
            issue = quFeedOf(universeId, IssueEventType.COMMENTED, responseMark);
            holdsDelivery = issue != null;
        }
        boolean opened = false;
        if (issue == null) {
            issue = currentThread(universeId, delivery.recipient(), delivery.triggerId());
        }
        if (issue == null) {
            issue = openThread(universeId, respondent, delivery.recipient(), delivery.triggerId(), null);
            opened = true;
        }
        // 앞 판의 Issue 는 연 때 이미 알렸다 — 앞 판의 응답 줄에는 배달 표시가 없어 "첫 응답" 을 가를 수 없다.
        boolean firstResponse = !legacy
                && eventRepository.findFirstByTypeAndDetail(IssueEventType.COMMENTED, responseMark).isEmpty();
        // Issue 가 그 배달을 들지 않으면(보낼 때 줄을 남기지 못한 배달) 무엇에 대한 응답인지 댓글이 밝힌다.
        String line = holdsDelivery || trim(deliveryBody) == null ? text : text + "\n\n---\n" + trim(deliveryBody);
        IssueEvent event = recorder.record(issue, respondent, IssueEventType.COMMENTED, responseMark);
        textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, line);
        if (opened) {
            recorder.linkTrace(issue, workflowId);
        }
        if (vocId != null) {
            String ref = String.valueOf(vocId);
            linkRepository.save(IssueLink.builder().issueId(issue.getIssueId())
                    .type(IssueLinkType.VOC).refId(ref).build());
            recorder.record(issue, respondent, IssueEventType.LINKED, IssueRecorder.linkDetail(IssueLinkType.VOC, ref, null));
        }
        // 응답한 사람은 Issue 를 다루는 역할이 없어 스스로 다시 열 수 없다 — 닫힌 채 두면 늦은 응답이 목록에서 묻힌다.
        if (issue.isOpen()) {
            issue.touch();
        } else {
            issue.reopen();
            recorder.record(issue, respondent, IssueEventType.REOPENED, null);
        }
        if (firstResponse) {
            events.publishEvent(new IssueOpened(issue.getIssueId(), event.getCreatedAt()));
        }
        return issue.getIssueId();
    }

    /**
     * 받는 곳이나 Trigger 가 사라졌다 — 그것으로 묶인 열린 QuFeed Issue 를 닫는다(일을 마침). 이 뒤의 발송은 새 Issue 에 쌓인다.
     *
     * @param recipient null 이면 받는 곳으로 고르지 않는다
     * @param triggerId null 이면 Trigger 로 고르지 않는다
     * @return 닫은 수
     */
    public int endNotificationThreads(Long universeId, String actorId, String recipient, String triggerId) {
        requireUniverse(universeId);
        if (recipient == null && triggerId == null) {
            return 0;
        }
        Actor actor = new Actor(actorId, universeId, false);
        int closed = 0;
        for (Map.Entry<Issue, ThreadKey> e : threads(universeId).entrySet()) {
            ThreadKey k = e.getValue();
            boolean match = (recipient != null && k.recipient().equals(lowerName(recipient)))
                    || (triggerId != null && triggerId.equals(k.triggerId()));
            Issue issue = e.getKey();
            if (match && issue.isOpen()) {
                issue.close(IssueCloseReason.COMPLETED);
                recorder.record(issue, actor, IssueEventType.CLOSED, IssueCloseReason.COMPLETED.name());
                closed++;
            }
        }
        return closed;
    }

    /** 보낼 때 남긴 줄 하나 — {@code recipient} 는 그 Issue 를 묶은 받는 곳 이름(소문자)이고, 앞 판의 Issue 엔 없다. */
    public record SentLine(Long issueId, Long eventId, String key, LocalDateTime at, String recipient) {
    }

    /**
     * 이 Universe 의 QuFeed Issue 에 보낼 때 남긴 줄 — 최근 것부터. 보낸 그대로는 읽지 않는다({@link #sentOf}).
     *
     * @param onlyIssues null 이면 모든 QuFeed Issue
     */
    @Transactional(readOnly = true)
    public List<SentLine> sentLines(Long universeId, Collection<Long> onlyIssues) {
        requireUniverse(universeId);
        Map<Long, ThreadKey> keys = new LinkedHashMap<>();
        threads(universeId).forEach((issue, key) -> keys.put(issue.getIssueId(), key));
        List<Long> ids = onlyIssues == null
                ? issueRepository.findByUniverseIdAndKind(universeId, IssueKind.QUFEED).stream().map(Issue::getIssueId).toList()
                : onlyIssues.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<SentLine> out = new ArrayList<>();
        // QuFeed Issue 는 Universe 가 있는 동안 지워지지 않아 1000개를 넘는다 — 통째로 IN 에 넣으면 Oracle 이 실패한다.
        for (IssueEvent e : InListChunks.query(ids,
                chunk -> eventRepository.findByIssueIdInAndType(chunk, IssueEventType.COMMENTED))) {
            if (e.getDetail() != null && e.getDetail().startsWith(SENT_MARK)) {
                ThreadKey k = keys.get(e.getIssueId());
                out.add(new SentLine(e.getIssueId(), e.getIssueEventId(), e.getDetail().substring(SENT_MARK.length()),
                        e.getCreatedAt(), k == null ? null : k.recipient()));
            }
        }
        out.sort(Comparator.comparing(SentLine::eventId).reversed());
        return out;
    }

    /** 그 줄들이 든 보낸 그대로 — 줄 id 마다. 읽지 못한 글은 빈 채로 둔다. 계약: 범위를 보지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, QuFeedSent> sentOf(Collection<Long> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> texts = textStore.readBatch(TextStoreEntityType.ISSUE_EVENT,
                eventIds.stream().map(String::valueOf).toList(), SENT);
        Map<Long, QuFeedSent> out = new LinkedHashMap<>();
        for (Long id : eventIds) {
            out.put(id, sentText(id, texts.get(String.valueOf(id))).toSent());
        }
        return out;
    }

    /** 그 Issue 들의 응답 수 — 배달 key 마다. 계약: 범위를 보지 않는다. */
    @Transactional(readOnly = true)
    public Map<String, Integer> responseCounts(Collection<Long> issueIds) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (issueIds == null || issueIds.isEmpty()) {
            return out;
        }
        for (IssueEvent e : eventRepository.findByIssueIdInAndType(issueIds, IssueEventType.COMMENTED)) {
            if (e.getDetail() != null && e.getDetail().startsWith(RESPONSE_MARK)) {
                out.merge(e.getDetail().substring(RESPONSE_MARK.length()), 1, Integer::sum);
            }
        }
        return out;
    }

    /** 댓글 줄의 detail 로 그 줄이 보낸 알림이면 배달 key, 아니면 null. */
    public static String sentKeyOf(String detail) {
        return detail != null && detail.startsWith(SENT_MARK) ? detail.substring(SENT_MARK.length()) : null;
    }

    /** 댓글 줄의 detail 로 그 줄이 받은 사람의 응답이면 배달 key, 아니면 null. */
    public static String responseKeyOf(String detail) {
        return detail != null && detail.startsWith(RESPONSE_MARK) ? detail.substring(RESPONSE_MARK.length()) : null;
    }

    // 읽지 못한 글은 빈 채로 둔다 — 줄의 보낸 시각은 행에 있어 그 배달은 여전히 목록에 선다.
    private static SentText sentText(Long eventId, String raw) {
        if (raw != null) {
            try {
                return JsonMappers.DEFAULT.readValue(raw, SentText.class);
            } catch (JsonProcessingException e) {
                log.warn("QuFeed 줄 {} 의 보낸 글을 읽지 못해 빈 채로 둔다: {}", eventId, e.getMessage());
            }
        }
        return new SentText(null, null, null, null, null, 0, null, null, null, null);
    }

    /** text store(ISSUE_EVENT, "sent") 의 꼴 — 보낸 그대로. 시각은 ISO 문자열이다. */
    record SentText(String subject, String message, List<String> columns, List<String> columnNames,
                    List<List<String>> rows, long rowCount, String recipient, String sentAt, String workflowId,
                    String caller) {

        static SentText of(QuFeedSent s) {
            return new SentText(s.subject(), s.message(), s.columns(), s.columnNames(), s.rows(), s.rowCount(),
                    s.recipient(), s.sentAt() == null ? null : s.sentAt().toString(), s.workflowId(), s.caller());
        }

        QuFeedSent toSent() {
            LocalDateTime at = null;
            try {
                at = sentAt == null ? null : LocalDateTime.parse(sentAt);
            } catch (DateTimeParseException ignored) {
                // 꼴이 틀린 시각은 비운다 — 줄의 시각이 남는다.
            }
            return new QuFeedSent(subject, message, columns, columnNames, rows, rowCount, recipient, at, workflowId,
                    caller);
        }
    }

    /** QuFeed Issue 를 묶은 받는 곳(소문자)과 Trigger — Trigger 가 없으면 null. */
    record ThreadKey(String recipient, String triggerId) {
    }

    static String threadMark(String recipient, String triggerId) {
        return QUFEED_THREAD_MARK + (triggerId == null ? NO_TRIGGER : triggerId) + ":" + lowerName(recipient);
    }

    // 받는 곳 이름은 대소문자를 가리지 않는다(NotificationSettings#sameName) — 'Ops' 와 'ops' 가 한 Issue 다.
    private static String lowerName(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    // Trigger id 는 ':' 를 갖지 않아 첫 ':' 까지가 Trigger 다 — 받는 곳 이름은 ':' 를 가질 수 있다.
    private static ThreadKey threadKeyOf(String detail) {
        if (detail == null || !detail.startsWith(QUFEED_THREAD_MARK)) {
            return null;
        }
        String rest = detail.substring(QUFEED_THREAD_MARK.length());
        int at = rest.indexOf(':');
        if (at < 0) {
            return null;
        }
        String trigger = rest.substring(0, at);
        return new ThreadKey(rest.substring(at + 1), NO_TRIGGER.equals(trigger) ? null : trigger);
    }

    // 받는 곳마다 묶은 QuFeed Issue 와 그 묶음 — 앞 판의 Issue(배달 하나마다 연 것)는 빠진다.
    private Map<Issue, ThreadKey> threads(Long universeId) {
        List<Issue> feeds = issueRepository.findByUniverseIdAndKind(universeId, IssueKind.QUFEED);
        Map<Long, Issue> byId = new LinkedHashMap<>();
        feeds.forEach(i -> byId.put(i.getIssueId(), i));
        Map<Issue, ThreadKey> out = new LinkedHashMap<>();
        if (byId.isEmpty()) {
            return out;
        }
        for (IssueEvent e : InListChunks.query(byId.keySet(),
                chunk -> eventRepository.findByIssueIdInAndType(chunk, IssueEventType.CREATED))) {
            ThreadKey k = threadKeyOf(e.getDetail());
            if (k != null) {
                out.put(byId.get(e.getIssueId()), k);
            }
        }
        return out;
    }

    // 그 받는 곳과 Trigger 의 열린 Issue 중 가장 늦게 연 것. 운영자가 닫은 Issue 에는 더 쌓지 않는다 — 다음 발송이 새로 연다.
    private Issue currentThread(Long universeId, String recipient, String triggerId) {
        String mark = cut(threadMark(recipient, triggerId), DETAIL_MAX);
        for (IssueEvent e : eventRepository.findByTypeAndDetailOrderByIssueEventIdDesc(IssueEventType.CREATED, mark)) {
            Issue i = issueRepository.findById(e.getIssueId()).orElse(null);
            if (i != null && universeId.equals(i.getUniverseId()) && i.getKind() == IssueKind.QUFEED && i.isOpen()) {
                return i;
            }
        }
        return null;
    }

    private Issue openThread(Long universeId, Actor opener, String recipient, String triggerId, String triggerName) {
        Issue issue = issueRepository.save(Issue.builder()
                .universeId(universeId)
                .title(requireTitle(cutColumn(QuFeedIssueText.threadTitle(recipient, triggerName), TITLE_MAX)))
                .kind(IssueKind.QUFEED)
                .createdBy(opener.userId())
                .build());
        textStore.write(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), BODY,
                cut(QuFeedIssueText.threadBody(recipient, triggerId, triggerName), BODY_MAX));
        recorder.record(issue, opener, IssueEventType.CREATED, cut(threadMark(recipient, triggerId), DETAIL_MAX));
        return issue;
    }

    private Issue quFeedOf(Long universeId, IssueEventType type, String mark) {
        return eventRepository.findFirstByTypeAndDetail(type, mark)
                .flatMap(e -> issueRepository.findById(e.getIssueId()))
                .filter(i -> universeId.equals(i.getUniverseId()) && i.getKind() == IssueKind.QUFEED)
                .orElse(null);
    }
}
