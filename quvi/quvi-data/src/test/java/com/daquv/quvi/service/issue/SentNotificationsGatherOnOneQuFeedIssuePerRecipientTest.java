package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 의 Notification 이 받는 곳에 나가면 그 받는 곳과 보낸 Trigger 의 열린 QuFeed Issue 하나에 배달마다
 *          부른 사람 이름의 댓글 한 줄이 보낸 그대로(근거 행 전부)를 들고 쌓인다. 받는 곳이나 Trigger 가 다르면 다른 Issue 다. 보낸
 *          줄만 있는 Issue 는 열려 있어도 종류를 고르지 않은 목록에 서지 않고, 받은 사람이 응답하면 선다 — 담당자가 있어도 그 사람의
 *          메뉴 점은 "나에게 맡겨진 것" 목록과 같이 세어, 응답 전에는 세지 않고 응답하면 센다. 응답은 그 배달을 든 Issue 의
 *          댓글이 되고 닫혀 있으면 다시 연다. 운영자가 닫았거나 받는 곳·Trigger 가 사라져 닫힌 Issue 에는 더 쌓지 않고 다음 발송이
 *          새로 연다. Issue 가 열린 알림은 보낼 때가 아니라 배달마다 첫 응답에 한 번 나간다. 배달 하나마다 연 앞 판의 Issue 는 그
 *          배달의 응답을 계속 받는다. 보낸 그대로는 값으로 다시 찾히고, 다른 Universe 의 배달은 세지 않는다. Issue 를 읽으면
 *          그 Issue 가 들지 않은 배달의 응답도 다른 댓글로 나오고, 싣지 못하면 뺀 수에 든다. 여러 Issue 를 한 번에 읽은 응답은
 *          글자 상한을 넘지 않고, 자리가 없어 싣지 못한 Issue 는 Issue 들보다 먼저 적힌 이어 읽을 자리에 모두 남는다.
 *
 * Rule: ISS-C8, ISS-C13, ISS-I13, ISS-I14
 */
