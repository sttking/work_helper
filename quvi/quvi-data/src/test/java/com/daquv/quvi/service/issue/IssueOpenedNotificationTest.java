package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationSettings;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Issue 가 열린 알림은 그 종류를 고른 받는 곳에만, 그 종류를 저장한 운영자 이름으로 가고, 번호·종류·Universe·
 *          열린 시각·제목·링크만 싣는다. VOC 는 제목이 신고 내용의 앞부분이라 제목 대신 사유를 싣고, 질문은 제목이 질문 그 자체라
 *          제목을 싣지 않으며, 본문은 어느 종류든 싣지 않는다. 그 알림을 보낸 것은 Issue 알림이다 — 저장한 운영자의 신원으로 문을
 *          부를 뿐 그 사람이 보낸 것이 아니다. QuFeed Issue 는 배달마다의 첫 응답이 열림이라, 열림마다 새 근거여서 중복 억제에
 *          걸리지 않고 같은 열림의 되풀이만 걸린다.
 *
 * Rule: ISS-I13, ISS-I8, VOC-I8, AU-I5
 */
class IssueOpenedNotificationTest {

    private static final String BASE = "https://quvi.example";
    private static final LocalDateTime OPENED = LocalDateTime.of(2026, 10, 31, 9, 30);

    @Test
    void 고른_종류의_받는_곳만_받는다() {
        NotificationSettings settings = new NotificationSettings();
        settings.getRecipients().add(recipient("ops", "admin1", "VOC", "BUSINESS_REQUEST"));
        settings.getRecipients().add(recipient("sl", "admin2", "SEMANTIC_LAYER"));
        settings.getRecipients().add(recipient("none", null));

        assertThat(IssueOpenedNotifier.subscribed(settings, IssueKind.VOC))
                .extracting(NotificationSettings.Recipient::getName).containsExactly("ops");
        assertThat(IssueOpenedNotifier.subscribed(settings, IssueKind.GOLD_SQL)).isEmpty();
    }

    @Test
    void 저장한_사람이_없는_Issue_알림은_부를_신원이_없어_받지_않는다() {
        NotificationSettings settings = new NotificationSettings();
        NotificationSettings.Recipient r = recipient("ops", "admin1", "VOC");
        r.getIssueAlert().setSavedBy(null);
        settings.getRecipients().add(r);

        assertThat(IssueOpenedNotifier.subscribed(settings, IssueKind.VOC)).isEmpty();
    }

    @Test
    void VOC_는_제목_대신_사유를_싣고_신고_내용은_싣지_않는다() {
        Issue voc = issue(7L, IssueKind.VOC, "데이터가 틀려요 — 매출 합계가 1,234,567 원으로 나옵니다");

        NotificationContent c = IssueOpenedNotifier.contentOf(voc, OPENED, "영업", "데이터가 틀려요", false, BASE);

        assertThat(c.evidence().columns()).contains("사유").doesNotContain("제목");
        assertThat(c.evidence().rows()).hasSize(1);
        assertThat(Arrays.asList(c.evidence().rows().get(0)))
                .contains("#7", "VOC", "영업", "데이터가 틀려요", BASE + "/admin/inbox/7");
        assertThat(everything(c)).doesNotContain("1,234,567");
    }

    @Test
    void VOC_에_사유가_없으면_제목_자리는_빈다() {
        Issue voc = issue(8L, IssueKind.VOC, "매출 합계가 1,234,567 원으로 나옵니다");

        NotificationContent c = IssueOpenedNotifier.contentOf(voc, OPENED, "영업", null, false, BASE);

        assertThat(everything(c)).doesNotContain("1,234,567");
    }

    @Test
    void VOC_가_아니면_제목을_싣는다() {
        Issue work = issue(9L, IssueKind.BUSINESS_REQUEST, "월별 매출 표 요청");

        NotificationContent c = IssueOpenedNotifier.contentOf(work, OPENED, "영업", null, false, BASE);

        assertThat(c.evidence().columns()).containsExactly("Issue", "종류", "Universe", "열린 시각", "제목", "링크");
        assertThat(Arrays.asList(c.evidence().rows().get(0))).contains("#9", "BUSINESS_REQUEST", "월별 매출 표 요청");
        assertThat(c.source()).isEqualTo("Issue BUSINESS_REQUEST");
    }

