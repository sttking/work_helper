package com.daquv.quvi.chat.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 신고의 차례는 마지막에 말한 쪽이 쥔다. 답변 뒤의 답글은 답변과 같은 초에 오거나 답글을 찍는
 *          시계가 뒤처져 있어도, 초 단위로 저장하는 DB 에서까지 운영자 차례로 돌려놓는다. 답글 뒤의 답변은 시계가
 *          뒤처져 있어도 신고자 차례로 넘긴다.
 *
 * Rule: VOC-C3, VOC-C11
 */
class ChatVocTurnFollowsLastSpeakerTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 10, 12, 0, 0);

    @Test
    void aNewVoc_waitsForTheOperator_withoutAReplyHavingArrived() {
        ChatVoc voc = registered();

        assertThat(voc.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
        assertThat(voc.replyArrived()).isFalse();
    }

    @Test
    void aReplyInTheSameSecondAsTheAnswer_handsTheTurnBack_evenStoredToTheSecond() {
        ChatVoc voc = registered();
        voc.markAnswered(T0.plusNanos(700_000_000));
        voc.markReplied(T0.plusNanos(900_000_000));

        assertThat(voc.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
        assertThat(voc.replyArrived()).isTrue();
        assertThat(voc.getRepliedAt().truncatedTo(ChronoUnit.SECONDS))
                .isAfter(voc.getAnsweredAt().truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void aReplyStampedBeforeTheAnswer_stillHandsTheTurnBack() {
        ChatVoc voc = registered();
        voc.markAnswered(T0.plusSeconds(5));
        voc.markReplied(T0.plusSeconds(3));

        assertThat(voc.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
        assertThat(voc.replyArrived()).isTrue();
    }

    @Test
    void aReplyLaterThanTheFloor_keepsItsOwnTime() {
        ChatVoc voc = registered();
        voc.markAnswered(T0);
        voc.markReplied(T0.plusMinutes(2));

        assertThat(voc.getRepliedAt()).isEqualTo(T0.plusMinutes(2));
        assertThat(voc.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
    }

    @Test
    void anAnswerStampedBeforeTheReply_stillEndsTheOperatorsTurn() {
        ChatVoc voc = registered();
        voc.markReplied(T0.plusSeconds(5));
        voc.markAnswered(T0.plusSeconds(3));

        assertThat(voc.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(voc.replyArrived()).isFalse();
    }

    private static ChatVoc registered() {
        return ChatVoc.builder().userId("reporter").universeId(1L).registeredAt(T0).build();
    }
}
