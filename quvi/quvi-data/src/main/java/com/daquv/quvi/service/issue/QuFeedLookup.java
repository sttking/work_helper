package com.daquv.quvi.service.issue;

import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * QuFeed Issue 에 남은 보낸 알림을 찾고 읽는다 — agent 와 Orchestrator 의 ReadIssues 가 같은 답을 내게 여기서만 고른다. 단위는
 * Issue 가 아니라 그 안의 배달 한 줄이다. QuFeed 밖의 Issue 는 어느 길로도 내지 않는다. 읽을 수 있는 역할인지는 부르는 쪽이 판정했다.
 */
@Service
@Transactional(readOnly = true)
public class QuFeedLookup {

    public static final int PAGE_SIZE = 20;
    // 머리에 덧붙는 total·shown·next·notice 몫 — 배달을 고르기 전에 떼어 둔다.
    private static final int HEAD_ROOM = 600;
    public static final int PAGE_MAX = 200;
    private static final ZoneId KST = ProductZone.ZONE;
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** 인자가 틀렸다 — 메시지를 그대로 부른 쪽에 돌려준다. */
    public static class InvalidArgument extends RuntimeException {
        public InvalidArgument(String message) {
            super(message);
        }
    }

    /** {@code from}·{@code to} 는 KST 날짜(YYYY-MM-DD)이고 둘 다 포함한다. 빈 칸은 거르지 않는다. */
    public record Search(List<String> values, String column, String recipient, String from, String to, Integer page,
                         Integer size) {
    }

    /** 보낸 그대로를 든 배달 한 줄. */
    record Kept(Long issueId, String key, QuFeedSent sent) {
    }

    /** 값마다의 요약 — 그 값과 같은 칸을 가진 배달의 수와 처음·마지막. */
    record ValueSummary(String value, int count, LocalDateTime firstSentAt, LocalDateTime lastSentAt, Long lastIssueId,
                        Map<String, String> lastRow, String lastSentBy) {
    }

    private record Window(LocalDate from, LocalDate to, int page, int size) {
    }

    private final IssueService issueService;
    private final QuFeedThreadService threads;

    public QuFeedLookup(IssueService issueService, QuFeedThreadService threads) {
        this.issueService = issueService;
        this.threads = threads;
    }

    /**
     * {@code values} 가 있으면 값마다의 요약을, 없으면 거른 배달의 최신순 한 쪽과 전체 수를 준다.
     *
     * @throws InvalidArgument 날짜·쪽이 받는 꼴이 아니면
     */
    public ObjectNode search(Long universeId, Search q) {
        Window w = window(q.from(), q.to(), q.page(), q.size());
        String recipient = blankToNull(q.recipient());
        // 받는 곳·날짜는 줄의 값으로 거른다 — 보낸 글과 표는 값을 찾을 때와 보일 쪽에서만 읽는다.
        List<QuFeedThreadService.SentLine> matched = threads.sentLines(universeId, null).stream()
                .filter(l -> within(l.at(), l.recipient(), w.from(), w.to(), recipient)).toList();
        ObjectNode body = MAPPER.createObjectNode();
        List<String> values = nonBlank(q.values());
        if (!values.isEmpty()) {
            ArrayNode byValue = body.putArray("byValue");
            for (ValueSummary v : summarize(kept(matched), values, blankToNull(q.column()))) {
                ObjectNode o = byValue.addObject().put("value", v.value()).put("count", v.count());
                if (v.count() > 0) {
                    o.put("firstSentAt", iso(v.firstSentAt()));
                    o.put("lastSentAt", iso(v.lastSentAt()));
                    o.put("lastIssueId", v.lastIssueId());
                    o.put("lastSentBy", v.lastSentBy());
                    o.set("lastRow", MAPPER.valueToTree(v.lastRow()));
                }
            }
            return body;
        }
        List<Kept> shown = kept(matched.stream().skip((long) w.page() * w.size()).limit(w.size()).toList());
        Map<String, Integer> responses = threads.responseCounts(shown.stream().map(Kept::issueId).distinct().toList());
        ArrayNode items = body.putArray("notifications");
        for (Kept k : shown) {
            items.add(summaryOf(k).put("responses", responses.getOrDefault(k.key(), 0)));
        }
        body.put("total", matched.size());
        return body;
    }