    @Test
    void 질문은_제목이_질문_그_자체라_제목을_싣지_않는다() {
        Issue question = issue(10L, IssueKind.SEMANTIC_LAYER, "주문 상태 값 'X' 는 취소인가요, 보류인가요?");

        NotificationContent c = IssueOpenedNotifier.contentOf(question, OPENED, "영업", null, true, BASE);

        assertThat(everything(c)).doesNotContain("주문 상태 값");
        assertThat(Arrays.asList(c.evidence().rows().get(0)))
                .contains("#10", "SEMANTIC_LAYER", "영업", BASE + "/admin/inbox/10");
    }

    @Test
    void 보낸_것은_Issue_알림이고_저장한_운영자가_아니다() {
        NotificationContent c = IssueOpenedNotifier.contentOf(issue(11L, IssueKind.VOC, "틀려요"), OPENED, "영업", null, false, BASE);

        assertThat(c.actor()).isEqualTo("issue-alert");
    }

    @Test
    void Issue_마다_다른_근거라_중복_억제에_서로_걸리지_않는다() {
        NotificationContent a = IssueOpenedNotifier.contentOf(issue(1L, IssueKind.GOLD_SQL, "같은 제목"), OPENED, "U", null, false, BASE);
        NotificationContent b = IssueOpenedNotifier.contentOf(issue(2L, IssueKind.GOLD_SQL, "같은 제목"), OPENED, "U", null, false, BASE);

        assertThat(a.evidence().sql()).isNotEqualTo(b.evidence().sql());
    }

    @Test
    void QuFeed_Issue_는_배달마다의_열림이_새_근거이고_같은_열림의_되풀이만_같은_근거다() {
        Issue feed = issue(12L, IssueKind.QUFEED, "ops");
        LocalDateTime first = LocalDateTime.of(2026, 11, 2, 8, 0);
        LocalDateTime second = LocalDateTime.of(2026, 11, 2, 14, 5);

        NotificationContent a = IssueOpenedNotifier.contentOf(feed, first, "U", null, false, BASE);
        NotificationContent again = IssueOpenedNotifier.contentOf(feed, first, "U", null, false, BASE);
        NotificationContent b = IssueOpenedNotifier.contentOf(feed, second, "U", null, false, BASE);

        // 문의 중복 억제는 SQL·행 수·행으로 근거를 가른다 — SQL 은 Issue 마다 같으니 행이 갈라야 한다.
        assertThat(b.evidence().sql()).isEqualTo(a.evidence().sql());
        assertThat(Arrays.asList(b.evidence().rows().get(0))).contains("2026-11-02 14:05");
        assertThat(b.evidence().rows().get(0)).isNotEqualTo(a.evidence().rows().get(0));
        assertThat(again.evidence().rows().get(0)).isEqualTo(a.evidence().rows().get(0));
    }

    private static String everything(NotificationContent c) {
        StringBuilder sb = new StringBuilder().append(c.subject()).append('\n').append(c.text());
        for (Object[] row : c.evidence().rows()) {
            sb.append('\n').append(Arrays.toString(row));
        }
        return sb.toString();
    }

    private static NotificationSettings.Recipient recipient(String name, String savedBy, String... kinds) {
        NotificationSettings.Recipient r = new NotificationSettings.Recipient();
        r.setId(name);
        r.setName(name);
        r.setChannel("mail");
        if (savedBy != null) {
            NotificationSettings.IssueAlert alert = new NotificationSettings.IssueAlert();
            alert.setKinds(List.of(kinds));
            alert.setSavedBy(savedBy);
            r.setIssueAlert(alert);
        }
        return r;
    }

    private static Issue issue(Long id, IssueKind kind, String title) {
        Issue issue = Issue.builder().universeId(1L).title(title).kind(kind).createdBy("u1")
                .createdAt(LocalDateTime.of(2026, 10, 31, 9, 30)).build();
        ReflectionTestUtils.setField(issue, "issueId", id);
        return issue;
    }
}
