package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;

/**
 * property — 한 대화가 낸 이벤트의 번호는 낸 순서대로 늘고, 저장된 이벤트 둘 사이의 라이브 전용 이벤트는 그 사이 번호를 받는다. 마지막으로 본
 * 번호보다 작은 번호는 다시 나가지 않는다.
 */
class SessionFeedTest {

    private static final OrchestratorEvent DELTA = new OrchestratorEvent.MessageDelta("t", "a", "x");

    @Test
    void numbersGrowInTheOrderEventsAreGivenAndLiveOnesFallBetweenStoredOnes() {
        SessionFeed feed = new SessionFeed();
        List<FeedEvent> got = new ArrayList<>();
        feed.subscribe(got::add);

        feed.publish(1L, new OrchestratorEvent.WorkflowStarted("t"), null);
        feed.publish(null, DELTA, null);
        feed.publish(null, DELTA, null);
        feed.publish(2L, new OrchestratorEvent.WorkflowCompleted("t", WorkflowStatus.COMPLETED, null), null);

        List<Long> seqs = got.stream().map(FeedEvent::seq).toList();
        assertThat(seqs).isSorted().doesNotHaveDuplicates();
        assertThat(got.get(0).seq()).isEqualTo(1L << SessionFeed.SUB_BITS);
        assertThat(seqs).filteredOn(s -> s > (1L << SessionFeed.SUB_BITS) && s < (2L << SessionFeed.SUB_BITS))
                .hasSize(3);
    }

    // 기다리던 질문이 열린 채 풀리면 턴은 다시 도는 중이다. 다른 카드가 아직 기다리면 그대로 묻는 중이다.
    @Test
    void aQuestionLeftOpenNoLongerMakesTheConversationAsk() {
        SessionFeed feed = new SessionFeed();
        List<String> states = new ArrayList<>();
        feed.subscribe(e -> {
            if (e.state() != null) {
                states.add(e.state());
            }
        });
        Entry.Question first = new Entry.Question("q1", "Which one?", List.of(), true);
        Entry.Question second = new Entry.Question("q2", "Which day?", List.of(), true);

        feed.publish(1L, new OrchestratorEvent.WorkflowStarted("t"), null);
        feed.publish(2L, new OrchestratorEvent.EntryStarted("t", first), null);
        feed.publish(3L, new OrchestratorEvent.EntryStarted("t", second), null);
        feed.publish(4L, new OrchestratorEvent.EntryCompleted("t", first.leftOpen()), null);
        assertThat(states).containsExactly("running", "asking", "asking");

        feed.publish(5L, new OrchestratorEvent.EntryCompleted("t", second.leftOpen()), null);
        assertThat(states).last().isEqualTo("running");
        feed.publish(6L, new OrchestratorEvent.EntryCompleted("t", second.leftOpen().answered("Monday")), null);
        assertThat(states).as("answered later, the turn's state is not touched").hasSize(4);
    }

    // 구독자마다 때를 따로 찍으면 같은 말이 두 사람에게 다른 때로 보인다.
    @Test
    void everyoneWatchingGetsTheSameTimeForOneEvent() {
        SessionFeed feed = new SessionFeed();
        List<FeedEvent> ada = new ArrayList<>();
        List<FeedEvent> bob = new ArrayList<>();
        feed.subscribe(new ViewerFeed("ada", 0, ada::add));
        feed.subscribe(new ViewerFeed("bob", 0, bob::add));
        long before = System.currentTimeMillis();

        feed.publish(1L, new OrchestratorEvent.WorkflowStarted("t"), null);
        feed.publish(null, DELTA, null);

        assertThat(ada).filteredOn(e -> e.event() != null).hasSize(2)
                .allSatisfy(e -> assertThat(e.at()).isGreaterThanOrEqualTo(before));
        assertThat(bob).extracting(FeedEvent::at).isEqualTo(ada.stream().map(FeedEvent::at).toList());
    }

    @Test
    void theNextLiveNumberIsAlwaysAboveWhatTheClientAlreadyHolds() {
        SessionFeed feed = new SessionFeed();
        feed.seedOnce(() -> 5);
        long held = (5L << SessionFeed.SUB_BITS) | 40;

        long next = feed.nextLive(held);

        assertThat(next).isGreaterThan(held);
        assertThat(feed.nextLive(0)).isGreaterThan(next);
    }

    @Test
    void whenTheSpaceBetweenTwoStoredEventsIsFullLiveOnlyEventsAreDroppedNotRenumbered() {
        SessionFeed feed = new SessionFeed();
        long last = 0;
        long dropped = 0;
        for (int i = 0; i < (1 << SessionFeed.SUB_BITS) + 5; i++) {
            long seq = feed.nextLive(0);
            if (seq < 0) {
                dropped++;
            } else {
                assertThat(seq).isGreaterThan(last);
                last = seq;
            }
        }

        assertThat(dropped).isGreaterThan(0);
        assertThat(last).isLessThan(1L << SessionFeed.SUB_BITS);
    }

    @Test
    void aSubscriberThatThrowsIsDroppedAndDoesNotStopTheOthers() {
        SessionFeed feed = new SessionFeed();
        List<FeedEvent> got = new ArrayList<>();
        feed.subscribe(e -> {
            throw new IllegalStateException("closed");
        });
        feed.subscribe(got::add);

        feed.publish(1L, new OrchestratorEvent.WorkflowStarted("t"), null);
        feed.publish(2L, new OrchestratorEvent.WorkflowStarted("t2"), null);

        assertThat(got).hasSize(2 + 2);
    }
}