@RecordApplicationEvents
class SentNotificationsGatherOnOneQuFeedIssuePerRecipientTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_201L;
    private static final Long OTHER = 930_202L;
    private static final String TRIGGER = "11111111-2222-3333-4444-555555555555";

    @Autowired private IssueService issueService;
    @Autowired private QuFeedThreadService quFeedThreads;
    @Autowired private QuFeedLookup lookup;
    @Autowired private ApplicationEvents events;
    @Autowired private IssueRepository issueRepository;
    @Autowired private IssueEventRepository eventRepository;

    private final NotificationResponseLink link =
            new NotificationResponseLink(new byte[32], Clock.systemUTC(), new PublicBaseUrl("https://quvi.example"));

    @Test
    void deliveriesToOneRecipientAndTriggerGatherOnOneOpenIssue() {
        Long day1 = send(UNIVERSE, "wf-d1", "재무팀", TRIGGER, List.of(List.of("A100", "3")));
        Long day2 = send(UNIVERSE, "wf-d2", "재무팀", TRIGGER, List.of(List.of("A100", "4")));
        Long otherTrigger = send(UNIVERSE, "wf-d3", "재무팀", null, List.of(List.of("A100", "4")));
        Long otherRecipient = send(UNIVERSE, "wf-d4", "구매팀", TRIGGER, List.of(List.of("A100", "4")));

        assertThat(day2).isEqualTo(day1);
        assertThat(otherTrigger).isNotEqualTo(day1);
        assertThat(otherRecipient).isNotEqualTo(day1).isNotEqualTo(otherTrigger);
        IssueDto thread = issueService.get(UNIVERSE, day1);
        assertThat(thread.kind()).isEqualTo("QUFEED");
        assertThat(thread.state()).isEqualTo("OPEN");
        assertThat(thread.createdBy()).isEqualTo("caller1");
        assertThat(thread.events()).extracting(IssueEventDto::type).containsExactly("CREATED", "COMMENTED", "COMMENTED");
        assertThat(thread.events()).filteredOn(e -> "COMMENTED".equals(e.type()))
                .allSatisfy(e -> assertThat(e.actorId()).isEqualTo("caller1"));
        List<QuFeedThreadService.SentLine> lines = quFeedThreads.sentLines(UNIVERSE, List.of(day1));
        assertThat(lines).hasSize(2);
        QuFeedSent latest = quFeedThreads.sentOf(List.of(lines.get(0).eventId())).get(lines.get(0).eventId());
        assertThat(latest.rows()).containsExactly(List.of("A100", "4"));
        assertThat(latest.recipient()).isEqualTo("재무팀");
        assertThat(latest.caller()).isEqualTo("caller1");
        assertThat(latest.workflowId()).isEqualTo("wf-d2");
        assertThat(opened(day1)).as("보내는 것은 Issue 를 일거리로 열지 않는다").isZero();
    }

    @Test
    void anIssueWithOnlySentLinesStaysOffTheListUntilARecipientResponds() {
        NotificationResponseLink.Claims claims = claims(UNIVERSE, "wf-list", "재무팀", TRIGGER, 1);
        Long id = sendAs(claims, List.of(List.of("B200")));

        assertThat(listed(null)).doesNotContain(id);
        assertThat(listed("QUFEED")).as("종류를 고르면 보낸 줄만 있는 Issue 도 선다").contains(id);

        respond(claims, "resp-a", "[기록] 원인 확인");

        assertThat(listed(null)).contains(id);
    }

    @Test
    void anAssignedIssueWithOnlySentLinesIsCountedForItsAssigneeOnlyOnceItIsInTheirAssignedList() {
        IssueService.Actor operator = new IssueService.Actor("operator1", UNIVERSE, false);
        NotificationResponseLink.Claims claims = claims(UNIVERSE, "wf-assigned", "재무팀", TRIGGER, 1);
        Long id = sendAs(claims, List.of(List.of("B300")));
        long before = issueService.countOpenAssigned(operator);
        issueRepository.findById(id).orElseThrow().assign(operator.userId());

        assertThat(assignedToMe(operator)).doesNotContain(id);
        assertThat(issueService.countOpenAssigned(operator)).isEqualTo(before);

        respond(claims, "resp-a", "[기록] 원인 확인");

        assertThat(assignedToMe(operator)).contains(id);
        assertThat(issueService.countOpenAssigned(operator)).isEqualTo(before + 1);
    }

    @Test
    void aResponseGoesToTheIssueHoldingItsDeliveryAndReopensIt() {
        NotificationResponseLink.Claims first = claims(UNIVERSE, "wf-r1", "재무팀", TRIGGER, 1);
        Long held = sendAs(first, List.of(List.of("C300")));
        IssueService.Actor operator = new IssueService.Actor("operator1", UNIVERSE, true);
        issueService.close(operator, held, "COMPLETED", null);

        Long next = send(UNIVERSE, "wf-r2", "재무팀", TRIGGER, List.of(List.of("C301")));
        Long responded = respond(first, "resp-a", "[기록] 설비 수리 대기");

        assertThat(next).as("운영자가 닫은 Issue 에는 더 쌓지 않는다").isNotEqualTo(held);
        assertThat(responded).as("응답은 그 배달을 든 Issue 로 간다").isEqualTo(held);
        IssueDto reopened = issueService.get(UNIVERSE, held);
        assertThat(reopened.state()).isEqualTo("OPEN");
        assertThat(reopened.events()).anyMatch(e -> "REOPENED".equals(e.type()) && "resp-a".equals(e.actorId()));
        assertThat(reopened.events()).filteredOn(e -> QuFeedThreadService.responseKeyOf(e.detail()) != null)
                .singleElement().satisfies(e -> assertThat(e.body()).isEqualTo("[기록] 설비 수리 대기"));
    }

    @Test
    void theOpenedNoticeFiresOnEachDeliverysFirstResponseOnly() {
        NotificationResponseLink.Claims day1 = claims(UNIVERSE, "wf-n1", "재무팀", TRIGGER, 1);
        NotificationResponseLink.Claims day2 = claims(UNIVERSE, "wf-n2", "재무팀", TRIGGER, 1);
        Long id = sendAs(day1, List.of(List.of("D400")));
        sendAs(day2, List.of(List.of("D401")));
        issueService.comment(new IssueService.Actor("operator1", UNIVERSE, true), id, "agent 가 남긴 분석");

        assertThat(opened(id)).isZero();

        respond(day1, "resp-a", "[기록] 원인 확인");
        respond(day1, "resp-b", "[기록] 다음 주 처리");
        respond(day2, "resp-a", "[기록] 다음 날 알림도 같은 원인");

        assertThat(opened(id)).isEqualTo(2);
    }

    @Test
    void aRecipientOrTriggerGoneClosesItsIssueAndTheNextSendOpensANewOne() {
        Long byName = send(UNIVERSE, "wf-e1", "Ops", null, List.of(List.of("E500")));
        Long byTrigger = send(UNIVERSE, "wf-e2", "구매팀", TRIGGER, List.of(List.of("E500")));
        Long untouched = send(UNIVERSE, "wf-e3", "구매팀", null, List.of(List.of("E500")));

        assertThat(quFeedThreads.endNotificationThreads(UNIVERSE, "admin1", "ops", null)).isEqualTo(1);
        assertThat(quFeedThreads.endNotificationThreads(UNIVERSE, "admin1", null, TRIGGER)).isEqualTo(1);

        assertThat(issueService.get(UNIVERSE, byName).state()).isEqualTo("CLOSED");
        assertThat(issueService.get(UNIVERSE, byTrigger).state()).isEqualTo("CLOSED");
        assertThat(issueService.get(UNIVERSE, untouched).state()).isEqualTo("OPEN");
        assertThat(send(UNIVERSE, "wf-e4", "Ops", null, List.of(List.of("E501")))).isNotEqualTo(byName);
    }

    @Test
    void anIssueOpenedPerDeliveryBeforeKeepsTakingThatDeliverysResponses() {
        NotificationResponseLink.Claims claims = claims(UNIVERSE, "wf-legacy", "재무팀", null, 1);
        Issue legacy = issueRepository.save(Issue.builder().universeId(UNIVERSE).title("Notification 응답 — 재무팀")
                .kind(IssueKind.QUFEED).createdBy("resp-old").build());
        eventRepository.save(IssueEvent.builder().issueId(legacy.getIssueId()).type(IssueEventType.CREATED)
                .actorId("resp-old").detail(QuFeedThreadService.QUFEED_MARK + claims.notificationKey()).build());

        Long responded = respond(claims, "resp-a", "[기록] 이어서 확인");

        assertThat(responded).isEqualTo(legacy.getIssueId());
        assertThat(opened(legacy.getIssueId())).as("앞 판의 Issue 는 열릴 때 이미 알렸다").isZero();
    }

    @Test
    void whatWasSentIsFoundByValueWithinItsUniverseOnly() {
        send(UNIVERSE, "wf-v1", "재무팀", TRIGGER, List.of(List.of("F600", "3")));
        send(UNIVERSE, "wf-v2", "구매팀", TRIGGER, List.of(List.of("F600", "5")));
        send(OTHER, "wf-v3", "재무팀", TRIGGER, List.of(List.of("F600", "9")));

        ObjectNode found = lookup.search(UNIVERSE, new QuFeedLookup.Search(List.of("F600", "Z999"), "lot_no", null,
                null, null, null, null));
        ObjectNode one = lookup.search(UNIVERSE, new QuFeedLookup.Search(List.of("F600"), null, "재무팀",
                null, null, null, null));

        assertThat(found.path("byValue").get(0).path("count").asInt()).isEqualTo(2);
        assertThat(found.path("byValue").get(1).path("count").asInt()).isZero();
        assertThat(one.path("byValue").get(0).path("count").asInt()).isEqualTo(1);
    }

    @Test
    void aResponseToADeliveryTheIssueDoesNotHoldIsReadAmongItsOtherComments() {
        NotificationResponseLink.Claims kept = claims(UNIVERSE, "wf-u1", "재무팀", TRIGGER, 1);
        Long id = sendAs(kept, List.of(List.of("G700")));
        respond(kept, "resp-a", "[기록] 든 배달의 응답");
        NotificationResponseLink.Claims notKept = claims(UNIVERSE, "wf-u2", "재무팀", TRIGGER, 1);
        assertThat(respond(notKept, "resp-b", "[기록] 들지 않은 배달의 응답")).isEqualTo(id);

        ObjectNode one = readOne(id, null, true);

        assertThat(one.path("notifications")).hasSize(1);
        assertThat(one.path("notifications").get(0).path("responses")).singleElement()
                .satisfies(c -> assertThat(c.path("body").asText()).isEqualTo("[기록] 든 배달의 응답"));
        assertThat(one.path("comments")).singleElement()
                .satisfies(c -> assertThat(c.path("body").asText()).startsWith("[기록] 들지 않은 배달의 응답"));
        assertThat(readOne(id, null, false).path("commentCount").asInt()).isEqualTo(1);

        respond(notKept, "resp-a", "[기록] 이어진 응답");

        assertThat(readOne(id, 1, true).path("commentsOmitted").asInt()).isEqualTo(1);
    }

    @Test
    void issuesThatDoNotFitAreNamedBeforeTheIssuesAndReadOnFromThere() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            for (int day = 0; day < 3; day++) {
                ids.add(send(UNIVERSE, "wf-m" + i + "-" + day, "받는 곳 " + i, TRIGGER, List.of(List.of("x".repeat(900), "3"))));
            }
        }
        List<Long> asked = ids.stream().distinct().toList();

        List<Long> begun = new ArrayList<>();
        List<Long> rest = asked;
        while (!rest.isEmpty()) {
            ObjectNode body = readAll(rest, 5_000);
            assertThat(body.toString().length()).isLessThanOrEqualTo(5_000);
            assertThat(body.path("issues")).isNotEmpty()
                    .allSatisfy(one -> assertThat(one.path("notifications")).isNotEmpty());
            body.path("issues").forEach(one -> begun.add(one.path("issueId").asLong()));
            if (body.has("next")) {
                assertThat(body.fieldNames().next()).isEqualTo("next");
            }
            rest = idsIn(body);
        }

        assertThat(begun).isEqualTo(asked);
    }

    @Test
    void anIssueWithoutDeliveriesUsesTheSameRoomSoTheNextIssuesDeliveryIsNotCut() {
        Long opened = respond(claims(UNIVERSE, "wf-long", "영업팀", TRIGGER, 1), "resp-a", "가".repeat(3_000));
        Long sent = send(UNIVERSE, "wf-after", "재무팀", TRIGGER, List.of(List.of("x".repeat(2_000), "3")));

        ObjectNode body = readAll(List.of(opened, sent), 4_500);

        assertThat(body.toString().length()).isLessThanOrEqualTo(4_500);
        assertThat(body.path("issues")).singleElement()
                .satisfies(one -> assertThat(one.path("issueId").asLong()).isEqualTo(opened));
        assertThat(idsIn(body)).containsExactly(sent);
        assertThat(readAll(List.of(sent), 4_500).path("issues").get(0).path("notifications")).hasSize(1);
    }

    private ObjectNode readAll(List<Long> issueIds, int charBudget) {
        return lookup.read(new IssueService.Actor("operator1", UNIVERSE, true), issueIds, null, null, null, null, null,
                true, charBudget);
    }

    private static List<Long> idsIn(ObjectNode body) {
        List<Long> ids = new ArrayList<>();
        body.path("next").path("issueIds").forEach(id -> ids.add(id.asLong()));
        return ids;
    }

    private ObjectNode readOne(Long issueId, Integer size, boolean commentText) {
        return (ObjectNode) lookup.read(new IssueService.Actor("operator1", UNIVERSE, true), List.of(issueId), null, null,
                null, size, null, commentText, 20_000).path("issues").get(0);
    }

    private Long send(Long universeId, String workflowId, String recipient, String triggerId, List<List<String>> rows) {
        return sendAs(claims(universeId, workflowId, recipient, triggerId, rows.size()), rows);
    }

    private NotificationResponseLink.Claims claims(Long universeId, String workflowId, String recipient,
                                                   String triggerId, int rows) {
        return link.claims(universeId, workflowId, 0, rows, recipient, "caller1", null, triggerId);
    }

    private Long sendAs(NotificationResponseLink.Claims c, List<List<String>> rows) {
        QuFeedSent sent = new QuFeedSent("재고 알림", "두 건입니다", List.of("LOT", "일수"), List.of("lot_no", "days"), rows,
                rows.size(), c.recipient(), LocalDateTime.now(), c.workflowId(), c.caller());
        return quFeedThreads.recordSentNotification(c.universeId(), c.caller(),
                new QuFeedThreadService.QuFeedDelivery(c.notificationKey(), c.recipient(), c.sentByTriggerId()), "재고 Trigger",
                QuFeedIssueText.body(c.recipient(), c.sentAt(), c.caller(), sent.subject(), sent.message(),
                        sent.columns(), List.of(), null), sent);
    }

    // 응답은 메일 링크를 연 쪽이 그 링크의 대상으로 부른다 — 서명을 지난 대상이 같은 key 와 받는 곳·Trigger 를 내야 한다.
    private Long respond(NotificationResponseLink.Claims sent, String who, String comment) {
        String url = link.url(sent);
        NotificationResponseLink.Claims opened = link.verify(url.substring(url.indexOf("?t=") + 3)).orElseThrow();
        return quFeedThreads.respondToNotification(opened.universeId(), who,
                new QuFeedThreadService.QuFeedDelivery(opened.notificationKey(), opened.recipient(), opened.sentByTriggerId()),
                "[Notification] 받는 곳 " + opened.recipient(), opened.workflowId(), comment, null);
    }

    private List<Long> listed(String kind) {
        return issueService.search(UNIVERSE, new IssueService.Search(null, kind, null, null, null, null, null, null,
                false), 0, 200).content().stream().map(IssueDto::id).toList();
    }

    // "나에게 맡겨진 것" 이 보내는 조건 그대로 — 종류를 고르지 않는다.
    private List<Long> assignedToMe(IssueService.Actor actor) {
        return issueService.search(actor, new IssueService.Search("OPEN", null, actor.userId(), null, null, null, null,
                null, true), 0, 200).content().stream().map(IssueDto::id).toList();
    }

    private long opened(Long issueId) {
        return events.stream(IssueService.IssueOpened.class).filter(e -> e.issueId().equals(issueId)).count();
    }
}
