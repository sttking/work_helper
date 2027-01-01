package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 알림 메일의 [응답하기] 로 남긴 응답은 그 받는 곳의 QuFeed Issue 에 댓글로 쌓인다. 보낼 때 남긴 줄이 없는
 *          배달이면 첫 응답이 응답한 사람 이름으로 Issue 를 열고 댓글에 그 배달의 근거를 붙이며, 같은 받는 곳의 다음 응답은 누가
 *          남기든 같은 Issue 의 댓글이 되고, 다른 받는 곳은 다른 Issue 다.
 *          닫힌 Issue 에 응답이 오면 다시 열린다. 신고 응답은 그 VOC 를 연결한다. 고른 행이 많아 글이 길어도 댓글과
 *          VOC Issue 의 본문은 고른 행과 그 뒤에 쓴 말을 자르지 않고 든다. QuFeed 는 다른 종류와 서로 바뀌지 않는다.
 *          지금 종류를 그대로 실은 수정은 종류 칸만 두고 나머지를 고치며, 수정 카드에도 종류 칸이 실리지 않는다.
 *
 * Rule: ISS-I14, ISS-C4, VOC-A5
 */
class NotificationResponseIssueTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_101L;
    private static final String KEY = "wf-qufeed:0:1762300800:생산관리팀";

    @Autowired private IssueService issueService;
    @Autowired private QuFeedThreadService quFeedThreads;
    @Autowired private WorkflowRepository workflowRepository;

    // 알림을 낸 run 의 turn — Issue 의 Trace 연결은 그 Universe 에서 답한 turn 만 가리킨다.
    @BeforeEach
    void sentRun() {
        LocalDateTime at = LocalDateTime.of(2026, 11, 5, 9, 0);
        workflowRepository.save(Workflow.builder().workflowId("wf-qufeed").workflowType(WorkflowType.NL2SQL)
                .userId("qufeed-owner").universeId(UNIVERSE).workflowStart(at).workflowEnd(at.plusMinutes(1))
                .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void 첫_응답이_QuFeed_Issue_를_열고_응답은_댓글로_남는다() {
        Long id = respond("resp-a", KEY, "[기록] 설비 수리 대기", null);

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.kind()).isEqualTo("QUFEED");
        assertThat(issue.state()).isEqualTo("OPEN");
        assertThat(issue.createdBy()).isEqualTo("resp-a");
        assertThat(issue.body()).startsWith("[Notification] 받는 곳 생산관리팀");
        assertThat(issue.links()).anyMatch(l -> "TRACE".equals(l.type()) && "wf-qufeed".equals(l.refId()));
        assertThat(comments(issue)).singleElement().satisfies(e -> {
            assertThat(e.actorId()).isEqualTo("resp-a");
            assertThat(e.body()).startsWith("[기록] 설비 수리 대기").contains("[Notification] 받는 곳 생산관리팀");
        });
    }

    @Test
    void 같은_받는_곳의_응답은_같은_Issue_에_쌓이고_다른_받는_곳은_다른_Issue_다() {
        Long first = respond("resp-a", KEY, "[기록] 원인 확인", null);
        Long second = respond("resp-b", KEY, "[기록] 다음 주 처리", null);
        Long nextDay = respond("resp-a", "wf-qufeed-2:0:1762387200:생산관리팀", "[기록] 다음 날 알림", null);
        Long other = quFeedThreads.respondToNotification(UNIVERSE, "resp-a",
                new QuFeedThreadService.QuFeedDelivery("wf-qufeed:0:1762300800:품질팀", "품질팀", null),
                "[Notification] 받는 곳 품질팀", "wf-qufeed", "[기록] 다른 받는 곳", null);

        assertThat(second).isEqualTo(first);
        assertThat(nextDay).isEqualTo(first);
        assertThat(other).isNotEqualTo(first);
        assertThat(comments(issueService.get(UNIVERSE, first))).extracting(IssueEventDto::actorId)
                .containsExactly("resp-a", "resp-b", "resp-a");
    }

    @Test
    void 닫힌_Issue_에_응답이_오면_응답한_사람_이름으로_다시_열린다() {
        Long id = respond("resp-a", KEY, "[기록] 원인 확인", null);
        issueService.close(new IssueService.Actor("qufeed-operator", UNIVERSE, false), id, "COMPLETED", null);

        respond("resp-b", KEY, "[기록] 다시 걸렸습니다", null);

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.state()).isEqualTo("OPEN");
        assertThat(issue.events()).anyMatch(e -> "REOPENED".equals(e.type()) && "resp-b".equals(e.actorId()));
    }

    @Test
    void 신고_응답은_그_VOC_를_연결하고_QuFeed_종류는_바뀌지_않는다() {
        Long id = respond("resp-a", KEY, "[신고]\n[사유] 틀린 숫자", 77L);

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.links()).anyMatch(l -> "VOC".equals(l.type()) && "77".equals(l.refId()));
        IssueService.Actor operator = new IssueService.Actor("qufeed-operator", UNIVERSE, false);
        assertThatThrownBy(() -> issueService.update(operator, id,
                new IssueUpdateRequest(null, "SEMANTIC_LAYER", null, null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, id).kind()).isEqualTo("QUFEED");
    }

    @Test
    void 고른_행이_많은_신고도_댓글과_VOC_Issue_에_고른_행과_쓴_말이_다_남는다() {
        String rows = IntStream.range(0, 1_500).mapToObj(i -> "LOT-" + i + " | 설비 점검 대기 중")
                .collect(Collectors.joining("\n"));
        String report = "[사유] 틀린 숫자\n\n[고른 행]\nLOT | 상태\n" + rows + "\n\n이미 출하된 LOT 입니다";
        assertThat(report.length()).isGreaterThan(IssueService.BODY_MAX);

        Long voc = issueService.openVoc(UNIVERSE, "resp-a", new IssueVoc(78L, "resp-a", null, null, "[Notification]"),
                "틀린 숫자", report, null, List.of(), null);
        Long id = respond("resp-a", KEY, "[신고]\n" + report, 78L);

        assertThat(issueService.get(UNIVERSE, voc).body()).isEqualTo(report);
        assertThat(comments(issueService.get(UNIVERSE, id))).singleElement()
                .satisfies(e -> assertThat(e.body()).startsWith("[신고]\n" + report)
                        .endsWith("[Notification] 받는 곳 생산관리팀"));
    }

    @Test
    void 지금_종류를_그대로_실은_수정은_종류를_두고_나머지를_고친다() {
        Long id = respond("resp-a", KEY, "[기록] 원인 확인", null);
        IssueService.Actor operator = new IssueService.Actor("qufeed-operator", UNIVERSE, false);

        IssueService.EditDraft draft = issueService.editDraft(operator, id,
                new IssueUpdateRequest("설비 수리 대기", "QUFEED", null, null, null, null), List.of());
        assertThat(draft.changes()).extracting(IssueService.EditChange::field).containsExactly("title");

        issueService.update(operator, id, new IssueUpdateRequest("설비 수리 대기", "qufeed", null, null, null, null));

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.title()).isEqualTo("설비 수리 대기");
        assertThat(issue.kind()).isEqualTo("QUFEED");
        assertThat(issue.events()).noneMatch(e -> "KIND_CHANGED".equals(e.type()));
    }

    private Long respond(String who, String key, String comment, Long vocId) {
        return quFeedThreads.respondToNotification(UNIVERSE, who, new QuFeedThreadService.QuFeedDelivery(key, "생산관리팀", null),
                "[Notification] 받는 곳 생산관리팀", "wf-qufeed", comment, vocId);
    }

    private static List<IssueEventDto> comments(IssueDto issue) {
        return issue.events().stream().filter(e -> "COMMENTED".equals(e.type())).toList();
    }
}