    /**
     * 그 QuFeed Issue 마다 거른 배달(최신순 한 쪽, 보낸 그대로와 그 배달의 응답)과 그 기간의 다른 댓글. 이 Universe 의 QuFeed Issue 가
     * 아닌 id 는 있는지조차 밝히지 않고 그 칸에 오류를 싣는다.
     *
     * @param commentText false 면 응답과 댓글의 글을 싣지 않고 수만 준다 — 받은 사람이 쓴 글이 사람 없이 도는 turn 에 닿지 않게
     * @param skip        null 이면 0. 그 Issue 들에서 거른 배달 중 앞(최근)의 몇 건을 건너뛸지 — 앞 응답의 {@code next} 가 준다
     * @param charBudget  돌려줄 JSON 의 글자 수 상한 — 넘기 전에 멈추고, 남은 배달은 그 Issue 의 {@code next} 로, 닿지 못한 Issue 는
     *                    맨 앞의 {@code next} 로 이어 읽게 한다. 첫 Issue 의 첫 배달이나 배달 없는 첫 Issue 는 상한을 넘어도 싣는다
     *                    (그것만은 부르는 쪽의 글자 자르기가 나눈다)
     * @throws InvalidArgument 날짜·쪽이 받는 꼴이 아니면
     */
    public ObjectNode read(IssueService.Actor actor, List<Long> issueIds, String from, String to, Integer page,
                           Integer size, Integer skip, boolean commentText, int charBudget) {
        Window w = window(from, to, page, size);
        if (skip != null && skip < 0) {
            throw new InvalidArgument("skip starts at 0; got " + skip);
        }
        int passed = skip == null ? 0 : skip;
        List<Long> ids = issueIds == null ? List.of() : issueIds.stream().filter(Objects::nonNull).distinct().toList();
        ArrayNode items = MAPPER.createArrayNode();
        int left = charBudget - length(MAPPER.createObjectNode().set("issues", items));
        ObjectNode body = MAPPER.createObjectNode();
        for (int i = 0; i < ids.size(); i++) {
            Long id = ids.get(i);
            // 이 Issue 뒤에서 멈출 때 쓸 이어 읽을 자리를 먼저 떼어 둔다.
            int room = i + 1 == ids.size() ? left : left - length(notReached(ids.subList(i + 1, ids.size()), w, passed));
            IssueDto issue;
            try {
                issue = issueService.get(actor, id);
            } catch (BusinessException e) {
                issue = null;
            }
            boolean first = items.isEmpty();
            ObjectNode one = issue == null || !IssueKind.QUFEED.name().equals(issue.kind())
                    ? MAPPER.createObjectNode().put("issueId", id)
                            .put("error", "No QuFeed Issue in this Universe has this id.")
                    : readOne(actor.universeId(), issue, w, passed, commentText, room, first);
            // 아무것도 못 싣는 응답은 이어 읽을 수 없다 — 첫 Issue 는 넘쳐도 싣는다.
            if (one == null || !first && length(one) + 1 > room) {
                body = notReached(ids.subList(i, ids.size()), w, passed);
                break;
            }
            left -= length(one) + 1;
            items.add(one);
        }
        body.set("issues", items);
        return body;
    }

