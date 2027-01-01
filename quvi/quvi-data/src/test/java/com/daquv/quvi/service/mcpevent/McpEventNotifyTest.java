package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 같은 상태가 이어지면 다시 알리지 않는다. "새로 맞을 때" 는 안 맞음→맞음 으로 넘어갈 때 한 번, "새 행마다" 는
 * 키 칸 값을 처음 보는 행이 있을 때만 그 행들로 알린다. 구독한 뒤 첫 확인은 아무것도 보지 않은 상태에서의 변화로 센다.
 * 알림을 만들지 못한 확인은 상태를 옮기지 않는다 — 옮기면 그 행은 알리지 않은 채 본 것이 된다. 날짜는 결과에 보이는 글자로 싣는다.
 *
 * Rule: MEV-I3
 */
class McpEventNotifyTest {

    @Test
    void becomesMetNotifiesOncePerTransition() {
        McpEventCondition c = condition(McpEventCondition.Notify.BECOMES_MET);
        McpEventSubscription s = new McpEventSubscription();

        assertThat(McpEventJudge.judge(c, s, outcome("A", "B"))).isPresent(); // 첫 확인에 맞음 = 변화
        assertThat(McpEventJudge.judge(c, s, outcome("A", "B", "C"))).isEmpty(); // 계속 맞음 — 다시 알리지 않는다
        assertThat(McpEventJudge.judge(c, s, outcome())).isEmpty(); // 안 맞음으로 — 알릴 것 없음
        assertThat(McpEventJudge.judge(c, s, outcome("D")).orElseThrow().path("rowCount").asInt()).isEqualTo(1);
    }

    @Test
    void newRowsNotifiesOnlyTheRowsWhoseKeyWasNotSeen() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        McpEventSubscription s = new McpEventSubscription();

