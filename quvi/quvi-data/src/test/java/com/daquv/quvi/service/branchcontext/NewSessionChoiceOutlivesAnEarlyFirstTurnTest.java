package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.service.agentcustomcontext.CustomContextSelection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — New session 이 고른 custom memory·skill 선택은 첫 turn 이 session 키에 영속하기 전에 끝나도(Universe
 * 없음·입력 차단·시작 중 중지) 접속에 남아, 그 session 의 다음 turn 이 다시 들고 간다. Branch 선택이 같은 끝을 견디는 것과 같다.
 *

 */
class NewSessionChoiceOutlivesAnEarlyFirstTurnTest {

    private static final CustomContextSelection CHOSEN =
            new CustomContextSelection("domain terms", List.of("code-mapping"));

    @AfterEach
    void clear() {
        ConsoleBranchContext.clear();
    }

    @Test
    void aFirstTurnThatEndsBeforePersistingLeavesTheChoiceForTheNextTurn() {
        ConsoleBranchContext.init(1L, null);
        ConsoleBranchContext.setPendingCustomContext(CHOSEN);
        ConsoleBranchContext.State connection = ConsoleBranchContext.snapshot();

        // 첫 turn 은 사본을 들고 가 선택을 꺼내기 전에 끝난다
        connection.fork(null);

        ConsoleBranchContext.adopt(connection.fork(null));
        assertThat(ConsoleBranchContext.takePendingCustomContext()).isEqualTo(CHOSEN);
    }
}