    // 글자가 다 차 싣지 못한 Issue 들과 그것을 읽을 인자. 첫 Issue 가 상한을 넘어 잘려도 남게 issues 보다 먼저 쓴다.
    private static ObjectNode notReached(List<Long> ids, Window w, int skip) {
        ObjectNode n = MAPPER.createObjectNode();
        putNext(n, ids, (int) Math.min((long) w.page() * w.size() + skip, Integer.MAX_VALUE), w);
        return n.put("notice", "The Issues in next did not fit in this response. "
                + "Read them with view sentIssues and the arguments in next (page left out).");
    }

    private static void putNext(ObjectNode n, List<Long> ids, int skip, Window w) {
        ObjectNode next = n.putObject("next");
        ArrayNode issueIds = next.putArray("issueIds");
        ids.forEach(issueIds::add);
        next.put("skip", skip);
        if (w.from() != null) {
            next.put("from", w.from().toString());
        }
        if (w.to() != null) {
            next.put("to", w.to().toString());
        }
    }

    // 배달은 통째로만 싣는다 — 글자 수에서 자르면 JSON 이 깨진 채 오고, 맨 뒤의 "더 있다" 는 말이 잘려 나간다. 몇 건을 싣는지와
    // 이어 읽을 자리(next)는 배달보다 먼저 쓴다: 모델은 앞부터 읽는다. 첫 Issue 가 아닌데 배달이 하나도 들어가지 않으면 null 이다.
    private ObjectNode readOne(Long universeId, IssueDto issue, Window w, int skip, boolean commentText,
                               int left, boolean first) {
        ObjectNode n = MAPPER.createObjectNode().put("issueId", issue.id()).put("state", issue.state())
                .put("title", issue.title());
        List<QuFeedThreadService.SentLine> all = threads.sentLines(universeId, List.of(issue.id()));
        List<IssueEventDto> events = issue.events() == null ? List.of() : issue.events();
        if (all.isEmpty()) {
            // 보낸 줄이 없는 Issue(배달 하나마다 연 앞 판의 것, 또는 응답이 연 것) — 본문과 댓글을 준다.
            n.put("body", issue.body());
            List<IssueEventDto> comments = events.stream()
                    .filter(e -> IssueEventType.COMMENTED.name().equals(e.type())).toList();
            // 앞 판의 응답 댓글에는 응답 표시가 없어 운영자 댓글과 가를 수 없다 — 글을 뺄 때는 모두 뺀다.
            if (commentText) {
                ArrayNode lines = n.putArray("comments");
                comments.forEach(e -> lines.add(commentOf(e)));
            } else {
                n.put("commentCount", comments.size());
            }
            return n;
        }
        List<QuFeedThreadService.SentLine> matched = all.stream()
                .filter(l -> within(l.at(), null, w.from(), w.to(), null)).toList();
        int start = (int) Math.min((long) w.page() * w.size() + skip, matched.size());
        List<Kept> page = kept(matched.stream().skip(start).limit(w.size()).toList());
        Set<String> held = all.stream().map(QuFeedThreadService.SentLine::key).collect(Collectors.toSet());
        Map<String, List<IssueEventDto>> responses = new LinkedHashMap<>();
        List<IssueEventDto> others = new ArrayList<>();
        for (IssueEventDto e : events) {
            if (!IssueEventType.COMMENTED.name().equals(e.type()) || QuFeedThreadService.sentKeyOf(e.detail()) != null) {
                continue;
            }
            String key = QuFeedThreadService.responseKeyOf(e.detail());
            // 이 Issue 가 들지 않은 배달의 응답은 달릴 배달이 없다 — 다른 댓글로 싣는다.
            if (key != null && held.contains(key)) {
                responses.computeIfAbsent(key, k -> new ArrayList<>()).add(e);
            } else if (within(e.createdAt(), null, w.from(), w.to(), null)) {
                others.add(e);
            }
        }
        // 머리(번호·상태·제목·수·next)와 댓글 몫을 먼저 떼어 두고, 남은 글자에 들어가는 배달만 싣는다.
        int room = left - length(n) - HEAD_ROOM;
        List<ObjectNode> fitted = new ArrayList<>();
        for (Kept k : page) {
            ObjectNode d = deliveryOf(k, responses.getOrDefault(k.key(), List.of()), commentText);
            int len = length(d) + 1;
            if (len > room && !(first && fitted.isEmpty())) {
                break;
            }
            fitted.add(d);
            room -= len;
        }
        if (fitted.isEmpty() && !page.isEmpty()) {
            return null;
        }
        int end = start + fitted.size();
        n.put("total", matched.size());
        n.put("shown", fitted.isEmpty() ? "none" : (start + 1) + "-" + end);
        if (end < matched.size()) {
            putNext(n, List.of(issue.id()), end, w);
            n.put("notice", "Showing Notifications " + (fitted.isEmpty() ? "none" : (start + 1) + "-" + end)
                    + " of " + matched.size() + ", newest first. " + (end - start < page.size()
                    ? "The rest did not fit in this response. " : "")
                    + "Read on with view sentIssues and the arguments in next (page left out).");
        }
        ArrayNode deliveries = n.putArray("notifications");
        fitted.forEach(deliveries::add);
        // 운영자·agent 의 댓글과 이 Issue 가 들지 않은 배달의 응답. 한 쪽 크기를 넘으면 최근 것만 남긴다.
        if (commentText) {
            ArrayNode lines = n.putArray("comments");
            List<IssueEventDto> latest = others.subList(Math.max(0, others.size() - w.size()), others.size());
            int kept = 0;
            for (int i = latest.size() - 1; i >= 0; i--) {
                ObjectNode c = commentOf(latest.get(i));
                int len = length(c) + 1;
                if (len > room) {
                    break;
                }
                lines.insert(0, c);
                room -= len;
                kept++;
            }
            if (kept < others.size()) {
                n.put("commentsOmitted", others.size() - kept);
            }
        } else {
            n.put("commentCount", others.size());
        }
        return n;
    }