        assertThat(McpEventJudge.judge(c, s, outcome("A", "B")).orElseThrow().path("rowCount").asInt()).isEqualTo(2);
        assertThat(McpEventJudge.judge(c, s, outcome("A", "B"))).isEmpty(); // 같은 행이 이어진다
        var third = McpEventJudge.judge(c, s, outcome("B", "C")).orElseThrow();
        assertThat(third.path("rowCount").asInt()).isEqualTo(1);
        assertThat(third.path("rows").get(0).get(0).asText()).isEqualTo("C");
        assertThat(McpEventJudge.judge(c, s, outcome())).isEmpty();
        assertThat(McpEventJudge.judge(c, s, outcome("A"))).isEmpty(); // 사라졌다 돌아온 행은 새 행이 아니다
    }

    @Test
    void aBinaryKeyReadAgainIsTheSameKey() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        McpEventSubscription s = new McpEventSubscription();

        assertThat(McpEventJudge.judge(c, s, binaryOutcome(new byte[]{1, 2}))).isPresent();
        // 드라이버는 읽을 때마다 새 배열을 준다
        assertThat(McpEventJudge.judge(c, s, binaryOutcome(new byte[]{1, 2}))).isEmpty();
        var third = McpEventJudge.judge(c, s, binaryOutcome(new byte[]{1, 2}, new byte[]{1, 3})).orElseThrow();
        assertThat(third.path("rowCount").asInt()).as("길이가 같은 다른 값은 새 행이다").isEqualTo(1);
    }

    @Test
    void aRowThatStaysInTheResultIsNeverForgottenWhileNewKeysKeepArriving() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        McpEventSubscription s = new McpEventSubscription();
        assertThat(McpEventJudge.judge(c, s, outcome("stable"))).isPresent();
        for (int round = 0; round < 3; round++) {
            String[] keys = new String[McpEventJudge.MAX_SEEN_KEYS];
            keys[0] = "stable";
            for (int i = 1; i < keys.length; i++) keys[i] = "r" + round + "-" + i;
            int fresh = McpEventJudge.judge(c, s, outcome(keys)).orElseThrow().path("rowCount").asInt();
            assertThat(fresh).as("round %d", round).isEqualTo(keys.length - 1); // stable 은 매번 새 행이 아니다
        }
        assertThat(McpEventJudge.judge(c, s, outcome("stable"))).isEmpty(); // 계속 있던 행은 새 행이 아니다
        assertThat(s.getSeenKeys()).hasSizeLessThanOrEqualTo(McpEventJudge.MAX_SEEN_KEYS);
    }

    @Test
    void aMissingKeyColumnIsACheckFailureNotANotification() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        c.setKeyColumn("nope");
        McpEventSubscription s = new McpEventSubscription();
        assertThatThrownBy(() -> McpEventJudge.judge(c, s, outcome("A"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(s.getSeenKeys()).isEmpty();
    }

    @Test
    void aNotificationCarriesAtMostFiftyRows() {
        McpEventCondition c = condition(McpEventCondition.Notify.BECOMES_MET);
        String[] keys = new String[70];
        for (int i = 0; i < keys.length; i++) keys[i] = "k" + i;
        var data = McpEventJudge.judge(c, new McpEventSubscription(), outcome(keys)).orElseThrow();
        assertThat(data.path("rowCount").asInt()).isEqualTo(70);
        assertThat(data.path("rows").size()).isEqualTo(50);
        assertThat(data.path("rowsTruncated").asBoolean()).isTrue();
    }

    @Test
    void aDateCellIsWrittenAsResultsShowIt_notAsAnEpochNumber() {
        McpEventCondition c = condition(McpEventCondition.Notify.BECOMES_MET);
        McpEventJudge.Outcome dated = new McpEventJudge.Outcome(List.of("item", "due"),
                List.<Object[]>of(new Object[]{"A", Timestamp.valueOf("2024-03-01 00:00:00")}), false);

        var data = McpEventJudge.judge(c, new McpEventSubscription(), dated).orElseThrow();

        assertThat(data.path("rows").get(0).get(1).asText()).isEqualTo("2024-03-01");
    }

    @Test
    void aJavaTimeCellStillNotifies() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        McpEventSubscription s = new McpEventSubscription();
        McpEventJudge.Outcome dated = new McpEventJudge.Outcome(List.of("item", "due"),
                List.<Object[]>of(new Object[]{"A", LocalDateTime.of(2024, 3, 1, 13, 45)}), false);

        var data = McpEventJudge.judge(c, s, dated).orElseThrow();

        assertThat(data.path("rows").get(0).get(1).asText()).isEqualTo("2024-03-01 13:45");
    }

    @Test
    void aCheckWhosePayloadCannotBeWrittenMovesNoState() {
        McpEventCondition c = condition(McpEventCondition.Notify.NEW_ROWS);
        McpEventSubscription s = new McpEventSubscription();
        McpEventJudge.Outcome unwritable = new McpEventJudge.Outcome(List.of("item", "blob"),
                List.<Object[]>of(new Object[]{"A", new Object()}), false);

        assertThatThrownBy(() -> McpEventJudge.judge(c, s, unwritable)).isInstanceOf(IllegalArgumentException.class);
        assertThat(s.getSeenKeys()).as("알리지 못한 행을 본 것으로 남기지 않는다").isNullOrEmpty();
        assertThat(s.getLastMet()).isNull();
    }

    private static McpEventCondition condition(McpEventCondition.Notify notify) {
        McpEventCondition c = new McpEventCondition();
        c.setName("stock.low");
        c.setNotifyOn(notify);
        c.setKeyColumn("item");
        c.setPayload(McpEventCondition.Payload.ROWS);
        return c;
    }

    private static McpEventJudge.Outcome outcome(String... keys) {
        List<Object[]> rows = new ArrayList<>();
        for (String k : keys) rows.add(new Object[]{k, 1});
        return new McpEventJudge.Outcome(List.of("item", "qty"), rows, false);
    }

    private static McpEventJudge.Outcome binaryOutcome(byte[]... keys) {
        List<Object[]> rows = new ArrayList<>();
        for (byte[] k : keys) rows.add(new Object[]{k, 1});
        return new McpEventJudge.Outcome(List.of("item", "qty"), rows, false);
    }
}
