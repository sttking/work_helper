package com.daquv.quvi.service.issue;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보낸 알림을 값으로 찾을 때 값은 보낸 표의 칸과 글자 그대로 같을 때만 걸리고(부분 일치 없음), 값마다 처음·마지막
 *          배달과 마지막에 보낸 그 행·보낸 사람을 돌려주며, 한 번도 보내지 않은 값은 0건이다. 열을 정하면 그 열에서만 찾고, 열은 표에
 *          보인 이름으로도 SQL 열 이름으로도 고를 수 있다. 받는 곳·날짜는 KST 의 보낸 날로 거른다.
 *
 * Rule: ISS-C13
 */
class QuFeedLookupTest {

    private static QuFeedLookup.Kept kept(long issueId, LocalDateTime at, String recipient, String caller,
                                          List<List<String>> rows) {
        return new QuFeedLookup.Kept(issueId, "key-" + issueId, new QuFeedSent("subject", "message", List.of("LOT", "type"),
                List.of("lot_no", "kind"), rows, rows.size(), recipient, at, "wf", caller));
    }

    // 최근 것부터 — 조회가 넘기는 순서다.
    private final List<QuFeedLookup.Kept> all = List.of(
            kept(3, LocalDateTime.of(2026, 11, 18, 9, 9), "team", "user2", List.of(List.of("A100", "long"))),
            kept(2, LocalDateTime.of(2026, 11, 17, 9, 5), "team", "user1",
                    List.of(List.of("A100", "defect"), List.of("B200", "long"))),
            kept(1, LocalDateTime.of(2026, 11, 12, 9, 0), "other", "user1", List.of(List.of("A100", "defect"))));

    @Test
    void aValueSummarisesEveryDeliveryThatCarriedIt() {
        QuFeedLookup.ValueSummary a = QuFeedLookup.summarize(all, List.of("A100"), null).get(0);

        assertThat(a.count()).isEqualTo(3);
        assertThat(a.firstSentAt()).isEqualTo(LocalDateTime.of(2026, 11, 12, 9, 0));
        assertThat(a.lastSentAt()).isEqualTo(LocalDateTime.of(2026, 11, 18, 9, 9));
        assertThat(a.lastIssueId()).isEqualTo(3L);
        assertThat(a.lastSentBy()).isEqualTo("user2");
        assertThat(a.lastRow()).containsEntry("LOT", "A100").containsEntry("type", "long");
    }

    @Test
    void onlyAnExactlyEqualCellMatchesAndAValueNeverSentCountsZero() {
        assertThat(QuFeedLookup.summarize(all, List.of("A10"), null).get(0).count()).isZero();
        assertThat(QuFeedLookup.summarize(all, List.of("C300"), null).get(0).count()).isZero();
        assertThat(QuFeedLookup.summarize(all, List.of("C300"), null).get(0).lastRow()).isNull();
    }

    @Test
    void aColumnNarrowsTheSearchByItsShownNameOrItsSqlName() {
        assertThat(QuFeedLookup.summarize(all, List.of("long"), "LOT").get(0).count()).isZero();
        assertThat(QuFeedLookup.summarize(all, List.of("long"), "type").get(0).count()).isEqualTo(2);
        assertThat(QuFeedLookup.summarize(all, List.of("A100"), "lot_no").get(0).count()).isEqualTo(3);
        assertThat(QuFeedLookup.summarize(all, List.of("A100"), "no_such_column").get(0).count()).isZero();
    }

    @Test
    void theDayAndTheRecipientFilterDeliveries() {
        LocalDate from = LocalDate.of(2026, 11, 17);

        assertThat(all.stream().filter(k -> within(k, from, null, null)).count()).isEqualTo(2);
        assertThat(all.stream().filter(k -> within(k, null, LocalDate.of(2026, 11, 12), null)).count()).isEqualTo(1);
        assertThat(all.stream().filter(k -> within(k, null, null, "other")).count()).isEqualTo(1);
        assertThat(all.stream().filter(k -> within(k, null, null, "nobody")).count()).isZero();
    }

    private static boolean within(QuFeedLookup.Kept k, LocalDate from, LocalDate to, String recipient) {
        return QuFeedLookup.within(k.sent().sentAt(), k.sent().recipient(), from, to, recipient);
    }
}