    private static ObjectNode deliveryOf(Kept k, List<IssueEventDto> answered, boolean commentText) {
        QuFeedSent s = k.sent();
        ObjectNode d = summaryOf(k).put("message", s.message());
        d.set("columns", MAPPER.valueToTree(s.columns()));
        d.set("rows", MAPPER.valueToTree(s.rows()));
        if (s.truncated()) {
            d.put("truncated", true);
        }
        d.put("workflowId", s.workflowId());
        if (commentText) {
            ArrayNode r = d.putArray("responses");
            answered.forEach(e -> r.add(commentOf(e)));
        } else {
            d.put("responseCount", answered.size());
        }
        return d;
    }

    private static int length(ObjectNode node) {
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(node).length();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // 받은 순서 그대로 — 최근 것부터라 값의 "마지막" 이 앞의 것이다.
    private List<Kept> kept(List<QuFeedThreadService.SentLine> lines) {
        Map<Long, QuFeedSent> sent = threads.sentOf(lines.stream().map(QuFeedThreadService.SentLine::eventId).toList());
        List<Kept> out = new ArrayList<>();
        for (QuFeedThreadService.SentLine l : lines) {
            QuFeedSent s = sent.get(l.eventId());
            if (s != null) {
                out.add(new Kept(l.issueId(), l.key(), s.sentAt() == null ? s.withSentAt(l.at()) : s));
            }
        }
        return out;
    }

    private static ObjectNode commentOf(IssueEventDto e) {
        return MAPPER.createObjectNode().put("by", e.actorId()).put("byName", e.actorName())
                .put("at", e.createdAt() == null ? null : e.createdAt().toString()).put("body", e.body());
    }

    private static ObjectNode summaryOf(Kept k) {
        QuFeedSent s = k.sent();
        ObjectNode n = MAPPER.createObjectNode();
        n.put("issueId", k.issueId());
        n.put("sentAt", iso(s.sentAt()));
        n.put("sentBy", s.caller());
        n.put("recipient", s.recipient());
        n.put("subject", s.subject());
        n.put("rowCount", s.rowCount());
        return n;
    }

    /** @param sent 최근 것부터 */
    static List<ValueSummary> summarize(List<Kept> sent, List<String> values, String column) {
        List<ValueSummary> out = new ArrayList<>();
        for (String value : values) {
            int count = 0;
            Kept first = null;
            Kept last = null;
            List<String> lastRow = null;
            for (Kept k : sent) {
                List<String> row = matchingRow(k.sent(), value, column);
                if (row == null) {
                    continue;
                }
                count++;
                if (last == null) {
                    last = k;
                    lastRow = row;
                }
                first = k;
            }
            Map<String, String> named = null;
            if (lastRow != null) {
                named = new LinkedHashMap<>();
                List<String> columns = last.sent().columns();
                for (int i = 0; i < columns.size() && i < lastRow.size(); i++) {
                    named.put(columns.get(i), lastRow.get(i));
                }
            }
            out.add(new ValueSummary(value, count, first == null ? null : first.sent().sentAt(),
                    last == null ? null : last.sent().sentAt(), last == null ? null : last.issueId(), named,
                    last == null ? null : last.sent().caller()));
        }
        return out;
    }

    // 칸 값과 글자 그대로 같을 때만 — 부분 일치는 코드 앞자리가 수백 건에 걸린다.
    private static List<String> matchingRow(QuFeedSent s, String value, String column) {
        List<String> columns = s.columns() == null ? List.of() : s.columns();
        int only = column == null ? -1 : columns.indexOf(column);
        if (column != null && only < 0 && s.columnNames() != null) {
            only = s.columnNames().indexOf(column);
        }
        if (column != null && only < 0) {
            return null;
        }
        for (List<String> row : s.rows() == null ? List.<List<String>>of() : s.rows()) {
            if (only >= 0) {
                if (only < row.size() && Objects.equals(row.get(only), value)) {
                    return row;
                }
            } else if (row.contains(value)) {
                return row;
            }
        }
        return null;
    }

    /**
     * @param lineRecipient 그 줄을 든 Issue 를 묶은 받는 곳 이름(소문자). null 이면 받는 곳으로 고를 수 없는 줄이다
     * @param recipient     null 이면 받는 곳으로 거르지 않는다
     */
    static boolean within(LocalDateTime at, String lineRecipient, LocalDate from, LocalDate to, String recipient) {
        LocalDate day = at == null ? null : at.toLocalDate();
        if (day == null) {
            return false;
        }
        if (from != null && day.isBefore(from)) {
            return false;
        }
        if (to != null && day.isAfter(to)) {
            return false;
        }
        return recipient == null || recipient.strip().toLowerCase(Locale.ROOT).equals(lineRecipient);
    }

    private static Window window(String from, String to, Integer page, Integer size) {
        LocalDate f;
        LocalDate t;
        try {
            f = date(from);
            t = date(to);
        } catch (DateTimeParseException e) {
            throw new InvalidArgument("'from' and 'to' are dates as YYYY-MM-DD.");
        }
        int p = page == null ? 0 : page;
        int s = size == null ? PAGE_SIZE : size;
        if (p < 0) {
            throw new InvalidArgument("page starts at 0; got " + p);
        }
        if (s < 1 || s > PAGE_MAX) {
            throw new InvalidArgument("size is 1 to " + PAGE_MAX + "; got " + s);
        }
        return new Window(f, t, p, s);
    }

    private static String iso(LocalDateTime t) {
        return t == null ? null : t.atZone(KST).toOffsetDateTime().toString();
    }

    private static LocalDate date(String v) {
        return v == null || v.isBlank() ? null : LocalDate.parse(v.strip());
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    private static List<String> nonBlank(List<String> raw) {
        return raw == null ? List.of() : raw.stream().filter(v -> v != null && !v.isBlank()).toList();
    }
}
