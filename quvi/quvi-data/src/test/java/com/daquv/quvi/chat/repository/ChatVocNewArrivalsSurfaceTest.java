package com.daquv.quvi.chat.repository;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatVoc;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 새로 달린 답변은 신고자가 찾아가기 전에 드러난다. 아직 보지 않은 답변만 확인할 건수에
 *          든다 — 이미 본 답변과 이 표시가 생기기 전에 답변된 신고는 들지 않고, 신고자가 연 화면을 읽은 뒤에
 *          달린 답변은 그 열람으로 내려가지 않는다.
 *
 * Rule: VOC-C6, VOC-I12
 */
class ChatVocNewArrivalsSurfaceTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 987_655L;
    private static final String REPORTER = "new-arrivals-reporter";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 10, 12, 0, 0);

    @Autowired
    private ChatVocRepository chatVocRepository;

    @Test
    void onlyAnswersTheReporterHasNotSeen_countAsNew() {
        ChatVoc unseen = registeredAt(T0);
        unseen.markAnswered(T0.plusHours(1));
        ChatVoc seen = registeredAt(T0);
        seen.markAnswered(T0.plusHours(1));
        seen.markAnswerSeen(seen.getAnsweredAt());
        // 표시가 생기기 전에 저장된 행 — 지금의 답변은 늘 표시를 세우므로 공개 메서드로는 만들 수 없다.
        ChatVoc answeredBeforeTheMarkExisted = registeredAt(T0);
        ReflectionTestUtils.setField(answeredBeforeTheMarkExisted, "answeredAt", T0.plusHours(1));
        chatVocRepository.saveAll(List.of(unseen, seen, answeredBeforeTheMarkExisted));

        assertThat(chatVocRepository.countAnswerUnread(REPORTER, Boolean.TRUE)).isEqualTo(1L);
    }

    @Test
    void anAnswerThatLandsAfterWhatTheReporterWasShown_staysNew() {
        ChatVoc voc = registeredAt(T0);
        voc.markAnswered(T0.plusHours(1));
        LocalDateTime shown = voc.getAnsweredAt();
        voc.markAnswered(shown.plusSeconds(5));
        voc.markAnswerSeen(shown);
        chatVocRepository.save(voc);

        assertThat(chatVocRepository.countAnswerUnread(REPORTER, Boolean.TRUE)).isEqualTo(1L);
    }

    private static ChatVoc registeredAt(LocalDateTime at) {
        return ChatVoc.builder()
                .userId(REPORTER)
                .universeId(UNIVERSE)
                .workflowId("wf")
                .sessionId("sess")
                .registeredAt(at)
                .build();
    }
}
