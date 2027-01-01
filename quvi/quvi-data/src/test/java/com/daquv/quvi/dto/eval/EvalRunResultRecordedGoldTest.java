package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.EvalRunResultDto.RecordedGold;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실행 결과에서 턴 k 의 gold 는 그 턴의 판정에 쓰인 gold 다. 멀티턴 결과의 top-level gold 는
 * 마지막 턴 것이라, 그것이 turn-0 gold 로 읽히면 케이스의 gold 와 엇갈린 짝을 견주게 된다.
 */
@DisplayName("실행 결과의 턴별 gold 는 그 턴의 판정에 쓰인 gold 다")
class EvalRunResultRecordedGoldTest {

    private static final List<ExecutionRewrite> DATE_0 =
            List.of(new ExecutionRewrite(ExecutionRewrite.Kind.DATE, "{{today}}", "2026-11-10", null));

    @Test
    @DisplayName("단일 턴 결과 — turn-0 은 top-level gold, 그 밖의 턴은 없다")
    void singleTurn_turn0IsTopLevel() {
        EvalRunResultDto dto = EvalRunResultDto.builder()
                .goldSql("SELECT 1").goldRewrites(DATE_0).build();

        assertThat(dto.recordedGold(0)).isEqualTo(new RecordedGold("SELECT 1", DATE_0));
        assertThat(dto.recordedGold(1)).isNull();
    }

    @Test
    @DisplayName("멀티턴 결과 — turn-0 은 top-level(마지막 턴) 이 아니라 turnResults 의 첫 턴 것이다")
    void multiTurn_turn0IsFirstTurnNotLast() {
        EvalRunResultDto dto = EvalRunResultDto.builder()
                .goldSql("SELECT last").goldRewrites(List.of())
                .turnResults(List.of(
                        TurnOutcome.builder().turnIndex(0).goldSql("SELECT first").goldRewrites(DATE_0).build(),
                        TurnOutcome.builder().turnIndex(1).goldSql("SELECT last").goldRewrites(List.of()).build()))
                .build();

        assertThat(dto.recordedGold(0)).isEqualTo(new RecordedGold("SELECT first", DATE_0));
        assertThat(dto.recordedGold(1)).isEqualTo(new RecordedGold("SELECT last", List.of()));
        assertThat(dto.recordedGold(2)).isNull();
    }
}
