package com.daquv.quviagent.runtime.tool;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11 VOC(#2719): Orchestrator 가 값을 채운 문장(card)을 답에 한 번 더 써서 같은 문장이 두 번
 * 나왔고, 그 중복이 다음 turn history 에 그대로 남았다. card 가 이미 보이는 같은 문장만 지우고 숫자는 건드리지 않는다.
 * quvi-data 의 같은 이름 시험을 옮긴 것이다.
 */
class DataResponseRefsTest {

    private static final List<Map<String, Object>> CARDS = List.of(
            Map.of("id", "dr_1", "text", "개최일수는 120일입니다."));

    @Test
    void aParagraphThatRepeatsTheCardSentenceIsDropped() {
        assertThat(DataResponseRefs.tidy("개최일수는 120일입니다.\n\n주말이 많았습니다.", CARDS))
                .isEqualTo("주말이 많았습니다.");
    }

    @Test
    void aParagraphThatStartsWithTheCardSentenceKeepsOnlyWhatFollows() {
        assertThat(DataResponseRefs.tidy("개최일수는 120일입니다. 주말이 많았습니다.", CARDS))
                .isEqualTo("주말이 많았습니다.");
    }

    @Test
    void aParagraphRepeatedRightAfterItselfIsKeptOnce() {
        assertThat(DataResponseRefs.tidy("같은 문장입니다.\n\n같은 문장입니다.\n\n다른 문장입니다.", List.of()))
                .isEqualTo("같은 문장입니다.\n\n다른 문장입니다.");
    }

    @Test
    void anUnknownOrRepeatedMarkerIsRemovedAndAKnownOneStays() {
        assertThat(DataResponseRefs.tidy("앞 [[data_response:dr_9]]\n\n[[data_response:dr_1]]\n\n[[data_response:dr_1]] 뒤", CARDS))
                .isEqualTo("앞\n\n[[data_response:dr_1]]\n\n뒤");
    }

    @Test
    void numbersTheModelWroteThatNoCardShowsAreLeftAlone() {
        assertThat(DataResponseRefs.tidy("합계는 6,002원입니다.", CARDS)).isEqualTo("합계는 6,002원입니다.");
    }

    @Test
    void aCodeBlockIsNotTouched() {
        String code = "```\na\n\na\n```";
        assertThat(DataResponseRefs.tidy(code, List.of())).isEqualTo(code);
    }

    @Test
    void historyWritesTheSentenceWhereTheMarkerStoodAndPutsUnpointedCardsFirst() {
        List<Map<String, Object>> cards = List.of(Map.of("id", "dr_1", "text", "A"), Map.of("id", "dr_2", "text", "B"));

        assertThat(DataResponseRefs.resolve("앞\n\n[[data_response:dr_2]]\n\n뒤", cards)).isEqualTo("A\n\n앞\n\nB\n\n뒤");
    }
}
